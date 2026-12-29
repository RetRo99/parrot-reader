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
    private var extendedLookahead = false
    private val chapterLongWaitsAt = ArrayDeque<Long>()
    private val chapterOffer = MutableStateFlow(false)
    private var preparationOfferAnswered = false
    private val chapterRevision = MutableStateFlow(0L)

    internal val preparationOfferChapter: StateFlow<Long> = chapterRevision.asStateFlow()

    internal val shouldExtendLookahead: Boolean
        get() = synchronized(lock) { extendedLookahead }

    /**
     * RA-3 (c): live reading is falling behind right now: [LONG_WAITS] waits over
     * [LONG_WAIT_MS] within [WINDOW_MS]. It keeps up again once [WINDOW_MS] pass with no
     * such wait, so a phone that is behind does not flicker in and out every sentence.
     */
    val isFallingBehind: StateFlow<Boolean> = fallingBehind.asStateFlow()

    internal val shouldOfferPreparation: StateFlow<Boolean> = chapterOffer.asStateFlow()

    /** Either action consumes the offer for the current listening session. */
    internal fun answerPreparationOffer(revision: Long = chapterRevision.value): Boolean = synchronized(lock) {
        if (revision != chapterRevision.value || !chapterOffer.value) return@synchronized false
        preparationOfferAnswered = true
        chapterOffer.value = false
        true
    }

    /** A sentence started after playback waited [waitMs] for it (0 when it was ready). */
    fun sentenceStarted(waitMs: Long = 0L) = noteSentence(waitMs, clock.elapsedNow().inWholeMilliseconds)

    internal fun noteSentence(waitMs: Long, atMs: Long): Unit = synchronized(lock) {
        if (waitMs > LONG_WAIT_MS) {
            longWaitsAt.addLongWait(atMs)
            if (!preparationOfferAnswered) chapterLongWaitsAt.addLongWait(atMs)
        }
        // Widen the buffer before a further wait can make the chapter offer eligible.
        extendedLookahead = longWaitsAt.getOrNull(longWaitsAt.size - 2)
            ?.let { atMs - it <= WINDOW_MS } == true
        fallingBehind.value = longWaitsAt.isFallingBehind(atMs, fallingBehind.value)
        chapterOffer.value = !preparationOfferAnswered && chapterLongWaitsAt.isFallingBehind(atMs, chapterOffer.value)
    }

    private fun ArrayDeque<Long>.addLongWait(atMs: Long) {
        if (size == LONG_WAITS) removeFirst()
        addLast(atMs)
    }

    private fun ArrayDeque<Long>.isFallingBehind(atMs: Long, wasBehind: Boolean): Boolean {
        val lastWait = lastOrNull() ?: return false
        return atMs - lastWait <= WINDOW_MS && (wasBehind || size == LONG_WAITS && atMs - first() <= WINDOW_MS)
    }

    /** Starts the slow-voice count again: where a session ends. */
    fun resetCount() {
        mutableCount.value = 0
    }

    /** Play resets the legacy falling-behind line while keeping the unanswered chapter offer. */
    fun resetFallingBehind(keepChapterOffer: Boolean = false) = synchronized(lock) {
        longWaitsAt.clear()
        extendedLookahead = false
        fallingBehind.value = false
        if (keepChapterOffer) {
            val now = clock.elapsedNow().inWholeMilliseconds
            chapterOffer.value = chapterOffer.value && chapterLongWaitsAt.isFallingBehind(now, wasBehind = true)
        } else {
            clearChapterOffer()
        }
    }

    internal fun startNextChapter() = synchronized(lock) { clearChapterOffer() }

    private fun clearChapterOffer() {
        chapterLongWaitsAt.clear()
        chapterOffer.value = false
        chapterRevision.value++
    }

    fun reset(keepOfferAnswer: Boolean = false) = synchronized(lock) {
        resetCount()
        longWaitsAt.clear()
        extendedLookahead = false
        fallingBehind.value = false
        clearChapterOffer()
        if (!keepOfferAnswer) preparationOfferAnswered = false
    }

    private companion object {
        const val LONG_WAIT_MS = 2_000L
        const val LONG_WAITS = 3
        const val WINDOW_MS = 60_000L
    }
}
