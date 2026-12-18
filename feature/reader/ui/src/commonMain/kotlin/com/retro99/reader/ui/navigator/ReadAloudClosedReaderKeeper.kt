package com.retro99.reader.ui.navigator

import co.touchlab.kermit.Logger
import com.retro99.base.nowMillis
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

internal data class ManualReaderPause(
    val page: LocatorState,
    val sentence: TtsSentence,
    val pauseRevision: Long,
) {
    fun stillHeldBy(engine: TtsReadAloudEngine): Boolean =
        engine.heldPauseRevision == pauseRevision && engine.currentSentence.value === sentence
}

/**
 * Read aloud after the reader screen closed (RA-11). Narration and the audiobook player keep
 * playing when their screen closes, so read aloud does too, and this does what the screen
 * did: saves the sentence reached and moves on to the next chapter, with the chapter's
 * sentences split headlessly.
 *
 * It holds no view model, book controller or view: the engine (a single), the spine as a list,
 * and the chapter text source, which reads the open publication's resources per call and keeps
 * nothing open itself. Whatever it starts runs in the scope given to [start].
 */
internal class ReadAloudClosedReaderKeeper(
    private val engine: TtsReadAloudEngine,
    val bookUuid: String,
    private val chapterHrefs: List<String>,
    /** A chapter's sentences with the page's ids ([ChapterTextSource.readAloudSentences]); null when it could not be read. */
    private val chapterSentences: suspend (chapterHref: String) -> List<TtsSentence>?,
    private val savePlace: (ReadAloudSentencePlace) -> Unit,
    private val playChapter: suspend (chapterHref: String, sentences: List<TtsSentence>) -> Unit,
    /** Emits when the book is deleted or its account signed out. */
    private val leftLibrary: Flow<Unit> = emptyFlow(),
    private val clearPlace: () -> Unit = {},
    private val now: () -> Long = ::nowMillis,
    /**
     * "End of ch." when it ran as the reader closed: reading pauses after the chapter's last
     * sentence (RA-39). A timed sleep timer is [com.retro99.reader.ui.playback.SleepTimer]'s.
     */
    sleepTimer: KeptSleepTimer? = null,
    val manualReaderPause: ManualReaderPause? = null,
) {
    private val placeSaver = SentencePlaceSaver(savePlace, now)
    private var isHandingOver = false
    private var waitingForPlay = false
    private var handingOverFrom: String? = null
    private var keeping: Job? = null
    private var sleepTimer: KeptSleepTimer? = sleepTimer
    private var yieldedTo: ((chapterHref: String) -> Unit)? = null

    /** "End of ch." while it still waits; null otherwise. */
    fun sleepTimer(): KeptSleepTimer? = sleepTimer

    /**
     * A reader opened on the book. Mid-hand-over, the next chapter is still started (the reader
     * then follows it, told by [onHandedOver]) and keeping ends after it; returns the chapter
     * that ended. Otherwise null, and the caller stops this keeper.
     */
    fun yieldToReader(onHandedOver: (chapterHref: String) -> Unit): String? {
        if (!isHandingOver) return null
        yieldedTo = onHandedOver
        sleepTimer = null
        return handingOverFrom
    }

    /**
     * Runs until the reading ends (stopped, the book ends, another book plays), the book leaves
     * the library, or [scope] is cancelled. [handOverFrom]: the reader closed between chapters,
     * after that one ended; the next chapter starts now. [playAt]: with "End of ch.", the chapter
     * Play reads instead of the one after [handOverFrom] (picked while paused). A failure is
     * logged and ends it.
     */
    fun start(
        scope: CoroutineScope,
        handOverFrom: String? = null,
        playAt: String? = null,
        // Taken when the caller found the engine in the gap, not when the coroutine first runs: a Stop between the two refuses the start (round 12, hole A).
        handOverToken: Long = engine.handOverToken,
    ): Job = scope.launch {
        keeping = coroutineContext[Job]
        try {
            coroutineScope {
                launch {
                    leftLibrary.firstOrNull() ?: return@launch
                    placeSaver.stop()
                    clearPlace()
                    // Between chapters too: the next one must not start for a book that left (F13c C).
                    if (engine.isPlayingOrHandingOverBook(bookUuid)) engine.stop()
                    stopKeeping()
                }
                // The token travels with the chapter's end: a Stop before this collector runs has already outdated it.
                launch { engine.chapterEnds.collect { end -> handOver(end.href ?: return@collect, handOverToken = end.token) } }
                // A pause or stop writes the place at once (the saver writes only every few seconds).
                launch { engine.isSessionRunning.collect { running -> if (!running) placeSaver.flush() } }
                if (handOverFrom != null) {
                    isHandingOver = true
                    handingOverFrom = handOverFrom
                    launch { handOver(handOverFrom, playAt, handOverToken) }
                }
                engine.currentSentence.collectLatest { sentence ->
                    if (sentence != null) {
                        // Another book took the engine (its reader opened): nothing of this book to keep.
                        if (!engine.isPlayingBook(bookUuid)) {
                            stopKeeping()
                            return@collectLatest
                        }
                        placeSaver.onSentenceStarted(engine.chapterHref, sentence, closed = true)
                        return@collectLatest
                    }
                    // A chapter's end clears the sentence just before it reports the chapter done.
                    delay(END_GRACE_MS)
                    // Stopped, or the book ended: nothing left to keep.
                    if (!isHandingOver && !waitingForPlay && engine.currentSentence.value == null) stopKeeping()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            runCatching { Logger.e(error, tag = TAG) { "Read aloud with the reader closed failed; it stops here" } }
        } finally {
            placeSaver.flush()
        }
    }

    private fun stopKeeping() {
        keeping?.cancel()
    }

    private suspend fun handOver(completedHref: String, playAt: String? = null, handOverToken: Long) {
        isHandingOver = true
        handingOverFrom = completedHref
        var started = false
        // Taken before the text loads and checked when the chapter starts: a Stop, a revoke or a fresh start by anybody in between
        // refuses the start (round 11, item 1). The token is the one of the chapter end that caused this hand-over (round 12, hole A).
        // A wait for Play opens no hand-over, so it takes a new one when Play comes.
        var token = handOverToken
        // The first chapter to try; -1 when the one that ended is not in the spine.
        var from = chapterHrefs.indexOf(completedHref).let { index -> if (index < 0) -1 else index + 1 }
        try {
            // "End of ch.": reading pauses here, and the place is the next chapter's start (RA-39).
            if (engine.takeListeningChapterSleep?.invoke() == true || sleepTimer?.atChapterEnd == true) {
                sleepTimer = null
                // A Stop that outdated this hand-over leaves nothing to wait for (round 12).
                if (!engine.takeHandOver(token)) return
                val next = playAt ?: chapterHrefs.getOrNull(from) ?: return
                from = chapterHrefs.indexOf(next)
                placeSaver.saveChapterStart(next, closed = true)
                // Paused, not handing over: a reader opening now stops this keeper and lands on the place.
                engine.endChapterGap()
                val hold = engine.holdForPlay()
                isHandingOver = false
                waitingForPlay = true
                // Play from the media card or lock screen reads the next chapter from its start (round 4,
                // finding 7); a Stop, a start or other audio ends the wait and this keeper (round 6, finding 3).
                if (!hold.await()) return
                waitingForPlay = false
                isHandingOver = true
                token = engine.handOverTokenAtPlay // as it was at the Play: a Stop since then has outdated it (QA-BUG-1167)
            }
            // Walk on past chapters with no text, as the reader's own start does (TTS-F14).
            var index = from - 1
            while (from >= 0 && ++index <= chapterHrefs.lastIndex) {
                val href = chapterHrefs[index]
                // A chapter that cannot be read is tried once more, then reading waits at its start (never skipped):
                // not the book's end, and Play on the media card tries it again (RA-48 b).
                val sentences = chapterSentences(href) ?: chapterSentences(href)
                if (sentences == null) {
                    // Stopped, revoked or taken over while the text was read: no wait for Play (round 12).
                    if (!engine.takeHandOver(token)) return
                    runCatching { Logger.w(tag = TAG) { "Read aloud waits: chapter $href could not be read twice" } }
                    placeSaver.saveChapterStart(href, closed = true)
                    engine.endChapterGap()
                    val hold = engine.holdForPlay()
                    isHandingOver = false
                    waitingForPlay = true
                    if (!hold.await()) return
                    waitingForPlay = false
                    isHandingOver = true
                    token = engine.handOverTokenAtPlay
                    index--
                    continue
                }
                if (sentences.isNotEmpty()) {
                    // Somebody ended or took over the hand-over while the text loaded: nothing starts, and this keeper has nothing left to keep.
                    if (!engine.takeHandOver(token)) return
                    placeSaver.flush()
                    val reader = yieldedTo
                    reader?.invoke(href)
                    playChapter(href, sentences)
                    started = true
                    // A reader opened during the hand-over: it keeps the reading from here.
                    if (reader != null) stopKeeping()
                    return
                }
            }
            // No chapter with text is left: the book's end, as the reader's hand-over marks it (RA-29 round 2).
            if (index > chapterHrefs.lastIndex) engine.markBookEnded()
        } finally {
            isHandingOver = false
            // However the hand-over ended without a next chapter, the engine is no longer between chapters (round 3): this one, not a
            // hand-over that a Play or a new reader opened since (round 12, hole B).
            if (!started) {
                engine.endChapterGap(token)
                stopKeeping()
            }
        }
        // The end of the book, or the next chapter could not be read: reading ends here.
        stopKeeping()
    }

    private companion object {
        const val END_GRACE_MS = 1_000L
        const val TAG = "ReadAloudKeeper"
    }
}
