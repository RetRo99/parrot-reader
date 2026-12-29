package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.FOLLOW_TAG
import co.touchlab.kermit.Logger
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.AudioLocatorState
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.navigator.AudioController
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.NarrationController
import com.retro99.reader.ui.navigator.READ_ALOUD_CHAPTER_READY_TIMEOUT_MS
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.TtsController
import com.retro99.reader.ui.navigator.narrationSentenceIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

/**
 * Coordinates synchronization between book navigation and audio playback.
 *
 * Keeps the ViewModel focused on UI state by centralizing cross-controller wiring:
 * - Book locator changes -> audio chapter preparation
 * - Audio locator changes -> book highlight updates
 * - Sentence double-tap events -> active sentence playback implementation
 * - Narration chapter completion -> auto-play next chapter
 */
@Scope(ReaderScope::class)
@Scoped
class ReaderSyncCoordinator(
    private val bookController: BookController,
) : AutoCloseable {

    private var bookToAudioJob: Job? = null
    private var audioToBookJob: Job? = null
    private var pageReloadJob: Job? = null
    private var sentencePlaybackJob: Job? = null
    private var chapterCompletionJob: Job? = null
    private var chapterHandoverJob: Job? = null
    private var sessionJob: Job? = null
    private var chapterChangeJob: Job? = null
    private var recordedInputs: Job? = null
    private var recordedPlayback: Job? = null

    /** The sentence recorded narration starts at for a double-tapped one ([NarrationSentence]); the reader sets it. */
    /** A double tap that starts recorded narration also switches the reader into listening, as Listen does (QA-BUG-NEW-tap-listen-1). */
    var onNarrationDoubleTap: () -> Unit = {}

    var narrationSentence: suspend (fragmentId: String, chapterHref: String?) -> String = { fragmentId, _ -> fragmentId }

    private val _recordedAway = MutableStateFlow(false)
    val recordedAway = _recordedAway.asStateFlow()
    private var recordedController: AudioController? = null
    private var recordedPlaying = false
    private var shownPage: LocatorState? = null
    private class RecordedTurn(val origin: LocatorState) {
        var landing: LocatorState? = null
        var windowElapsed = false
        var anchorVisible = false
        var suppressedAudio: AudioLocatorState? = null
    }
    private var armedTurn: RecordedTurn? = null
    private var turnTimeout: Job? = null
    private var recordedScope: CoroutineScope? = null
    private val recordedNavigation = Mutex()
    private var recordedReturn: Job? = null
    private var recordedFollowMove: Job? = null
    private var recordedGeneration = 0L

    private val recordedActive: Boolean
        get() = recordedController != null && narration === recordedController

    fun noteRecordedPageTurn() {
        if (!recordedActive || !recordedPlaying) return
        val page = shownPage ?: return
        if (recordedController?.currentAudioLocator?.value?.locator?.fragments?.firstOrNull().isNullOrBlank()) return
        recordedReturn?.cancel()
        recordedFollowMove?.cancel()
        bookController.cancelScheduledSentencePageTurn()
        // One stroke may report several motion samples before the page changes.
        val turn = armedTurn?.takeIf { it.landing == null && page.samePageAs(it.origin) } ?: RecordedTurn(page)
        val generation = recordedGeneration
        armedTurn = turn
        turnTimeout?.cancel()
        // A real gesture can hit the book edge and produce no page. Once a page lands,
        // its exact identity holds past this timeout while its layout can still be unknown.
        turnTimeout = recordedScope?.launch {
            delay(RECORDED_TURN_WINDOW_MS)
            if (armedTurn === turn) {
                turn.windowElapsed = true
                if (turn.landing == null || turn.anchorVisible) {
                    armedTurn = null
                    val suppressed = turn.suppressedAudio ?: return@launch
                    recordedNavigation.withLock {
                        if (generation == recordedGeneration && recordedActive && recordedPlaying &&
                            armedTurn == null && !_recordedAway.value && recordedController?.currentAudioLocator?.value == suppressed
                        ) {
                            applyRecordedFollow(suppressed)
                        }
                    }
                }
            }
        }
    }

    fun clearRecordedAway() {
        recordedGeneration++
        if (recordedReturn != null || armedTurn != null || _recordedAway.value) {
            bookController.cancelScheduledSentencePageTurn()
        }
        recordedReturn?.cancel()
        recordedReturn = null
        recordedFollowMove?.cancel()
        armedTurn = null
        turnTimeout?.cancel()
        _recordedAway.value = false
    }

    fun holdRecordedAway() {
        if (!recordedActive) return
        bookController.cancelScheduledSentencePageTurn()
        recordedFollowMove?.cancel()
        _recordedAway.value = true
    }

    /** Reuse narration's exact anchor without going through a media Play or seek. */
    suspend fun backToRecordedNarration(allowPaused: Boolean = false) {
        if (recordedReturn?.isActive == true) return
        val attempt = checkNotNull(currentCoroutineContext()[Job])
        val generation = recordedGeneration
        recordedReturn = attempt
        try {
            recordedNavigation.withLock {
                if (generation != recordedGeneration || !recordedActive || (!recordedPlaying && !allowPaused)) return@withLock
                val current = recordedController?.currentAudioLocator?.value ?: return@withLock
                if (current.locator.fragments?.firstOrNull().isNullOrBlank()) return@withLock
                if (!_recordedAway.value && (!allowPaused || shownPage?.let { recordedOffPage(it, current.locator) } != true)) return@withLock
                if (generation != recordedGeneration || current != recordedController?.currentAudioLocator?.value) return@withLock
                armedTurn = null
                turnTimeout?.cancel()
                // Leave the action available unless the reader actually shows the narrated sentence.
                bookController.returnToRecordedSentence(current.locator, current.sentenceDurationMs)
            }
        } finally {
            if (recordedReturn === attempt) recordedReturn = null
        }
    }

    private suspend fun recordedOffPage(page: LocatorState, anchor: LocatorState?): Boolean? {
        val target = anchor ?: return null
        if (target.fragments?.firstOrNull().isNullOrBlank() || page.href.isBlank()) return null
        val id = narrationSentenceIn(page, target)
            // If a fixed spread cannot identify both resources, preserve ordinary following.
            ?: return bookController.hasFacingRecordedResource(target.href) == false
        val visibility = bookController.checkSentenceVisibility(id)
        return if (visibility.isKnown) !visibility.showsOnPage else null
    }

    private suspend fun observeRecordedPage(page: LocatorState) {
        if (!recordedActive || shownPage != page || (!recordedPlaying && !_recordedAway.value)) return
        val turn = armedTurn
        if (turn != null && !page.samePageAs(turn.landing ?: turn.origin)) {
            // The same scroll may first report a provisional page and settle somewhere else.
            turn.landing = page
            turn.anchorVisible = false
        }
        val movedByReader = turn?.landing != null
        if (!movedByReader && !_recordedAway.value) return
        val generation = recordedGeneration
        val anchor = recordedController?.currentAudioLocator?.value?.locator
        val offPage = recordedOffPage(page, anchor) ?: return
        // Visibility suspends. A retired probe, source or sentence cannot spend the turn.
        if (generation != recordedGeneration || !recordedActive || (!recordedPlaying && !_recordedAway.value) || shownPage != page ||
            armedTurn !== turn || recordedController?.currentAudioLocator?.value?.locator != anchor ||
            (!movedByReader && !_recordedAway.value)
        ) return
        if (turn != null && movedByReader) {
            turn.anchorVisible = !offPage
            if (offPage || turn.windowElapsed) armedTurn = null
        }
        _recordedAway.value = offPage
    }

    private suspend fun applyRecordedFollow(audio: AudioLocatorState): Unit = coroutineScope {
        // A reader turn can cancel this move without ending the audio-locator collector.
        val move = launch(start = CoroutineStart.LAZY) {
            val page = shownPage
            val target = audio.locator
            val onFacingPage = page != null && !target.fragments?.firstOrNull().isNullOrBlank() &&
                narrationSentenceIn(page, target) == null && bookController.hasFacingRecordedResource(target.href) == true
            if (onFacingPage) {
                bookController.highlightSentence(target, audio.sentenceDurationMs, goToSentence = false, turnWithVoice = false)
            } else {
                bookController.followRecordedSentence(target, audio.sentenceDurationMs)
            }
        }
        recordedFollowMove = move
        try {
            move.join()
        } finally {
            if (recordedFollowMove === move) recordedFollowMove = null
        }
        if (armedTurn != null) bookController.cancelScheduledSentencePageTurn()
    }

    private fun LocatorState.samePageAs(other: LocatorState): Boolean =
        href == other.href && progression == other.progression && position == other.position

    /**
     * The last chapter finished with no next one: Previous reads again (RA-7). Any other jump,
     * a seek or a chapter change forgets it without starting reading.
     */
    private var bookFinished = false
    private var narration: NarrationController? = null

    /**
     * The next audio locator is the first since the reader opened, and may be the retained transport's place before any Play,
     * which must not move the page. A play the reader asks for (a double tap, Listen on a selection) clears it: its first
     * sentence came before the player said it was playing and was skipped, so the page jumped one sentence late
     * (QA-BUG-NEW-tap-first-1).
     */
    private var firstLocator = true

    fun notePlayRequested() {
        firstLocator = false
    }

    /** Asked at a chapter's end: true stops there ("End of ch.", RA-39) and the page shows the next chapter. */
    var pauseAtChapterEnd: () -> Boolean = { false }

    fun start(
        scope: CoroutineScope,
        audioController: AudioController,
    ) {
        if (bookToAudioJob != null || audioToBookJob != null) return
        recordedController = audioController
        recordedScope = scope
        startNarration(scope, audioController)
        recordedInputs = bookController.recordedPageTurnInputs
            .onEach { noteRecordedPageTurn() }
            .launchIn(scope)
        recordedPlayback = audioController.isPlaying
            .onEach { playing ->
                recordedPlaying = playing
                if (!playing) recordedReturn?.cancel()
            }
            .launchIn(scope)

        bookToAudioJob = bookController.currentLocator
            .onEach { locator ->
                shownPage = locator
                observeRecordedPage(locator)
                val visibleSentenceId = bookController.getVisibleSentenceId()
                val narrationOnPage = audioController.wantsPageCheck() &&
                    narrationSentenceIn(locator, audioController.currentAudioLocator.value?.locator)
                        ?.let { bookController.checkSentenceVisibility(it).showsOnPage } == true
                audioController.onBookLocationChanged(locator, visibleSentenceId, narrationOnPage)
            }
            .launchIn(scope)

        // The first (or replayed) one is the reader opening; later ones are its view rebuilt.
        pageReloadJob = bookController.pageReloads.drop(1).onEach { audioController.onPageReload() }.launchIn(scope)

        firstLocator = true
        audioToBookJob = audioController.currentAudioLocator
            .filterNotNull()
            .onEach { audioLocator ->
                if (!recordedActive) {
                    runCatching { Logger.d(tag = FOLLOW_TAG) { "audio ignored: recorded follow not active" } }
                    return@onEach
                }
                val generation = recordedGeneration
                val page = shownPage
                val restoringPausedLocator = firstLocator && !recordedPlaying && audioController.hasRetainedPlayback()
                firstLocator = false
                val sentence = audioLocator.locator.fragments?.firstOrNull()
                if (restoringPausedLocator && (page == null || recordedOffPage(page, audioLocator.locator) != false)) {
                    // A reopened reader receives the retained transport's current locator before any Play.
                    runCatching { Logger.d(tag = FOLLOW_TAG) { "audio $sentence skipped: first locator while paused with retained playback" } }
                    return@onEach
                }
                val turn = armedTurn
                if (page != null && turn?.anchorVisible == true && turn.landing?.samePageAs(page) == true) {
                    // The page already showed the anchor. A later sentence can move it as
                    // usual. Only an actual different viewport extends the reader's turn.
                    val offPage = recordedOffPage(page, audioLocator.locator)
                    if (generation == recordedGeneration && shownPage == page && armedTurn === turn &&
                        recordedController?.currentAudioLocator?.value == audioLocator && offPage != false
                    ) {
                        armedTurn = null
                        turnTimeout?.cancel()
                    }
                } else if (page != null) {
                    observeRecordedPage(page)
                }
                recordedNavigation.withLock {
                    if (generation != recordedGeneration || !recordedActive ||
                        recordedController?.currentAudioLocator?.value != audioLocator
                    ) {
                        runCatching { Logger.d(tag = FOLLOW_TAG) { "audio $sentence dropped: superseded" } }
                        return@withLock
                    }
                    val waitingTurn = armedTurn?.takeUnless { it.anchorVisible }
                    if (waitingTurn != null) {
                        runCatching { Logger.d(tag = FOLLOW_TAG) { "audio $sentence held: a page turn is waiting" } }
                        waitingTurn.suppressedAudio = audioLocator
                    } else if (!_recordedAway.value) {
                        runCatching { Logger.d(tag = FOLLOW_TAG) { "audio $sentence followed" } }
                        applyRecordedFollow(audioLocator)
                    } else {
                        runCatching { Logger.d(tag = FOLLOW_TAG) { "audio $sentence lit without moving: the reader moved away" } }
                        // Lit where it is: else the page left keeps a stale highlight and paging back lights nothing
                        // until the next sentence (QA-BUG-NEW-swipe-back-1, -2).
                        bookController.drawSentenceHighlight(audioLocator.locator)
                    }
                }
                if (generation != recordedGeneration || !recordedActive) return@onEach
                val shownWithoutTurn = audioController.ownMovePending() && page != null && shownPage == page &&
                    narrationSentenceIn(page, audioLocator.locator)?.let { bookController.checkSentenceVisibility(it).showsOnPage } == true
                if (shownWithoutTurn) audioController.onNarrationShownWithoutTurn()
            }
            .launchIn(scope)
    }

    fun startNarration(
        scope: CoroutineScope,
        narrationController: NarrationController,
        playFromSentence: ((SentenceDoubleTapEvent) -> Unit)? = null,
    ) {
        if (narration !== narrationController) clearRecordedAway()
        narration = narrationController
        sentencePlaybackJob?.cancel()
        sentencePlaybackJob = bookController.sentenceDoubleTapEvents
            .onEach { event ->
                notePlayRequested()
                if (recordedActive) clearRecordedAway()
                if (playFromSentence != null) {
                    playFromSentence(event)
                } else {
                    val fragmentId = if (narrationController is AudioController) {
                        narrationSentence(event.fragmentId, event.chapterHref)
                    } else event.fragmentId
                    if (narrationController is AudioController) onNarrationDoubleTap()
                    narrationController.playFromSentence(fragmentId, event.chapterHref)
                }
            }
            .launchIn(scope)

        chapterCompletionJob?.cancel()
        // Web transfers the closed reader's timer as soon as this listener is installed.
        val start = if (listeningEndsWithReader && narrationController is TtsController) {
            CoroutineStart.UNDISPATCHED
        } else {
            CoroutineStart.DEFAULT
        }
        chapterCompletionJob = scope.launch(start = start) {
            narrationController.chapterCompleted.collect { completedChapterHref ->
                chapterHandoverJob?.cancel()
                closePageTurn()
                val continueToChapter = narrationController.captureChapterContinuation()
                chapterHandoverJob = scope.launch {
                    onChapterCompleted(scope, narrationController, completedChapterHref, continueToChapter)
                }
            }
        }

        sessionJob?.cancel()
        sessionJob = narrationController.isSessionActive
            .onEach { running -> if (running) bookFinished = false }
            .launchIn(scope)

        chapterChangeJob?.cancel()
        chapterChangeJob = bookController.currentLocator
            .map { locator -> locator.href.substringBefore('#') }
            .distinctUntilChanged()
            .drop(1)
            .onEach { bookFinished = false }
            .launchIn(scope)
    }

    private var pageTurn: Job? = null

    /**
     * The hand-over is turning the page itself (RA-57): from its goToChapter, through the page
     * path's walk past files with no text, until the voice speaks in the new chapter or the
     * hand-over ends any other way. A page move now is not the reader's.
     */
    val isHandOverTurningPage: Boolean
        get() = pageTurn?.isActive == true

    private fun closePageTurn() {
        pageTurn?.cancel()
        pageTurn = null
    }

    /** A finished chapter's hand-off is still waiting for the next chapter's page. */
    val isHandingOverChapter: Boolean
        get() = chapterHandoverJob?.isActive == true

    /**
     * Drops a chapter hand-off still waiting for the next chapter's page, and says whether
     * one was. Between chapters the session has ended and nothing plays, so a jump made
     * then must start playback itself; the hand-off, left waiting, would never land (the
     * reader went elsewhere) or would start the wrong chapter later.
     */
    fun cancelChapterHandover(isPrevious: Boolean = false): Boolean {
        // After the end of the book, Previous is still part of the listening session.
        val finished = (bookFinished || narration?.isBookEnded == true) && isPrevious
        bookFinished = false
        closePageTurn()
        val job = chapterHandoverJob ?: return finished
        chapterHandoverJob = null
        return (job.isActive || finished).also { job.cancel() }
    }

    /** A seek after the end of the book: it does not read, and Previous no longer does either. */
    fun forgetBookFinished() {
        bookFinished = false
    }

    fun stopNarration() {
        sentencePlaybackJob?.cancel()
        chapterCompletionJob?.cancel()
        chapterHandoverJob?.cancel()
        chapterHandoverJob = null
        sessionJob?.cancel()
        sessionJob = null
        chapterChangeJob?.cancel()
        chapterChangeJob = null
        bookFinished = false
        closePageTurn()
        clearRecordedAway()
        narration = null
        sentencePlaybackJob = null
        chapterCompletionJob = null
    }

    /**
     * Handles chapter audio completion by navigating to the next chapter
     * and starting playback from the beginning.
     */
    private suspend fun onChapterCompleted(
        scope: CoroutineScope,
        narrationController: NarrationController,
        completedChapterHref: String,
        continueToChapter: (String) -> Unit,
    ) {
        val readingOrder = bookController.readingOrderHrefs()
        val completedChapterIndex = readingOrder.indexOf(completedChapterHref)
        if (completedChapterIndex < 0) return narrationController.chapterHandOverEnded()
        val pause = pauseAtChapterEnd()
        val nextChapterHref = readingOrder.getOrNull(completedChapterIndex + 1) ?: run {
            bookFinished = true
            narrationController.chapterHandOverEnded()
            return
        }
        // "End of ch.": reading pauses here; the page shows the next chapter, where Play goes on (RA-39).
        if (pause) {
            if (recordedActive) clearRecordedAway()
            narrationController.pausedAtChapterEnd(nextChapterHref)
            bookController.goToChapter(nextChapterHref)
            return
        }

        // The page moved away from the voice stays where the reader put it (RA-57).
        val recordedPageHeld = recordedActive && (_recordedAway.value || armedTurn != null)
        if (!narrationController.keepsPageAtHandOver && !recordedPageHeld) {
            // Outside this hand-over's job, which ends before the voice speaks. Stop, a voice change, a
            // failed page path and the book's end all close the gap too.
            pageTurn = scope.launch { narrationController.isInChapterHandOver.first { !it } }
            // A chapter can contain only one page, so a page turn is not a reliable chapter handoff.
            bookController.goToChapter(nextChapterHref)
            // A page that never comes must not hang the hand-over: the start then reports the chapter it could not load (RA-48 b).
            withTimeoutOrNull(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS) {
                bookController.currentLocator.first { locator -> locator.href == nextChapterHref }
            }
        }

        continueToChapter(nextChapterHref)
    }

    override fun close() {
        bookToAudioJob?.cancel()
        audioToBookJob?.cancel()
        pageReloadJob?.cancel()
        sentencePlaybackJob?.cancel()
        chapterCompletionJob?.cancel()
        chapterHandoverJob?.cancel()
        sessionJob?.cancel()
        chapterChangeJob?.cancel()
        recordedInputs?.cancel()
        recordedPlayback?.cancel()
        clearRecordedAway()
        recordedController = null
        recordedScope = null
        recordedPlaying = false
        shownPage = null
        closePageTurn()
        bookFinished = false
        bookToAudioJob = null
        audioToBookJob = null
        pageReloadJob = null
        sentencePlaybackJob = null
        chapterCompletionJob = null
    }
}

private const val RECORDED_TURN_WINDOW_MS = 5_000L
