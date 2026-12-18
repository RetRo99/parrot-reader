package com.retro99.reader.ui.audiobook

import com.retro99.server.api.audio.ChapterTimeline
import com.retro99.base.file.AudioFormat
import com.retro99.base.nowMillis
import com.retro99.reader.ui.playback.PauseClock
import com.retro99.reader.ui.playback.SmartRewind
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.playImmediatelyAtRate
import platform.AVFoundation.rate
import platform.AVFoundation.volume
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.timeControlStatus
import platform.CoreMedia.CMTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.CoreMedia.CMTimeMake
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFoundation.AVURLAssetOverrideMIMETypeKey
import platform.Foundation.NSNotificationCenter
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.darwin.NSObjectProtocol
import com.retro99.reader.ui.playback.IosAudioSessionEvents

/**
 * An audiobook's track files on one AVPlayer, a track at a time. The player's state is read
 * every [POLL_MS] and changes go to the listener.
 * shortcut: polling instead of key-value observing, which Kotlin/Native makes awkward; 250 ms is
 * finer than the screen's 500 ms position updates. Upgrade if a listener needs exact timing.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosAudiobookTrackPlayer(
    private val onLockScreenUpdate: (durationSeconds: Double, elapsedSeconds: Double, rate: Double) -> Unit,
    /** The last track played to its end. */
    private val onBookEnded: () -> Unit = {},
    /** Resume a little earlier after a pause (the person's setting, read at each resume). */
    private val smartRewind: () -> Boolean = { false },
) : AudiobookTrackPlayer, AudiobookRemoteCommands {
    override var hasPlaybackError = false
        private set
    override var chapterTimeline: ChapterTimeline? = null
        private set

    override fun setChapters(timeline: ChapterTimeline?, bookTitle: String, author: String?) {
        chapterTimeline = timeline
    }


    private val pauseClock = PauseClock(::nowMillis)

    private val player = AVPlayer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var files: List<String> = emptyList()
    private var durationsMs: List<Long?> = emptyList()
    private var index = 0
    private var pendingSeekMs: Long? = null
    private var listener: AudiobookTrackPlayer.Listener? = null
    private var playbackSpeed = 1f

    private var reportedReady = false
    private var reportedPlaying = false
    private var reportedBuffering = false
    private var reportedFailed = false

    private val endObserver: NSObjectProtocol = NSNotificationCenter.defaultCenter.addObserverForName(
        name = AVPlayerItemDidPlayToEndTimeNotification,
        `object` = null,
        queue = NSOperationQueue.mainQueue,
    ) { notification ->
        if (notification?.`object` == player.currentItem) onTrackEnded()
    }

    private var resumeAfterInterruption = false

    /** Play was pressed and not paused since: iOS may already have paused AVPlayer when a call comes. */
    private var wantsToPlay = false

    // shortcut: a media-services reset is not handled (AVPlayer then needs rebuilding); rare, and
    // the user can reopen the book. Upgrade if R11 sees it.
    private val sessionEvents = IosAudioSessionEvents(
        onPause = { resumeLater ->
            val wasPlaying = wantsToPlay
            pause()
            resumeAfterInterruption = resumeLater && wasPlaying
        },
        onResume = {
            if (resumeAfterInterruption) play()
        },
    )

    init {
        scope.launch {
            while (isActive) {
                poll()
                delay(POLL_MS)
            }
        }
    }

    override val isPlaying: Boolean get() = player.timeControlStatus == AVPlayerTimeControlStatusPlaying
    override val isBuffering: Boolean get() = player.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
    override val currentTrackIndex: Int get() = index
    override val currentPositionMs: Long get() = pendingSeekMs ?: player.currentTime().toMs() ?: 0L
    override val currentTrackDurationMs: Long
        get() = durationsMs.getOrNull(index) ?: player.currentItem?.duration?.toMs() ?: 0L
    override val trackCount: Int get() = files.size
    override val speed: Float get() = playbackSpeed

    override fun trackDurationsMs(): List<Long?> = durationsMs

    override fun setTracks(files: List<String>) {
        hasPlaybackError = false
        chapterTimeline = null
        this.files = files
        // Local files: reading each length is quick, and the book-time position needs them all.
        durationsMs = files.map { path -> trackAsset(path).duration.toMs() }
        player.replaceCurrentItemWithPlayerItem(null)
        index = 0
    }

    override fun prepare() {
        if (files.isNotEmpty()) load(index, 0L)
    }

    override fun play() {
        val pausedForMs = if (!wantsToPlay) pauseClock.resumed() else null
        resumeAfterInterruption = false
        wantsToPlay = true
        if (player.currentItem == null && files.isNotEmpty()) load(index, 0L)
        if (pausedForMs != null && smartRewind()) seekTo(SmartRewind.resumePositionMs(currentPositionMs, pausedForMs))
        player.playImmediatelyAtRate(playbackSpeed)
        poll()
    }

    override fun pause() {
        if (wantsToPlay) pauseClock.paused()
        wantsToPlay = false
        player.pause()
        poll()
    }

    // Skipping to the end ends the book too; only playing through to it starts the next queued one.
    private val naturalEnd = NaturalEnd()

    override fun seekTo(positionMs: Long) {
        naturalEnd.onSeek((currentTrackDurationMs - positionMs).coerceAtLeast(0L))
        pauseClock.forget()
        val target = positionMs.coerceAtLeast(0L)
        if (player.currentItem?.status == AVPlayerItemStatusReadyToPlay) {
            pendingSeekMs = target
            player.seekToTime(target.toCMTime(), toleranceBefore = CMTimeMake(0, 1), toleranceAfter = CMTimeMake(0, 1)) { _ ->
                // A newer seek or load may have set its own target since: leave that one.
                if (pendingSeekMs == target) pendingSeekMs = null
                updateLockScreen()
            }
        } else {
            pendingSeekMs = target
        }
    }

    override fun seekTo(trackIndex: Int, positionMs: Long) {
        if (trackIndex !in files.indices) return
        naturalEnd.onSeek(((durationsMs.getOrNull(trackIndex) ?: 0L) - positionMs).coerceAtLeast(0L))
        if (trackIndex == index && player.currentItem != null) {
            seekTo(positionMs)
            return
        }
        val wasPlaying = isPlaying
        load(trackIndex, positionMs)
        if (wasPlaying) player.playImmediatelyAtRate(playbackSpeed)
        listener?.onTrackChanged(trackIndex)
    }

    override fun setVolume(volume: Float) {
        player.volume = volume
    }

    override fun setSpeed(speed: Float) {
        playbackSpeed = speed
        if (isPlaying) player.rate = speed
        updateLockScreen()
    }

    override fun setListener(listener: AudiobookTrackPlayer.Listener?) {
        this.listener = listener
    }

    // AudiobookRemoteCommands: the lock screen's buttons.
    override fun skipForward() = seekForward()
    override fun skipBackward() = seekBack()
    override fun nextTrack() = seekToNextTrack()
    override fun previousTrack() = seekToPreviousTrack()

    fun release() {
        listener = null
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
        NSNotificationCenter.defaultCenter.removeObserver(endObserver)
        sessionEvents.release()
        scope.cancel()
    }

    private fun load(trackIndex: Int, positionMs: Long) {
        index = trackIndex
        reportedReady = false
        reportedFailed = false
        // Always pending, even at 0: until the new item loads, currentTime() still reads the old track.
        pendingSeekMs = positionMs
        player.replaceCurrentItemWithPlayerItem(AVPlayerItem.playerItemWithAsset(trackAsset(files[trackIndex])))
    }

    private fun onTrackEnded() {
        if (index < files.lastIndex) {
            load(index + 1, 0L)
            player.playImmediatelyAtRate(playbackSpeed)
            listener?.onTrackChanged(index)
        }
        poll()
        if (index == files.lastIndex && wantsToPlay && naturalEnd.isNatural()) onBookEnded()
    }

    private fun poll() {
        val item = player.currentItem
        if (item != null && item.status == AVPlayerItemStatusFailed && !reportedFailed) {
            reportedFailed = true
            hasPlaybackError = true
            listener?.onError(item.error?.localizedDescription)
        }
        if (item != null && item.status == AVPlayerItemStatusReadyToPlay && !reportedReady) {
            reportedReady = true
            pendingSeekMs?.let { seekTo(it) }
            listener?.onReady()
            updateLockScreen()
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
            updateLockScreen()
        }
    }

    private fun updateLockScreen() {
        onLockScreenUpdate(
            currentTrackDurationMs / 1000.0,
            currentPositionMs / 1000.0,
            if (isPlaying) playbackSpeed.toDouble() else 0.0,
        )
    }

    // Downloaded tracks are named 01, 02, ... without an extension, which AVFoundation needs to
    // pick a decoder: name the type from the file's first bytes instead.
    private fun trackAsset(path: String): AVURLAsset {
        val mimeType = if ('.' in path.substringAfterLast('/')) null else audioMimeType(path)
        val options = mimeType?.let { mapOf<Any?, Any?>(AVURLAssetOverrideMIMETypeKey to it) }
        return AVURLAsset.URLAssetWithURL(NSURL.fileURLWithPath(path), options = options)
    }

    private fun CValue<CMTime>.toMs(): Long? =
        CMTimeGetSeconds(this).takeIf { seconds -> seconds.isFinite() && seconds >= 0 }?.let { (it * 1000).toLong() }

    private fun Long.toCMTime(): CValue<CMTime> = CMTimeMakeWithSeconds(this / 1000.0, preferredTimescale = 1000)

    private companion object {
        const val POLL_MS = 250L
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun audioMimeType(path: String): String? {
    val file = fopen(path, "rb") ?: return null
    val head = ByteArray(12)
    val read = head.usePinned { fread(it.addressOf(0), 1u, head.size.toULong(), file) }
    fclose(file)
    return AudioFormat.detect(head.copyOf(read.toInt()))?.mimeType
}
