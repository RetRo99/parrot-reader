package com.retro99.reader.ui.tts

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.koin.core.annotation.Single

/**
 * How many times live playback has had to wait for synthesis in this listening session —
 * the gap between sentences TTS-F26 describes, where the clip that was playing has ended
 * and the next one is still being made.
 *
 * It is the second half of design decision 3: the speed samples are an average over this
 * voice, and this is the thing the listener actually heard. Two in one session is the
 * design's threshold, because the first can be the engine loading.
 *
 * App-wide, like the preparation job, because the row that reads it outlives any one
 * reader screen. [resetCount] is called where a session ends, so "one session" means one
 * run of read-aloud rather than the lifetime of the process.
 *
 * Two things reset apart. The count (the slow-voice suggestion) resets only where a session
 * ends. The falling-behind window ([resetFallingBehind]) resets on a voice or rate change,
 * Play after a pause, and the start of prepared playback, and it outlives a chapter
 * hand-over. Waits after a user jump (skip, seek, Previous/Next, a picked chapter) enter
 * neither: only reading on by itself, or a hand-over it did, is counted.
 */
@Single
class TtsSynthesisUnderrunRecord {

    private val mutableCount = MutableStateFlow(0)

    val count: StateFlow<Int> = mutableCount.asStateFlow()

    /** Playback asked for a sentence mid-session and it was not ready. */
    fun recordWait() = mutableCount.update { seen -> seen + 1 }

    private val fallingBehind = MutableStateFlow(false)
    private val clock = TimeSource.Monotonic.markNow()
    private val lock = SynchronizedObject()
    private val longWaitsAt = ArrayDeque<Long>()

    /**
     * RA-3 (c): live reading is falling behind right now: [LONG_WAITS] waits over
     * [LONG_WAIT_MS] within [WINDOW_MS]. It keeps up again once [WINDOW_MS] pass with no
     * such wait, so a phone that is behind does not flicker in and out every sentence.
     */
    val isFallingBehind: StateFlow<Boolean> = fallingBehind.asStateFlow()

    /** A sentence started after playback waited [waitMs] for it (0 when it was ready). */
    fun sentenceStarted(waitMs: Long = 0L) = noteSentence(waitMs, clock.elapsedNow().inWholeMilliseconds)

    internal fun noteSentence(waitMs: Long, atMs: Long): Unit = synchronized(lock) {
        if (waitMs > LONG_WAIT_MS) longWaitsAt.addLast(atMs)
        while (longWaitsAt.size > LONG_WAITS) longWaitsAt.removeFirst()
        val lastLongWait = longWaitsAt.lastOrNull()
        fallingBehind.value = when {
            lastLongWait == null || atMs - lastLongWait > WINDOW_MS -> false
            fallingBehind.value -> true
            else -> longWaitsAt.size == LONG_WAITS && atMs - longWaitsAt.first() <= WINDOW_MS
        }
    }

    /** Starts the slow-voice count again: where a session ends. */
    fun resetCount() {
        mutableCount.value = 0
    }

    /** Starts the falling-behind window afresh: another voice or rate, Play, prepared audio. */
    fun resetFallingBehind() = synchronized(lock) {
        longWaitsAt.clear()
        fallingBehind.value = false
    }

    fun reset() {
        resetCount()
        resetFallingBehind()
    }

    private companion object {
        const val LONG_WAIT_MS = 2_000L
        const val LONG_WAITS = 3
        const val WINDOW_MS = 60_000L
    }
}
