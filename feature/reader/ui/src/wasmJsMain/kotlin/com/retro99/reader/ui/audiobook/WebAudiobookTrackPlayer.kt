@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.audiobook

import com.retro99.server.api.audio.ChapterTimeline
import com.retro99.base.nowMillis
import com.retro99.reader.ui.playback.PauseClock
import com.retro99.reader.ui.playback.SmartRewind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// One <audio> element, not in the page. parrotMediaVolume is the drive tool's knob (0 keeps a
// driven Mac silent), as narration-glue.mjs uses it.
private fun jsNewAudio(): JsAny = js("(() => { const a = new Audio(); a.preload = 'auto'; a.volume = globalThis.parrotMediaVolume ?? 1; return a; })()")
private fun jsSetSource(a: JsAny, src: String?) { js("{ if (src) a.src = src; else a.removeAttribute('src'); a.load(); }") }
private fun jsPlay(a: JsAny, rate: Double, failed: (String) -> Unit) {
    js("{ a.defaultPlaybackRate = rate; a.playbackRate = rate; const p = a.play(); if (p) p.catch((e) => failed(String((e && e.name) || e))); }")
}
private fun jsPause(a: JsAny) { js("a.pause()") }
private fun jsTime(a: JsAny): Double = js("a.currentTime")
private fun jsSetTime(a: JsAny, seconds: Double) { js("a.currentTime = seconds") }
private fun jsDuration(a: JsAny): Double = js("(Number.isFinite(a.duration) ? a.duration : -1)")
private fun jsPaused(a: JsAny): Boolean = js("a.paused")
private fun jsWaiting(a: JsAny): Boolean = js("(!a.paused && (a.seeking || a.readyState < 3))")
private fun jsReadyState(a: JsAny): Int = js("a.readyState")
private fun jsSetRate(a: JsAny, rate: Double) { js("{ a.defaultPlaybackRate = rate; a.playbackRate = rate; }") }
private fun jsSetVolume(a: JsAny, volume: Double) { js("a.volume = volume * (globalThis.parrotMediaVolume ?? 1)") }
private fun jsErrorCode(a: JsAny): Int = js("(a.error ? a.error.code : 0)")
private fun jsOnEnded(a: JsAny, callback: () -> Unit) { js("a.addEventListener('ended', () => callback())") }

/**
 * An audiobook's tracks streamed from the server on one audio element, a track at a time, as
 * iPhone's player does with AVPlayer. The element is read every [POLL_MS] and changes go to the
 * listener; a track's end comes as an event, so the next one starts even in a hidden tab.
 */
internal class WebAudiobookTrackPlayer(
    /** The element's state changed or time passed: the host updates the Media Session. */
    private val onUpdate: () -> Unit,
    /** The element could not load a track (no answer, refused sign-in, a format it can't play). */
    private val onLoadFailed: suspend () -> String?,
    /** The last track played to its end. */
    private val onBookEnded: () -> Unit = {},
    /** Resume a little earlier after a pause (the person's setting, read at each resume). */
    private val smartRewind: () -> Boolean = { false },
) : AudiobookTrackPlayer {
    override var hasPlaybackError = false
        private set
    override var chapterTimeline: ChapterTimeline? = null
        private set

    override fun setChapters(timeline: ChapterTimeline?, bookTitle: String, author: String?) {
        chapterTimeline = timeline
    }


    private val pauseClock = PauseClock(::nowMillis)

    private val audio = jsNewAudio()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var files: List<String> = emptyList()
    private var durationsMs: MutableList<Long?> = mutableListOf()
    private var index = 0
    private var loaded = false
    private var pendingSeekMs: Long? = null
    private var listener: AudiobookTrackPlayer.Listener? = null
    private var playbackSpeed = 1f

    private var reportedReady = false
    private var reportedPlaying = false
    private var reportedBuffering = false
    private var reportedFailed = false

    init {
        jsOnEnded(audio) { onTrackEnded() }
        scope.launch {
            while (isActive) {
                poll()
                delay(POLL_MS)
            }
        }
    }

    // Playing while it buffers too (unlike ExoPlayer's isPlaying): a stream stalls often, and a
    // close or the mini player during a stall must not take it as stopped.
    override val isPlaying: Boolean get() = !jsPaused(audio)
    override val isBuffering: Boolean get() = jsWaiting(audio)
    override val currentTrackIndex: Int get() = index
    override val currentPositionMs: Long get() = pendingSeekMs ?: (jsTime(audio) * 1000).toLong()
    override val currentTrackDurationMs: Long get() = durationsMs.getOrNull(index) ?: 0L
    override val trackCount: Int get() = files.size
    override val speed: Float get() = playbackSpeed

    // Lengths are known only for the tracks loaded so far; the view model fills the rest from the server's.
    override fun trackDurationsMs(): List<Long?> = durationsMs

    override fun setTracks(files: List<String>) {
        hasPlaybackError = false
        chapterTimeline = null
        this.files = files
        durationsMs = MutableList(files.size) { null }
        index = 0
        loaded = false
        jsSetSource(audio, null)
    }

    override fun prepare() {
        if (files.isNotEmpty()) load(index, 0L)
    }

    override fun play() {
        val pausedForMs = if (jsPaused(audio)) pauseClock.resumed() else null
        if (!loaded && files.isNotEmpty()) load(index, 0L)
        if (pausedForMs != null && smartRewind()) seekTo(SmartRewind.resumePositionMs(currentPositionMs, pausedForMs))
        jsPlay(audio, playbackSpeed.toDouble()) { name ->
            // AbortError: a pause or a new track came first. NotAllowedError: the browser wants a
            // press first (autoplay after a reload); it stays paused, ready for the next one.
            when (name) {
                "AbortError" -> poll()
                "NotAllowedError" -> { poll(); listener?.onAutoplayBlocked() }
                else -> { hasPlaybackError = true; listener?.onError(null) }
            }
        }
        poll()
    }

    override fun pause() {
        if (!jsPaused(audio)) pauseClock.paused()
        jsPause(audio)
        poll()
    }

    // Skipping to the end ends the book too; only playing through to it starts the next queued one.
    private val naturalEnd = NaturalEnd()

    override fun seekTo(positionMs: Long) {
        naturalEnd.onSeek((currentTrackDurationMs - positionMs).coerceAtLeast(0L))
        pauseClock.forget()
        val target = positionMs.coerceAtLeast(0L)
        if (jsReadyState(audio) >= HAVE_METADATA) {
            pendingSeekMs = null
            jsSetTime(audio, target / 1000.0)
            onUpdate()
        } else {
            pendingSeekMs = target
        }
    }

    override fun seekTo(trackIndex: Int, positionMs: Long) {
        if (trackIndex !in files.indices) return
        naturalEnd.onSeek(((durationsMs.getOrNull(trackIndex) ?: 0L) - positionMs).coerceAtLeast(0L))
        if (trackIndex == index && loaded) {
            seekTo(positionMs)
            return
        }
        val wasPlaying = isPlaying
        load(trackIndex, positionMs)
        if (wasPlaying) play()
        listener?.onTrackChanged(trackIndex)
    }

    override fun setVolume(volume: Float) = jsSetVolume(audio, volume.toDouble())

    override fun setSpeed(speed: Float) {
        playbackSpeed = speed
        jsSetRate(audio, speed.toDouble())
        onUpdate()
    }

    override fun setListener(listener: AudiobookTrackPlayer.Listener?) {
        this.listener = listener
    }

    fun release() {
        listener = null
        jsPause(audio)
        jsSetSource(audio, null)
        scope.cancel()
    }

    private fun load(trackIndex: Int, positionMs: Long) {
        index = trackIndex
        loaded = true
        reportedReady = false
        reportedFailed = false
        // Pending even at 0: until the new track's metadata loads, the element reads the old time.
        pendingSeekMs = positionMs
        jsSetSource(audio, files[trackIndex])
    }

    private fun onTrackEnded() {
        if (index < files.lastIndex) {
            load(index + 1, 0L)
            play()
            listener?.onTrackChanged(index)
        }
        // The screen hears the pause (and saves the place) before the queue can replace the tracks.
        poll()
        if (index == files.lastIndex && jsPaused(audio) && naturalEnd.isNatural()) onBookEnded()
    }

    private fun poll() {
        if (loaded && jsErrorCode(audio) != 0 && !reportedFailed) {
            reportedFailed = true
            hasPlaybackError = true
            scope.launch { listener?.onError(onLoadFailed()) }
        }
        if (loaded && !reportedReady && jsReadyState(audio) >= HAVE_METADATA) {
            reportedReady = true
            jsDuration(audio).takeIf { it >= 0 }?.let { durationsMs[index] = (it * 1000).toLong() }
            pendingSeekMs?.let { seekTo(it) }
            listener?.onReady()
            onUpdate()
        }
        val buffering = isBuffering
        if (buffering != reportedBuffering) {
            reportedBuffering = buffering
            listener?.onBufferingChanged(buffering)
        }
        val playing = isPlaying
        if (playing != reportedPlaying) {
            reportedPlaying = playing
            listener?.onIsPlayingChanged(playing)
            onUpdate()
        }
    }

    private companion object {
        const val POLL_MS = 250L
        const val HAVE_METADATA = 1
    }
}
