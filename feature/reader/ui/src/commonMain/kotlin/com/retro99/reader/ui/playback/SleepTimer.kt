package com.retro99.reader.ui.playback

import com.retro99.base.nowMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A running sleep timer. [chosenMs]: the choice it started with, null once extended. */
data class SleepTimerState(
    val remainingMs: Long,
    val chosenMs: Long?,
    /** It is about to end: ask once whether to keep listening. */
    val warning: Boolean = false,
)

/**
 * The one sleep timer, for read aloud, narration and audiobooks alike. It belongs to the app, not
 * a screen, so closing a player leaves it running, and it pauses whatever plays when it ends.
 * Time left counts only while playing and is measured on the clock, so a late tick loses nothing.
 */
class SleepTimer(
    private val audio: NowPlayingProvider,
    private val scope: CoroutineScope,
    private val now: () -> Long = ::nowMillis,
    private val readLastCustomMinutes: () -> Int = { DEFAULT_CUSTOM_MINUTES },
    private val saveLastCustomMinutes: (Int) -> Unit = {},
    private val readFadeOut: () -> Boolean = { true },
    private val saveFadeOut: (Boolean) -> Unit = {},
) {
    private val _state = MutableStateFlow<SleepTimerState?>(null)
    val state: StateFlow<SleepTimerState?> = _state.asStateFlow()

    internal val expiredBook = MutableSharedFlow<String>(extraBufferCapacity = 1)
    private val _chapterEndSession = MutableStateFlow<ListeningSession?>(null)
    val chapterEndSession = _chapterEndSession.asStateFlow()
    private var chapterTimerWatch: Job? = null

    private var job: Job? = null
    private var warned = false
    private var volume = 1f
    private var pausedPlayback = false
    private var resumeWatch: Job? = null
    private var listenedMs = 0L // listened since the timer started or was extended: the most that can have faded
    private var stop: StoppedAt? = null

    /** Where and when the timer stopped playback, to rewind that same place on the next Play. */
    private class StoppedAt(val book: String?, val positionMs: Long?, val at: Long, val rewindMs: Long)

    /** "Fade out at sleep timer end": the volume falls over the last 30 s, and the next Play rewinds by that. */
    val fadeOut: StateFlow<Boolean> by lazy { MutableStateFlow(readFadeOut()) }

    fun setFadeOut(on: Boolean) {
        (fadeOut as MutableStateFlow).value = on
        saveFadeOut(on)
        if (!on) setVolume(1f)
    }

    /** What the custom dialog opens with. */
    val lastCustomMinutes: Int get() = readLastCustomMinutes()

    fun start(durationMs: Long, chosenMs: Long? = durationMs, session: ListeningSession? = null) {
        clearChapterTimer()
        job?.cancel()
        forgetPause()
        setVolume(1f)
        listenedMs = 0L
        warned = durationMs <= WARNING_MS
        _state.value = SleepTimerState(durationMs, chosenMs)
        job = scope.launch { countDown(session) }
    }

    fun startCustom(minutes: Int, session: ListeningSession? = null) {
        saveLastCustomMinutes(minutes)
        start(minutes * MS_PER_MINUTE, session = session)
    }

    internal fun keepChapterEnd(serverId: String, bookUuid: String): Boolean {
        val session = audio.nowPlayingInfo.value?.listeningSession
            ?.takeIf { it.serverId == serverId && it.bookUuid == bookUuid } ?: return false
        return _chapterEndSession.value == session || startAtChapterEnd(session)
    }

    fun startAtChapterEnd(session: ListeningSession): Boolean {
        if (audio.nowPlayingInfo.value?.listeningSession != session) return false
        val ticket = Any()
        if (!audio.armChapterSleepTimer(session) {
                chapterTimerTicket === ticket && takeChapterEnd(session)
            }) return false
        cancel()
        forgetPause()
        chapterTimerTicket = ticket
        _chapterEndSession.value = session
        chapterTimerWatch = scope.launch {
            audio.nowPlayingInfo.first { it?.listeningSession != session }
            clearChapterTimer()
        }
        return true
    }

    internal fun takeChapterEnd(session: ListeningSession): Boolean {
        if (_chapterEndSession.value != session || audio.nowPlayingInfo.value?.listeningSession != session) return false
        clearChapterTimer()
        expiredBook.tryEmit(session.bookUuid)
        return true
    }

    private var chapterTimerTicket: Any? = null

    private fun clearChapterTimer() {
        chapterTimerTicket = null
        chapterTimerWatch?.cancel()
        chapterTimerWatch = null
        _chapterEndSession.value = null
    }

    fun extend(byMs: Long) {
        _state.update { timer ->
            timer?.copy(remainingMs = timer.remainingMs + byMs, chosenMs = null, warning = false)?.also {
                warned = it.remainingMs <= WARNING_MS
            }
        }
        listenedMs = 0L
        setVolume(fadeVolume())
    }

    /**
     * The timer has paused playback and nobody has played again since, or it is a second from
     * doing so: a book that ends now ended because of the sleeper, so a queue must not start the
     * next one. Playing again by hand, or a new timer, clears it.
     */
    val endedPlayback: Boolean
        get() = pausedPlayback || (_state.value?.remainingMs ?: Long.MAX_VALUE) <= ABOUT_TO_END_MS

    private fun forgetPause() {
        stop = null
        resumeWatch?.cancel()
        pausedPlayback = false
    }

    fun cancel() {
        clearChapterTimer()
        stop = null
        job?.cancel()
        job = null
        _state.value = null
        setVolume(1f)
    }

    fun dismissWarning() {
        _state.update { it?.copy(warning = false) }
    }

    private suspend fun countDown(session: ListeningSession?) {
        var last = now()
        var heldMs = 0L
        var wasPlaying = audio.isSessionPlaying
        while (true) {
            val left = _state.value?.remainingMs ?: return
            delay(if (left <= FADE_MS) FADE_TICK_MS else TICK_MS)
            if (session != null && audio.nowPlayingInfo.value?.listeningSession != session) {
                cancel()
                return
            }
            val time = now()
            val passed = (time - last).coerceAtLeast(0L)
            last = time
            val playing = audio.isSessionPlaying
            // Ticks stop while the device sleeps: a late first tick after a pause must not count the pause as listening.
            val listened = if (wasPlaying) passed else passed.coerceAtMost(TICK_MS)
            wasPlaying = playing
            if (!playing) {
                heldMs += passed
                // Not at once: buffering or a track change must not come back loud.
                if (heldMs >= FADE_HOLD_MS) setVolume(1f)
                if (heldMs >= HELD_LIMIT_MS) {
                    _state.value = null
                    return
                }
                continue
            }
            heldMs = 0L
            listenedMs += listened
            val remaining = (_state.value?.remainingMs ?: return) - listened
            if (remaining <= 0L) {
                pausedPlayback = true
                val expiredBookUuid = audio.nowPlayingInfo.value?.bookUuid
                audio.pause()
                expiredBookUuid?.let { expiredBook.tryEmit(it) }
                if (fadeOut.value) {
                    stop = StoppedAt(audio.nowPlayingInfo.value?.bookUuid, audio.positionMs, now(), minOf(FADE_MS, listenedMs))
                }
                resumeWatch = scope.launch {
                    // Not playing, then playing again: somebody pressed Play.
                    audio.isPlaying.dropWhile { it }.first { it }
                    pausedPlayback = false
                    rewindToWhatFaded()
                }
                setVolume(1f)
                _state.value = null
                return
            }
            val warn = !warned && remaining <= WARNING_MS
            if (warn) warned = true
            _state.update { it?.copy(remainingMs = remaining, warning = it.warning || warn) }
            setVolume(fadeVolume())
        }
    }

    /**
     * The listener heard the fade, not the words: back to where it began, on top of any smart
     * rewind (a relative seek made after the Play event, so the two add up). Only for the book the
     * timer stopped, not long after, and not after a seek by hand (smart rewind alone moves it less).
     */
    private fun rewindToWhatFaded() {
        val stopped = stop ?: return
        stop = null
        if (now() - stopped.at > REWIND_WINDOW_MS || stopped.rewindMs <= 0L) return
        if (audio.nowPlayingInfo.value?.bookUuid != stopped.book) return
        val was = stopped.positionMs
        val here = audio.positionMs
        if (was != null && here != null && here !in (was - SmartRewind.LONG_REWIND_MS - SEEK_SLACK_MS)..(was + SEEK_SLACK_MS)) return
        audio.seekBack(stopped.rewindMs)
    }

    private fun fadeVolume(): Float = if (!fadeOut.value) 1f else
        ((_state.value?.remainingMs ?: FADE_MS).toFloat() / FADE_MS).coerceIn(0f, 1f)

    private fun setVolume(value: Float) {
        if (value == volume) return
        volume = value
        audio.setVolume(value)
    }

    companion object {
        const val DEFAULT_CUSTOM_MINUTES = 5
        const val MS_PER_MINUTE = 60_000L
        private const val TICK_MS = 1_000L
        private const val FADE_TICK_MS = 200L
        internal const val FADE_MS = 30_000L
        private const val WARNING_MS = 60_000L
        private const val FADE_HOLD_MS = 2_000L
        private const val REWIND_WINDOW_MS = 12 * 60 * MS_PER_MINUTE
        private const val SEEK_SLACK_MS = 3_000L
        private const val ABOUT_TO_END_MS = 2_000L

        /** A timer held this long by a pause is forgotten: it should not stop tomorrow's listening. */
        private const val HELD_LIMIT_MS = 60 * MS_PER_MINUTE
    }
}
