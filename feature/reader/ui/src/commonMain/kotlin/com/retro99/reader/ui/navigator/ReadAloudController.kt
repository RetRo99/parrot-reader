package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.reader.PlayBackWatch
import co.touchlab.kermit.Logger
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.ReaderAnalyticsEvent
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.publication.goToTocEntry
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsTrace
import com.retro99.reader.ui.tts.ResolvedWord
import com.retro99.reader.ui.tts.SpeakWordCoordinator
import com.retro99.reader.ui.tts.SpeakWordFailure
import com.retro99.reader.ui.tts.SpeakWordState
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsPlaybackInfo
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsPreviewPlayback
import com.retro99.reader.ui.tts.ChapterEndPause
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSelectedVoiceSettings
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsSentenceChunker
import com.retro99.reader.ui.tts.TtsSpeechRate
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.BilingualHint
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.resolveSentenceVoice
import com.retro99.reader.ui.tts.voiceForBook
import com.retro99.base.bookLanguageCode
import com.retro99.base.ui.translate.SentenceTranslator
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import com.retro99.reader.ui.tts.TtsVoicePreparationState
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioInterruption
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.WordVoiceResolution
import com.retro99.reader.ui.tts.isSpeakableWordForm
import com.retro99.reader.ui.tts.neuralVoicePackage
import com.retro99.reader.ui.tts.prepareWordForSpeech
import com.retro99.reader.ui.tts.resolveWordVoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A launch in read aloud's own scope that throws is reported, not left to abort the app: on iPhone an unhandled exception in a
 * `launch` on the main dispatcher ends the process (QA-BUG-0148, SIGABRT from handleUncaughtCoroutineException).
 */
internal fun readAloudExceptionHandler(analytics: Analytics): CoroutineExceptionHandler = CoroutineExceptionHandler { _, error ->
    Logger.e(error, tag = "ReadAloud") { "A read-aloud coroutine failed" }
    analytics.logException(error, DiagnosticContext(screen = "reader", operation = "read_aloud_background", outcome = "failed"))
}

/** How long a chapter may take to be on screen before read aloud gives up on it. */
internal const val READ_ALOUD_CHAPTER_READY_TIMEOUT_MS = 5_000L

/** Text either side of a sentence part, enough for the page to tell a repeated phrase apart (RA-23). */

/**
 * Read aloud's playback core, the same on every platform: start and stop, the chapter's
 * sentences (extracted in the page through [BookController]), play from a sentence, next
 * and previous, chapter advance, voice, preview, speed and pitch, and speaking one word.
 *
 * It prepares no chapters: every preparation member keeps [TtsController]'s "nothing
 * here" answer. Android's `AndroidTtsController` extends it with preparation, backup and
 * the services; iPhone uses it as it is.
 */
open class ReadAloudController(
    private val analytics: Analytics,
    private val book: ReadAloudBook,
    private val bookController: BookController,
    private val engine: TtsReadAloudEngine,
    private val synthesizer: TtsSynthesizer,
    private val voicePacks: VoicePackSource,
    private val platform: ReadAloudPlatform,
    private val preparationStateHolder: TtsVoicePreparationStateHolder,
    private val previewPlayer: TtsPreviewPlayback,
    wordAudioSource: WordAudioSource,
    private val wordPlayer: WordPlayer,
    /** Other audio a spoken word pauses, besides read aloud itself. */
    otherWordInterruptions: List<WordAudioInterruption>,
    private val supertonicTermsStore: SupertonicTermsStore,
    private val getReaderSettingsUseCase: GetReaderSettingsUseCase,
) : TtsController {

    /**
     * A page whose marks are asked for. [refollow]: the voice was followed when a reload the reader did not make (a
     * rotation, a font reload) built the document again, so it is followed again once the marks are back.
     */
    private class MarksAsk(val pageHref: String, val refollow: Boolean)

    /** The latest ask not yet answered (a fling asks for many); an instance per ask, so a repeat is never dropped. */
    private val marksWanted = MutableStateFlow<MarksAsk?>(null)

    /** Page moves counted: a page report that is not the newest when its turn comes is dropped. */
    private var pagesShown = 0

    /** The voice's page lost its highlight and no run has drawn it again yet (a run cancelled midway leaves it set). */
    private var highlightUndone = false

    /** Chapters whose document held no sentence when marked (an image): not extracted again until a document is built again. */
    private val chaptersWithoutSentences = mutableSetOf<String>()

    protected val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + readAloudExceptionHandler(analytics))

    /** The chapter's sentences as last loaded, and the chapter they belong to. */
    protected var sentences: List<TtsSentence> = emptyList()
        private set
    protected var sentencesChapterHref: String? = null
        private set

    /** Chapter of the sentences last handed to the engine. */
    private var engineChapterHref: String? = null
    protected var lastLocator: LocatorState? = null
        private set
    /**
     * The voice, speed and pitch in force. Read aloud speaks with them and the
     * prepared-audio row compares against them, so there is one holder for both.
     */
    private val selectedSettings = TtsSelectedVoiceSettings(TtsSpeechRate::coerce)
    protected val rate: Float get() = selectedSettings.rate
    protected val pitch: Float get() = selectedSettings.pitch
    protected open val voiceId: String? get() = voiceForBook(
        selectedSettings.voiceId, book.language, synthesizer::availableVoices, { synthesizer.defaultVoice()?.id })
    private var isSentencePlaybackEnabled = false
    private var coverArtwork: ByteArray? = null
    private var isCoverArtworkLoaded = false

    /** The chapter on screen, once the reader has it. */
    protected val readyChapterHref = MutableStateFlow<String?>(null)

    /**
     * Bumped whenever something other than the preparation job could change what is
     * prepared: here, the voice, speed or pitch. Preparation re-reads its rows on it.
     */
    protected val preparedAudioRevision = MutableStateFlow(0)

    private val attempts = TtsPlaybackAttempts(
        scope = controllerScope,
        startupTimeoutMs = TTS_PLAYBACK_START_TIMEOUT_MS,
        engine = engine,
        synthesizer = synthesizer,
        selectedVoiceId = { voiceId },
        restartAtIndex = { index -> restartAtIndex(index) },
        handOverCarriedOn = { closedReaderKeeping?.isActive == true },
        asReader = { action, start -> asReaderStart(action, start) },
        readsOnAfterRefusedWarmUp = { readsOnAfterRefusedWarmUp },
        onStartAbandoned = { failed -> controllerScope.launch { onTappedStartAbandoned(failed) } },
        callerOwner = { startOwner },
    )

    override val readAloudChapterHref: String? get() = engineChapterHref

    /** The Listen request whose hidden reader is asking for the start in progress; set only inside [startingFor]. */
    private var startOwner: Long? = null

    override fun <T> startingFor(owner: Long?, block: () -> T): T {
        startOwner = owner
        try {
            return block()
        } finally {
            startOwner = null
        }
    }

    override val playbackOperations: SharedFlow<TtsPlaybackOperation> = attempts.operations

    override val isPlaying: Flow<Boolean> = engine.isPlaying

    override val isSessionActive: Flow<Boolean> = engine.isSessionRunning

    override val isInChapterHandOver: Flow<Boolean> = engine.handingOver

    override val isLoading: Flow<Boolean> = combine(
        attempts.isStartPending,
        engine.isLoading,
        previewPlayer.state,
    ) { isRequestPending, isEngineLoading, previewState ->
        previewState == TtsPreviewState.IDLE && (isRequestPending || isEngineLoading)
    }.distinctUntilChanged()

    override val isPlaybackStartPending: Flow<Boolean> = attempts.isStartPending

    // A3: the chapter the engine read, never the page on screen (the reader may have turned away).
    override val chapterCompleted: Flow<String> = engine.chapterCompleted
        .mapNotNull { href -> href ?: engineChapterHref }

    override val currentSentence: Flow<TtsSentence?> = engine.currentSentence

    override val playingPreparedVoiceId: Flow<String?> = engine.playingPreparedVoiceId

    override val preparedReadLive: Flow<com.retro99.reader.ui.tts.PreparedReadLive?> = engine.preparedReadLive

    override val finishedSentences: Flow<FinishedTtsSentence> = engine.finishedSentences
        .map { sentence -> FinishedTtsSentence(engineChapterHref, sentence) }

    // RA-31: the pieces of a long sentence count as the one sentence the page shows.
    // Recomputed on every sentence start too: a new chapter with as many pieces as the last one
    // does not change the engine's count, but its page count may differ.
    override val sentenceCount: Flow<Int> = combine(engine.sentenceCount, engine.currentSentence) { _, _ ->
        pageSentenceCount(engine.loadedSentences)
    }.distinctUntilChanged()

    override fun sentenceNumber(sentence: TtsSentence): Int = pageSentenceNumber(engine.loadedSentences, sentence.index)

    override val previewState: Flow<TtsPreviewState> = previewPlayer.state

    override val voicePreparationState: Flow<TtsVoicePreparationState> =
        preparationStateHolder.state

    private var previewJob: Job? = null
    private var resumeNarrationAfterPreview = false

    /** Handed to the engine (RA-34); taken back on close by identity. */
    private val nextChapterOpeningLookup: suspend (String, String) -> List<String>? = ::nextChapterOpening

    /** The page follows the voice until it is turned by hand (RA-13). */
    private val follower = ReadAloudPageFollower(
        isOnPage = { elementId -> isOnPage(elementId) },
        draw = { locator -> bookController.drawSentenceHighlight(locator) },
        clear = { bookController.clearSentenceHighlight() },
        highlight = { locator, durationMs, goToSentence, turnWithVoice, drawn ->
            bookController.followSentence(locator, durationMs, goToSentence, turnWithVoice, drawn)
        },
    )

    /** A double-tapped sentence is lit from the tap, while the voice loads (the page follower lights the ones it reads). */
    // Through the page follower, so what is lit early is what a page built again draws.
    private val tappedHighlight = TappedSentenceHighlight(follower::showEarly)

    override val isFollowingVoice: Flow<Boolean> = follower.isFollowing

    // RA-57: the next chapter can be read from the book, so the page the reader moved stays; and with no page on screen
    // there is none to turn (QA-BUG-0689).
    override val keepsPageAtHandOver: Boolean
        get() = ((!follower.isFollowing.value || !bookController.hasPage) && closedReaderChapterText() != null).also {
            followLog { "keepsPageAtHandOver=$it following=${follower.isFollowing.value} hasPage=${bookController.hasPage}" }
        }

    /** One tag for every decision that starts or stops the page following the voice (QA-BUG-0723). */
    private inline fun followLog(crossinline message: () -> String) {
        runCatching { Logger.d(tag = FOLLOW_TAG) { message() } }
    }

    /** A hand-over went on with no page on screen: the page that comes back goes to the voice (QA-BUG-0689). */
    private var handedOverWithoutPage = false

    private val sentencePlaceSaver = SentencePlaceSaver(book.saveSentencePlace)

    /** A reopen's landing on the kept sentence; any move the reader makes ends it (round 4, finding 1). */
    private var landing: Job? = null

    /** A touch on the page ended moments ago: a page move now is the reader's hand, not a layout pass. */
    private var pageJustTouched = false

    private var manuallyTurnedPage: LocatorState? = null
    private var manualReaderPause: ManualReaderPause? = null
    private var manualPageFrozenAtReaderClose = false
    private var manualTurnWindow: Job? = null

    /** The touch above came before the jump now landing: it is not a swipe of the landing (QA-BUG-0724). */
    private var touchBeforeJump = false

    /** Where Play starts after a pause: the paused sentence, or the place a deliberate jump chose (QA-BUG-0724). */
    private val pausedStart = PausedPlayStart()

    /** A deliberate jump's page moves are still arriving: they are its landing, until the reader touches the page. */
    private var jumpLanding = false

    /** The clock the notice's minimum time runs on; a test replaces it. */
    protected open val playBackTimeSource: kotlin.time.TimeSource get() = kotlin.time.TimeSource.Monotonic

    private val _playWentBack = MutableStateFlow<PlayWentBack?>(null)
    /** The notice goes stale once the voice reads a sentence other than the one Play resumed (QA-BUG-0724 run 2). */
    private val wentBackWatch = PlayBackWatch<Triple<Int, String?, String>>(playBackTimeSource)
    private fun TtsSentence.watchKey() = Triple(index, elementId, text)

    override val playWentBack: Flow<PlayWentBack?> = _playWentBack

    /** The sentence kept from before this reader opened; used once, by the first fresh start (RA-12). */
    private var resumePlace: ReadAloudSentencePlace? = null

    /** A deliberate start (a sentence tap, a chapter start) was requested: the kept place is let go and the open-time read must not arm it again. */
    private var keptPlaceDropped = false

    /** QA-BUG-1194: dropped once a deliberate start really begins (the engine started), not when it is requested: a Stop or a refusal first keeps the place. */
    private fun dropKeptPlace() {
        // The line says whether the open-time read was still out (the race) or a kept place was held.
        runCatching { Logger.d(tag = TAG) { "Kept place dropped: read done=${placeRead.isCompleted}, held=${resumePlace != null}" } }
        keptPlaceDropped = true
        resumePlace = null
    }

    /** The sleep timer running as this reader closes, for the reading kept after it. */
    private var keptSleepTimer: KeptSleepTimer? = null

    /** The sleep timer a keeper ran while the reader was closed, for the reader to take back. */
    private var takenBackSleepTimer: KeptSleepTimer? = null

    override fun keepSleepTimerAfterClose(timer: KeptSleepTimer) {
        keptSleepTimer = timer
    }

    override fun sleepTimerKeptWhileClosed(): KeptSleepTimer? = takenBackSleepTimer.also { takenBackSleepTimer = null }

    /** The kept place has been read (off the main thread); Listen waits for it. */
    private val placeRead = CompletableDeferred<Unit>()

    /** The spine as the last start read it, for the hand-off after the reader closes (RA-11). */
    private var knownReadingOrder: List<String> = emptyList()

    /** Who this reader is, to the keeper rules: only the newest reader's close may start one. */
    private val readerToken = Any()

    /** The chapter that just ended while the next one is not yet playing (a hand-over gap). */
    private var handOverFrom: String? = null

    // The hand-over's next chapter that could not be loaded: Play or Next tries it again (RA-48 b).
    private var retryChapterHref: String? = null

    // The chapter the hand-over goes on to: Play after a pause in the gap reads it, though its start was cancelled (F13c A).
    private var handOverTo: String? = null

    // The book was deleted or signed out: no hand-over starts another of its chapters (F13c C).
    private var hasLeftLibrary = false

    private val wordCoordinator = SpeakWordCoordinator(
        scope = controllerScope,
        audioSource = wordAudioSource,
        player = wordPlayer,
        interruptions = listOf(ReadAloudWordInterruption()) + otherWordInterruptions,
    )

    override val wordState: Flow<SpeakWordState> = wordCoordinator.state

    override val wordFailures: Flow<SpeakWordFailure> = wordCoordinator.failures

    private inner class ReadAloudWordInterruption : WordAudioInterruption {

        // A gap between sentences is still narration to interrupt and resume (TTS-F26).
        override fun isPlayingNow(): Boolean = engine.isSessionRunning.value

        override fun pause() {
            this@ReadAloudController.pause()
        }

        override fun resume() {
            this@ReadAloudController.resume()
        }
    }

    init {
        // Another book's reading stops when this reader opens, between its chapters too, and
        // this reader takes nothing of it: no hand-over, no sleep timer, no chapter (round 3).
        if (closedReader?.bookUuid?.let { it != book.bookUuid } == true) {
            closedReaderKeeping?.cancel()
            closedReaderKeeping = null
            closedReader = null
        }
        engine.stopIfPlayingAnotherBook(book.bookUuid)
        engine.nextChapterOpening = nextChapterOpeningLookup
        // This reader takes over from the one that closed while reading (RA-11); an older
        // reader closing after this one opened starts no keeper.
        newestReader = readerToken
        takenBackSleepTimer = closedReader?.sleepTimer()
        val manualPause = closedReader?.manualReaderPause?.takeIf {
            platform.keepsManuallyPausedPageOnReopen && it.stillHeldBy(engine)
        }
        // Mid-hand-over, the keeper still starts the next chapter, and this reader follows it.
        val keeperHandingOverFrom = closedReader?.yieldToReader { href -> engineChapterHref = href }
        closedReader = null
        if (keeperHandingOverFrom == null) {
            closedReaderKeeping?.cancel()
            closedReaderKeeping = null
        }
        handOverFrom = keeperHandingOverFrom
        if (keeperHandingOverFrom != null) {
            controllerScope.launch { knownReadingOrder = bookController.readingOrderHrefs() }
            placeRead.complete(Unit)
        } else if (engine.isPlayingBook(book.bookUuid)) {
            engineChapterHref = engine.chapterHref
            // The spine for a keeper if this reader closes again before starting anything.
            controllerScope.launch { knownReadingOrder = bookController.readingOrderHrefs() }
            if (!engine.isSessionRunning.value) {
                val elementId = manualPause?.sentence?.elementId
                if (manualPause != null && elementId != null) {
                    manualReaderPause = manualPause
                    val sentence = manualPause.page.sentenceLocator(engineChapterHref ?: manualPause.page.href, elementId)
                    follower.reopenAwayFromVoice(sentence, engine.currentSentenceDurationMs.value)
                } else {
                    // A background pause still opens at the voice's sentence.
                    startLanding { landOnPausedSentence() }
                }
            }
            placeRead.complete(Unit)
        } else {
            controllerScope.launch(start = CoroutineStart.UNDISPATCHED) {
                // The place is set before Listen is let go: on Main.immediate a waiting start
                // resumes inside complete() (round 3, finding 3).
                val keptPlace = try {
                    book.savedSentencePlace().also { place -> if (!keptPlaceDropped) resumePlace = place }
                } finally {
                    placeRead.complete(Unit)
                }
                if (keptPlace?.closed == true) {
                    // A closed place lands once: marked done before it is tried.
                    book.saveSentencePlace(keptPlace.copy(closed = false))
                    startLanding { landOnClosedReaderPlace(keptPlace) }
                }
            }
        }

        controllerScope.launch {
            book.leftLibrary.firstOrNull() ?: return@launch
            hasLeftLibrary = true
            sentencePlaceSaver.stop()
            // Deleted or signed out with the reader open: reading stops, between chapters too (F13c C), and the
            // place goes after its last write.
            if (engine.isPlayingOrHandingOverBook(book.bookUuid)) stop()
            // Nothing loaded after "End of ch.": no stop forgets that pause, so this does (round 6, finding 2).
            if (engine.bookUuid == book.bookUuid) engine.chapterEndPause = null
            book.clearSentencePlace()
        }
        // A pause or stop, from any control, writes the place at once.
        controllerScope.launch { engine.isSessionRunning.collect { running -> if (!running) sentencePlaceSaver.flush() } }
        controllerScope.launch { engine.chapterCompleted.collect { href -> handOverFrom = href ?: engineChapterHref } }
        controllerScope.launch {
            engine.currentSentence.collect { sentence ->
                if (sentence != null && wentBackWatch.onSentence(sentence.watchKey())) {
                    runCatching { Logger.d(tag = "PlayBack") { "Notice cleared by the sentence watch at sentence ${sentence.watchKey()}" } }
                    _playWentBack.value = null
                }
                if (sentence != null) {
                    handOverFrom = null
                    retryChapterHref = null
                    handOverTo = null
                }
            }
        }
        // Play on the media card in a paused hand-over whose start was cancelled: go on to the next chapter (F13c A).
        controllerScope.launch {
            engine.handOverPlayRequests.collect {
                // Play, not the toggle: the hand-over is running again by now, and the toggle would pause it (QA-BUG-1190).
                if (handOverTo != null && !attempts.isStartPending.value) attempts.onPlayPressed(::resumePausedSession, ::startFreshFromPlay)
            }
        }

        controllerScope.launch {
            bookController.pageTouches.collectLatest {
                follower.readerTouchedPage()
                pageJustTouched = true
                touchBeforeJump = false
                delay(PAGE_TOUCH_MOVE_WINDOW_MS)
                pageJustTouched = false
            }
        }

        if (platform.keepsManuallyPausedPageOnReopen) {
            controllerScope.launch { bookController.manualPageSwipes.collect { noteManualPageTurn() } }
        }

        // Only the latest page matters to the marks (a scroll fling asks for many); a conflated channel keeps one.
        controllerScope.launch {
            marksWanted.filterNotNull().collectLatest { ask ->
                // A page that did not answer keeps its ask, with its refollow, and is asked once more soon, page move or not.
                if (!restoreMarks(ask)) {
                    delay(MARKS_RETRY_MS)
                    if (!restoreMarks(ask)) return@collectLatest
                }
                marksWanted.compareAndSet(ask, null) // done: its refollow is spent
            }
        }
        controllerScope.launch {
            // A new document at the very same locator (rotation, a font reload): the locator flow repeats nothing.
            // The first is the first navigator's, or one replayed from before this reader (replay = 1): not a reload.
            bookController.pageReloads.drop(1).collect {
                followLog {
                    "pageReload: lastLocator=${lastLocator?.href} following=${follower.isFollowing.value} " +
                        "hasPage=${bookController.hasPage} handedOverWithoutPage=$handedOverWithoutPage"
                }
                chaptersWithoutSentences.clear()
                // The page report after a reflow says the voice's sentence is off the page and stops following: it was
                // not the reader's doing, so the voice is followed again if it was followed before.
                lastLocator?.let { page -> askMarks(page.href, refollow = follower.isFollowing.value) }
                // The reader's view came back (the Reader settings sheet closed) after a chapter went on without it.
                if (handedOverWithoutPage) {
                    handedOverWithoutPage = false
                    followLog { "handedOverWithoutPage cleared: back to the voice" }
                    followVoice()
                }
            }
        }

        controllerScope.launch {
            bookController.currentLocator.collect { locator ->
                val previousLocator = lastLocator
                lastLocator = locator
                TtsTrace.log("ui.locator", "ch" to locator.href, "prog" to locator.progression, "frag" to locator.fragments?.firstOrNull())
                // Another chapter shown: Play reads it, not a chapter that failed to load before (F13b 3), nor the
                // one a paused hand-over was going to (F13c A).
                if (previousLocator?.href != locator.href) {
                    retryChapterHref = null
                    if (locator.href != handOverTo?.substringBefore('#')) handOverTo = null
                }
                if (pageJustTouched) {
                    endLanding()
                    _playWentBack.value = null // the reader moved the page again
                    // The reader moved the page on purpose: a reload's refollow still pending is not theirs to be taken back.
                    marksWanted.update { pending -> pending?.takeIf { it.refollow }?.let { MarksAsk(it.pageHref, refollow = false) } ?: pending }
                }
                val narratedHref = engineChapterHref.takeIf { engine.currentSentence.value != null }
                // A move right after a jump is its landing; a touch ends that, and what follows is the reader's swipe.
                if (pageJustTouched && !touchBeforeJump) jumpLanding = false
                val landing = jumpLanding
                if (platform.keepsManuallyPausedPageOnReopen && !locator.isSameReadingPage(previousLocator)) {
                    val turnedInVoiceChapter = manualTurnWindow?.isActive == true && !landing &&
                        previousLocator?.href == locator.href && locator.href == narratedHref && locator.progression != null
                    manuallyTurnedPage = locator.takeIf { turnedInVoiceChapter && engine.isSessionRunning.value }
                    if (turnedInVoiceChapter && !manualPageFrozenAtReaderClose) {
                        manualReaderPause?.takeIf { it.stillHeldBy(engine) }?.let {
                            manualReaderPause = it.copy(page = locator)
                        }
                    }
                    manualTurnWindow?.cancel()
                }
                pausedStart.navigated(if (landing) NavigationKind.JUMP else NavigationKind.SWIPE, locator, heldAt())
                // A paused voice keeps its sentence when the page moves on (QA-BUG-0724): Play takes the page back to it.
                if (shouldReloadTtsChapter(previousHref = previousLocator?.href, newHref = locator.href, narratedHref = narratedHref)) {
                    followLog {
                        "page moved to ${locator.href} from ${previousLocator?.href} while the voice holds nothing: " +
                            "the chapter shown is loaded (handingOver=${engine.isHandingOver}, jumpLanding=$landing)"
                    }
                    sentences = emptyList()
                    sentencesChapterHref = null
                    val endPause = engine.chapterEndPause
                    // The hand-over's own page move: the session holds on to the next chapter (RA-57).
                    if (!engine.isHandingOver) engine.stop(keepPreparationOfferAnswer = true)
                    // The page "End of ch." moved on by a swipe keeps the next chapter's start; a jump lands elsewhere.
                    engine.chapterEndPause = endPause?.let { if (landing) it.copy(nextHref = locator.href) else it }
                    if (isSentencePlaybackEnabled) {
                        loadChapterSentences()
                    }
                }
                readyChapterHref.value = locator.href
                // A tapped sentence that is loading and no longer on the page shown loses its early light.
                controllerScope.launch { tappedHighlight.pageMoved(locator.href) { id -> isOnPage(id) } }
                askMarks(locator.href)
                // Off this collector: the follower may be held across page scripts, and the next page move must not wait.
                val shownNumber = ++pagesShown
                if (narratedHref != null) {
                    controllerScope.launch {
                        follower.onPageShown(pageHref = locator.href, narratedHref = narratedHref) { shownNumber == pagesShown }
                    }
                }
            }
        }

        controllerScope.launch {
            followSentenceHighlight(engine) { sentence, durationMs ->
                val elementId = sentence.elementId ?: return@followSentenceHighlight
                val page = lastLocator ?: return@followSentenceHighlight
                // The voice's chapter, which the page may have left (RA-13).
                val href = engineChapterHref ?: page.href
                sentencePlaceSaver.onSentenceStarted(href, sentence)
                if (page.href == href && sentencesChapterHref != href) {
                    // Reopened while reading: this page has no sentence marks yet (RA-11).
                    loadChapterSentences(href)
                }
                val lit = page.sentenceLocator(href, elementId)
                    .copy(readAloudChunk = sentences.takeIf { sentencesChapterHref == href }?.let { readAloudChunkOf(it, sentence) })
                // Not an old sentence coming up while a tapped one loads: the light would go back to it and forth again.
                if (!tappedHighlight.started(lit, startPending = attempts.isStartPending.value)) {
                    TtsTrace.log("ui.highlight.skipped", "el" to elementId)
                    return@followSentenceHighlight
                }
                follower.onSentence(sentence = lit, pageHref = page.href, durationMs = durationMs)
                TtsTrace.log("ui.highlight", "ch" to href, "idx" to sentence.index, "el" to elementId, "durMs" to durationMs)
            }
        }

        controllerScope.launch {
            // The prepared-audio row is read before anything is played, and it only
            // means something against the settings this book was last read with.
            val settings = getReaderSettingsUseCase().first()
            val seeded = selectedSettings.seedFromSaved(
                voiceId = settings.ttsVoiceId,
                rate = settings.ttsRate,
                pitch = settings.ttsPitch,
            )
            if (seeded) refreshPreparedAudio()
        }

        controllerScope.launch {
            wordCoordinator.failures.collect { failure ->
                analytics.logEvent(
                    ReaderAnalyticsEvent.SpeakWordFailed(
                        voiceId = failure.voiceId,
                        isNeural = failure.isNeural,
                    ),
                )
            }
        }
    }

    override suspend fun hasReadableContent(): Boolean {
        return bookController.hasReadableContent()
    }

    override suspend fun availableVoices(): List<TtsVoice> {
        synthesizer.awaitReady()
        voicePacks.refreshManifestIfStale()
        return synthesizer.availableVoices()
    }

    override fun selectVoice(voiceId: String?) {
        selectedSettings.chooseVoice(voiceId)
        restartForSettingsChange()
    }

    /** [voiceId] changed without the user picking: reading goes on, or the next Play starts, in the new voice. */
    protected fun voiceChangedUnderneath() = restartForSettingsChange()

    override fun previewVoice(voiceId: String?, text: String) {
        if (text.isBlank()) return
        // A gap between sentences counts as narration: the preview pauses it and the
        // preview's end resumes it, as it would mid-sentence (TTS-F26).
        resumeNarrationAfterPreview =
            resumeNarrationAfterPreview || engine.isSessionRunning.value
        if (engine.isSessionRunning.value) {
            engine.pause()
        }

        previewJob?.cancel()
        previewJob = null
        previewPlayer.stop()
        val nextPreviewJob = controllerScope.launch(start = CoroutineStart.LAZY) {
            val runningJob = currentCoroutineContext()[Job]
            try {
                val settings = getReaderSettingsUseCase().first()
                val started = previewPlayer.play(
                    chunks = TtsSentenceChunker.chunk(text),
                    voiceId = voiceId,
                    rate = TtsSpeechRate.coerce(settings.ttsRate),
                    pitch = settings.ttsPitch,
                )
                if (!started) return@launch

                val playbackStarted = withTimeoutOrNull(PREVIEW_START_TIMEOUT_MS) {
                    previewPlayer.state
                        .filter { state -> state == TtsPreviewState.SPEAKING }
                        .first()
                    true
                } ?: false
                if (playbackStarted) {
                    withTimeoutOrNull(PREVIEW_MAX_DURATION_MS) {
                        previewPlayer.state
                            .filter { state -> state == TtsPreviewState.IDLE }
                            .first()
                    }
                }
            } finally {
                if (previewJob === runningJob) {
                    previewJob = null
                    previewPlayer.stop()
                    resumeNarrationAfterPreview()
                }
            }
        }
        previewJob = nextPreviewJob
        nextPreviewJob.start()
    }

    override fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        previewPlayer.stop()
        resumeNarrationAfterPreview()
    }

    override suspend fun canSpeakWord(language: String): Boolean =
        currentWordVoice(language) is WordVoiceResolution.Usable

    override fun speakWord(word: String, language: String) {
        if (isSpeakableWordForm(word)) speakText(prepareWordForSpeech(word), language)
    }

    override fun speakText(text: String, language: String) {
        controllerScope.launch {
            if (text.isBlank()) return@launch
            val resolution = currentWordVoice(language)
            if (resolution !is WordVoiceResolution.Usable) return@launch
            val settings = getReaderSettingsUseCase().first()
            wordCoordinator.speak(
                ResolvedWord(
                    text = text,
                    voiceId = resolution.voiceId,
                    voiceName = resolution.name,
                    isNeural = resolution.isNeural,
                    rate = minOf(TtsSpeechRate.coerce(settings.ttsRate), MAX_WORD_RATE),
                ),
            )
        }
    }

    override suspend fun canSpeakSentence(language: String): Boolean = sentenceVoice(language) != null

    override fun speakSentence(text: String, language: String) {
        controllerScope.launch {
            if (text.isBlank()) return@launch
            val voice = sentenceVoice(language) ?: return@launch
            val settings = getReaderSettingsUseCase().first()
            wordCoordinator.speak(
                ResolvedWord(
                    text = text,
                    voiceId = voice.id,
                    voiceName = voice.name,
                    isNeural = false,
                    rate = minOf(TtsSpeechRate.coerce(settings.ttsRate), MAX_WORD_RATE),
                ),
            )
        }
    }

    private suspend fun sentenceVoice(language: String): TtsVoice? {
        if (!synthesizer.awaitReady()) return null
        val settings = getReaderSettingsUseCase().first()
        return resolveSentenceVoice(language, settings.ttsVoiceId, synthesizer.availableVoices(), synthesizer.defaultVoice()?.id)
    }

    private val _bilingualHints = MutableSharedFlow<BilingualHint>(extraBufferCapacity = 4)
    override val bilingualHints: Flow<BilingualHint> = _bilingualHints.asSharedFlow()
    private var bilingualScope: CoroutineScope? = null
    private var bilingualAudio: com.retro99.reader.ui.tts.TranslationAudio? = null
    private var bilingualTranslator: SentenceTranslator? = null

    /** Ends this reader's bilingual reading: its work, its clips and the translator's open clients. */
    private fun endBilingual() {
        bilingualScope?.cancel()
        bilingualScope = null
        bilingualAudio?.clear()
        // Another reader may have taken the engine's translations over since: only this one's own are dropped.
        val owned = engine.translationAudio === bilingualAudio
        if (owned) { engine.translationAudio = null; engine.translationOnly = false }
        bilingualAudio = null
        if (owned) bilingualTranslator?.close()
        bilingualTranslator = null
    }

    private fun endKeptTranslationsOfThisBook() {
        if (engine.playbackInfo?.bookUuid != book.bookUuid) return
        engine.translationAudio?.clear()
        engine.translationAudio = null
        engine.translationOnly = false
    }

    override val readsTranslations: Boolean get() = true

    override fun setBilingual(translator: SentenceTranslator?, from: String?, to: String?, translationOnly: Boolean) {
        // endBilingual drops only this reader's own translations: another book's reading may play in the background.
        endBilingual()
        val a = bookLanguageCode(from)
        val b = bookLanguageCode(to)
        if (translator == null || !translator.available || a == null || b == null || a == b) {
            // Off: ends a kept reading's translations of this book, never those of another book (playing or set before play).
            endKeptTranslationsOfThisBook()
            return
        }
        endKeptTranslationsOfThisBook()
        // Off the main thread; a failed sentence is skipped, so no handler beyond the supervisor is needed.
        val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        bilingualScope = work
        bilingualTranslator = translator
        val audio = engine.translationAudioFor(work, translator, a, b, { language -> sentenceVoice(language) }) { hint -> _bilingualHints.tryEmit(hint) }
        bilingualAudio = audio
        engine.translationOnly = translationOnly
        engine.translationAudio = audio
    }

    override fun stopWord() {
        wordCoordinator.stop()
    }

    override fun warmUpWordVoice(language: String) {
        controllerScope.launch {
            if (platform.isPowerSaveMode()) return@launch
            val resolution = currentWordVoice(language)
            if (resolution !is WordVoiceResolution.Usable || !resolution.isNeural) return@launch
            synthesizer.warmUp(resolution.voiceId)
        }
    }

    /**
     * Resolves the word voice fresh right before every use, so the hard gates (pack
     * downloaded, Supertonic terms accepted, no preparation running) hold at the moment of
     * synthesis and a word request can never reach the pack install path.
     */
    private suspend fun currentWordVoice(language: String): WordVoiceResolution {
        if (!synthesizer.awaitReady()) return WordVoiceResolution.Hidden
        val settings = getReaderSettingsUseCase().first()
        return resolveWordVoice(
            selectedVoiceId = settings.ttsVoiceId,
            voices = synthesizer.availableVoices(),
            defaultSystemVoiceId = synthesizer.defaultVoice()?.id,
            hasAcceptedSupertonicTerms = supertonicTermsStore.hasAcceptedCurrentTerms(),
            preparingPackage = (preparationStateHolder.state.value as? TtsVoicePreparationState.Running)
                ?.voicePackage,
            language = language,
        )
    }

    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean {
        val voicePackage = voiceId.neuralVoicePackage()
        if (voicePackage == null) {
            return synthesizer.prepareVoice(voiceId, onProgress = onProgress)
        }
        val neuralVoiceId = requireNotNull(voiceId)

        val activePreparation = preparationStateHolder.state.value
        if (activePreparation is TtsVoicePreparationState.Running) {
            if (activePreparation.voicePackage != voicePackage) return false
            return awaitVoicePreparation(voicePackage, onProgress)
        }

        val voice = synthesizer.availableVoices().firstOrNull { candidate ->
            candidate.id == neuralVoiceId
        }
        if (voice?.needsDownload != true && !updateToLatest) {
            // The Voices sheet prepares the voice it just selected: that load is the reader's (a prepare of another voice is not).
            if (neuralVoiceId == selectedSettings.voiceId) return asReader { synthesizer.prepareVoice(neuralVoiceId, onProgress = onProgress) }
            return synthesizer.prepareVoice(neuralVoiceId, onProgress = onProgress)
        }

        platform.ensureNotificationPermission()
        val initialProgress = TtsPreparationProgress.Downloading(
            downloadedBytes = 0L,
            totalBytes = voice?.downloadSizeBytes,
        )
        val shouldStartService = preparationStateHolder.begin(voicePackage, initialProgress)
        if (shouldStartService) {
            try {
                platform.startVoicePreparation(neuralVoiceId, updateToLatest)
            } catch (error: Exception) {
                runCatching { Logger.e(error, tag = TAG) { "Failed to start neural voice preparation service" } }
                preparationStateHolder.markFailed(voicePackage)
            }
        }
        if (!shouldStartService) {
            val runningState = preparationStateHolder.state.value
            if (
                runningState !is TtsVoicePreparationState.Running ||
                runningState.voicePackage != voicePackage
            ) {
                return false
            }
        }
        return awaitVoicePreparation(voicePackage, onProgress)
    }

    /**
     * The sheet's Cancel (QA-BUG-0196): the download runs in the platform (Android's foreground service, iPhone's own
     * scope), so ending the wait for it stops nothing; the platform is told, and its Idle ends the wait as a cancellation.
     */
    override fun isMeteredConnection(): Boolean = platform.isMeteredConnection()

    override fun cancelVoicePreparation(voicePackage: NeuralVoicePackage) {
        val running = preparationStateHolder.state.value as? TtsVoicePreparationState.Running ?: return
        if (running.voicePackage == voicePackage) platform.cancelVoicePreparation(voicePackage)
    }

    private suspend fun awaitVoicePreparation(
        voicePackage: NeuralVoicePackage,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean {
        val finalState = preparationStateHolder.state
            .onEach { state ->
                if (
                    state is TtsVoicePreparationState.Running &&
                    state.voicePackage == voicePackage
                ) {
                    onProgress(state.progress)
                }
            }
            .first { state ->
                state == TtsVoicePreparationState.Idle ||
                        (
                                state is TtsVoicePreparationState.Complete &&
                                        state.voicePackage == voicePackage
                                ) ||
                        (
                                state is TtsVoicePreparationState.Failed &&
                                        state.voicePackage == voicePackage
                                )
            }
        return when (finalState) {
            is TtsVoicePreparationState.Complete -> true
            TtsVoicePreparationState.Idle -> throw CancellationException(
                "Neural voice preparation cancelled",
            )

            is TtsVoicePreparationState.Failed -> false
            is TtsVoicePreparationState.Running -> false
        }
    }

    override suspend fun deleteNeuralVoicePackage(
        voicePackage: NeuralVoicePackage,
    ): Boolean {
        resumeNarrationAfterPreview = false
        stopPreview()
        stop()
        return synthesizer.deleteNeuralVoicePackage(voicePackage)
    }

    override suspend fun enableSentencePlayback(): Boolean {
        isSentencePlaybackEnabled = true
        return loadChapterSentences()
    }

    override fun disableSentencePlayback() {
        isSentencePlaybackEnabled = false
        attempts.cancelActive()
        sentences = emptyList()
        sentencesChapterHref = null
        engine.stop()
    }

    /** The sentence the voice holds (playing or paused), as the page lights it; null when it holds none. */
    private fun heldSentenceLocator(): LocatorState? {
        val page = lastLocator ?: return null
        val elementId = engine.currentSentence.value?.elementId ?: return null
        // A sentence of another chapter is not lit on this page (the follower draws only sentences of the page's chapter).
        val href = (engineChapterHref ?: page.href).takeIf { it.substringBefore('#') == page.href.substringBefore('#') } ?: return null
        return page.sentenceLocator(href, elementId)
    }

    /** A start with no sound ended: failed, the voice stopped and holds nothing; cancelled, the light the tap found comes back. */
    private suspend fun onTappedStartAbandoned(failed: Boolean) {
        val shown = lastLocator?.href
        if (failed) tappedHighlight.failed(heldSentenceLocator(), shown) else tappedHighlight.cancelled(shown)
    }

    /** The tapped sentence as the page lights it: the first part of its element the voice reads, as the follower will draw it. */
    private fun tappedLocator(page: LocatorState, fragmentId: String): LocatorState {
        val locator = page.sentenceLocator(page.href, fragmentId)
        val loaded = sentences.takeIf { sentencesChapterHref == page.href }?.takeIf { it.isNotEmpty() } ?: return locator
        val first = loaded.firstOrNull { it.elementId == fragmentId } ?: return locator
        return locator.copy(readAloudChunk = readAloudChunkOf(loaded, first))
    }

    override fun playFromSentence(fragmentId: String, chapterHref: String?, onAccepted: (String) -> Unit) {
        if (!isSentencePlaybackEnabled || fragmentId.isBlank()) return

        // The tapped sentence is on the page shown; one of another chapter is not lit here.
        val page = lastLocator
        val fixedHref = (chapterHref ?: page?.href)?.substringBefore('#')
            ?.takeIf(bookController::isVisibleFixedResource)
        if (fixedHref == null && page != null &&
            (chapterHref == null || chapterHref.substringBefore('#') == page.href.substringBefore('#'))
        ) {
            val lit = heldSentenceLocator()
            TtsTrace.log("ui.tapLit.ask", "el" to fragmentId)
            // The part the voice will read, when the chapter's sentences are loaded: lit as that part from the first moment.
            val target = tappedLocator(page, fragmentId)
            controllerScope.launch {
                tappedHighlight.tapped(target, lit)
                TtsTrace.log("ui.tapLit.drawn", "el" to fragmentId)
            }
        }
        attempts.requestReplacing(TtsPlaybackAction.SENTENCE_TAP, onAccepted) { attempt ->
            if (fixedHref != null) return@requestReplacing startFixedSentence(attempt, fixedHref, fragmentId)
            val requestedChapterHref = chapterHref ?: lastLocator?.href
            if (!awaitChapter(requestedChapterHref)) {
                return@requestReplacing TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
            }
            if (sentencesChapterHref != requestedChapterHref) {
                sentences = emptyList()
                sentencesChapterHref = null
            }
            if (sentences.isEmpty() && !loadChapterSentences(requestedChapterHref)) {
                return@requestReplacing TtsPlaybackFailureReason.CONTENT_UNAVAILABLE
            }
            var sentenceIndex = sentences.indexOfFirst { sentence ->
                sentence.elementId == fragmentId
            }
            if (sentenceIndex < 0) {
                sentences = emptyList()
                sentencesChapterHref = null
                if (!loadChapterSentences(requestedChapterHref)) {
                    return@requestReplacing TtsPlaybackFailureReason.CONTENT_UNAVAILABLE
                }
                sentenceIndex = sentences.indexOfFirst { sentence ->
                    sentence.elementId == fragmentId
                }
            }
            if (sentenceIndex < 0) return@requestReplacing TtsPlaybackFailureReason.CONTENT_UNAVAILABLE

            // Sentences were not loaded at the tap: the light narrows to the part the voice reads now, still before any audio.
            lastLocator?.let { page -> tappedHighlight.refined(tappedLocator(page, fragmentId)) }
            startPlayback(attempt, sentenceIndex)
        }
    }

    private suspend fun startFixedSentence(
        attempt: TtsPlaybackAttempt,
        href: String,
        fragmentId: String,
    ): TtsPlaybackFailureReason? {
        if (!bookController.isVisibleFixedResource(href)) return TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
        val chapter = bookController.getVisibleFixedChapterSentences(href)
        currentCoroutineContext().ensureActive()
        if (!bookController.isVisibleFixedResource(href)) return TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
        if (chapter.isNullOrEmpty()) return TtsPlaybackFailureReason.CONTENT_UNAVAILABLE
        val elementId = fragmentId.takeIf { requested -> chapter.any { it.elementId == requested } }
            ?: bookController.runPageScriptIn(href) { firstSentenceFromAnchorScript(fragmentId, onlyTouchingAnchor = true) }
                ?.trim()?.removeSurrounding("\"")
        currentCoroutineContext().ensureActive()
        if (!bookController.isVisibleFixedResource(href)) return TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
        if (elementId.isNullOrBlank() || elementId == "null") return TtsPlaybackFailureReason.CONTENT_UNAVAILABLE
        val index = chapter.indexOfFirst { it.elementId == elementId }
        if (index < 0) return TtsPlaybackFailureReason.CONTENT_UNAVAILABLE
        val previousOrder = knownReadingOrder
        val previousSentences = sentences
        val previousHref = sentencesChapterHref
        knownReadingOrder = bookController.readingOrderHrefs()
        sentences = chapter
        sentencesChapterHref = href
        lastLocator?.sentenceLocator(href, elementId)?.let { locator ->
            val target = locator.copy(readAloudChunk = readAloudChunkOf(chapter, chapter[index]))
            tappedHighlight.tapped(target, heldSentenceLocator())
        }
        var started = false
        try {
            return startLoadedPlayback(attempt, index, chapterHref = href, chapterSentences = chapter, visibleFixedHref = href)
                .also { failure -> started = failure == null }
        } finally {
            // A start that failed or was replaced leaves what was loaded before the tap (the light is given back by the tap's own cleanup).
            if (!started) {
                knownReadingOrder = previousOrder
                sentences = previousSentences
                sentencesChapterHref = previousHref
            }
        }
    }

    override fun playFromChapterStart(chapterHref: String) = playChapter(chapterHref, handOver = false)

    override fun continueToChapter(chapterHref: String) = playChapter(chapterHref, handOver = true)

    private fun playChapter(chapterHref: String, handOver: Boolean) {
        if (!isSentencePlaybackEnabled || hasLeftLibrary) return

        // Set before the request: a start dropped behind another attempt still leaves the gap its chapter (F13c A).
        if (handOver) handOverTo = chapterHref
        // The hand-over's token is taken here, as the chapter ends, and belongs to this attempt alone: a repeated request that is dropped
        // behind it must not hand it a newer one. The start checks it when it begins (round 10; per attempt in round 11, item 2).
        // QA-BUG-1165: the token of the hand-over the chapter's end opened, not the one now: the screen waits for the page first, and a Stop in
        // that wait outdates the token, so this start is then refused.
        val token = if (handOver) engine.openedHandOverToken else null
        attempts.request(TtsPlaybackAction.CHAPTER) { attempt -> startChapterOrEnd(attempt, chapterHref, token) }
    }

    private suspend fun startChapterOrEnd(
        attempt: TtsPlaybackAttempt,
        chapterHref: String,
        // The token of the hand-over this attempt belongs to; null: not a hand-over.
        handOverToken: Long?,
    ): TtsPlaybackFailureReason? {
        val handOver = handOverToken != null
        val endedHref = handOverFrom ?: engineChapterHref
        if (handOverToken != null && startOffPage(attempt, chapterHref, handOverToken)) return null
        val failure = startChapter(attempt, chapterHref, handOverToken)
        // A chapter that could not be loaded is not the book's end: Play or Next tries it again (RA-48 b).
        retryChapterHref = chapterHref.takeIf { handOver && failure == TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE }
        if (failure == TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE) chapterHandOverEnded()
        if (handOver && failure == TtsPlaybackFailureReason.CONTENT_UNAVAILABLE) {
            // The hand-over found no chapter with text after the one that ended: the book's
            // end, though files without text (an image colophon) follow it (RA-29 round 2).
            // It ends quietly, on the last page read (RA-48 a).
            engine.markBookEnded()
            endedHref?.let { href -> returnToLastPage(href) }
            return TtsPlaybackFailureReason.OPERATION_CANCELLED
        }
        return failure
    }

    private suspend fun startChapter(
        attempt: TtsPlaybackAttempt,
        chapterHref: String,
        handOverToken: Long?,
    ): TtsPlaybackFailureReason? {
        if (!awaitChapter(chapterHref)) return TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
        val fileHref = chapterHref.substringBefore('#')
        if (sentencesChapterHref != fileHref) {
            sentences = emptyList()
            sentencesChapterHref = null
        }
        // An empty chapter falls through to startPlayback, which walks on to one with text.
        if (sentences.isEmpty()) {
            when (loadChapterText(fileHref)) {
                null -> return TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
                false -> return startPlayback(attempt, sentenceIndex = 0, handOverToken = handOverToken)
                true -> Unit
            }
        }
        val start = chapterJumpStartIndex(
            chapterHref = chapterHref,
            sentences = sentences,
            firstSentenceFrom = { anchor -> bookController.firstSentenceFromAnchor(anchor) },
            // A chapter start is deliberate: its fallback must not use the kept place; startLoadedPlayback drops it once the start begins.
            fallback = { resolveStartIndex(useKept = false) },
        )
        return startPlayback(attempt, sentenceIndex = start, handOverToken = handOverToken)
    }

    /**
     * RA-57: the page left the voice, so the hand-over reads [chapterHref] from the book, as the
     * closed reader's keeper does, and the page stays. False: no text read that way (a chapter
     * without text, or one that cannot be read) or the page follows again; the page then goes.
     */
    private suspend fun startOffPage(attempt: TtsPlaybackAttempt, chapterHref: String, handOverToken: Long): Boolean {
        followLog { "startOffPage($chapterHref) following=${follower.isFollowing.value} hasPage=${bookController.hasPage}" }
        if (follower.isFollowing.value && bookController.hasPage) return false
        val text = closedReaderChapterText() ?: return false
        val fileHref = chapterHref.substringBefore('#')
        val readingOrder = bookController.readingOrderHrefs()
        val at = readingOrder.indexOf(fileHref)
        // Files with no text (an image-only "Part" page) are walked past, as startPlayback does on the
        // page (RA-29). None with text after: the page path ends the book as before (RA-48 a).
        for (href in if (at < 0) listOf(fileHref) else readingOrder.drop(at)) {
            val chapter = text.readAloudSentences(href) ?: return false
            if (chapter.isEmpty()) continue
            // Back to the voice while the chapter was read: the page goes with it.
            if (follower.isFollowing.value && bookController.hasPage) return false
            if (!bookController.hasPage) {
                handedOverWithoutPage = true
                followLog { "handedOverWithoutPage set ($href)" }
            }
            followLog { "startOffPage: reads $href from the book, the page stays" }
            startLoadedPlayback(attempt, sentenceIndex = 0, handOverToken = handOverToken, chapterHref = href, chapterSentences = chapter)
            return true
        }
        return false
    }

    override fun togglePlayback() {
        // Play in a hand-over that was paused before its next chapter was asked for: the screen's own start is still to come and reads on once
        // released. A fresh start from the page would read the chapter that just ended from its top (QA-BUG-1190).
        if (engine.isHandOverPaused && handOverTo == null && handOverFrom != null) {
            engine.resume()
            return
        }
        val pausePage = manuallyTurnedPage?.takeIf {
            platform.keepsManuallyPausedPageOnReopen && bookController.hasPage &&
                engine.isSessionRunning.value && !follower.isFollowing.value && it.isSameReadingPage(lastLocator)
        }
        val sentence = engine.currentSentence.value
        attempts.onTogglePressed(resume = ::resumePausedSession, freshStart = ::startFreshFromPlay)
        val revision = engine.heldPauseRevision
        manualReaderPause = if (pausePage != null && sentence?.elementId != null && revision != null) {
            ManualReaderPause(pausePage, sentence, revision)
        } else {
            null
        }
    }

    /** Play with a sentence held: the paused session reads on. */
    private suspend fun resumePausedSession(attempt: TtsPlaybackAttempt): TtsPlaybackFailureReason? {
        attempts.prepareStart(attempt)
        // Play is the reader asking to hear: a page left behind (a swipe, a stray edge tap, another chapter) goes
        // back to the voice with its highlight, so "Back to listening" is not what Play ends on (QA-BUG-0723, 0724).
        val plan = pausedStart.playStart(heldAt(), lastLocator)
        pausedStart.clear()
        jumpLanding = false // Play consumes the landing: a later move with no touch is not a jump
        val readerWas = lastLocator
        val goesBack = plan is PlayStart.ResumeVoice && readerWas != null && pageLeft(engineChapterHref)
        _playWentBack.value = if (goesBack && readerWas != null) {
            PlayWentBack(toHref = engineChapterHref.orEmpty(), readerWas = readerWas, toJump = false)
        } else {
            null
        }
        if (goesBack) {
            runCatching { Logger.d(tag = "PlayBack") { "Notice armed, voice on ${engine.currentSentence.value?.watchKey()}" } }
            wentBackWatch.arm(engine.currentSentence.value?.watchKey())
        }
        if (goesBack) followVoice()
        // A resume of a paused session is a start for whoever asked for it (a Listen over a paused book of its own).
        return if (engine.takePlayback(attempt.owner)) {
            engine.resume()
            null
        } else {
            TtsPlaybackFailureReason.OPERATION_CANCELLED // the Listen that asked was cancelled
        }
    }

    /** Play with no sentence held: the chapter the hand-over or a retry waits for, else where the user paused. */
    private suspend fun startFreshFromPlay(attempt: TtsPlaybackAttempt): TtsPlaybackFailureReason? {
        val next = retryChapterHref ?: handOverTo?.takeIf { engine.isHandingOver }
        try {
            return next?.let { href -> retryChapter(attempt, href) } ?: startFromPausedPlace(attempt)
        } finally {
            jumpLanding = false // consumed, also when the start failed (QA-BUG-0724)
        }
    }

    /** Play with no sentence held: where [pausedStart] says (QA-BUG-0724), else the page shown as before. */
    private suspend fun startFromPausedPlace(attempt: TtsPlaybackAttempt): TtsPlaybackFailureReason? {
        val readerWas = lastLocator
        val endPause = engine.chapterEndPause?.takeIf { engine.bookUuid == book.bookUuid }
        val plan = pausedStart.playStart(endPause?.nextHref?.substringBefore('#'), readerWas)
        pausedStart.clear()
        _playWentBack.value = null
        when (plan) {
            PlayStart.FromPage -> Unit
            is PlayStart.FromJump -> {
                // Swiped away since the jump: the page goes back to where it landed, and reading starts from it.
                if (readerWas != null && (readerWas.href != plan.spot.href || readerWas.progression != plan.spot.progression)) {
                    _playWentBack.value = PlayWentBack(toHref = plan.spot.href, readerWas = readerWas, toJump = true)
                    wentBackWatch.arm(null)
                    // The chapter first, with its sentence marks; then the page of the landing in it.
                    if (readerWas.href != plan.spot.href) awaitChapter(plan.spot.href)
                    bookController.goToLocator(plan.spot)
                    // The reading starts from the page it lands on, which the page reports once it has moved.
                    withTimeoutOrNull(PAUSED_JUMP_SETTLE_MS) {
                        bookController.currentLocator.first { shown ->
                            shown.href.substringBefore('#') == plan.spot.href.substringBefore('#') &&
                                abs((shown.progression ?: 0.0) - (plan.spot.progression ?: 0.0)) < 0.01
                        }
                    }
                }
            }
            is PlayStart.ResumeVoice -> {
                // "End of ch.": the voice waits at the start of the next chapter, wherever the page was swiped to.
                if (endPause != null) {
                    if (readerWas != null && readerWas.href != plan.href) {
                        _playWentBack.value = PlayWentBack(toHref = plan.href, readerWas = readerWas, toJump = false)
                        wentBackWatch.arm(null)
                    }
                    return startChapterOrEnd(attempt, endPause.nextHref, handOverToken = null)
                }
            }
        }
        return startPlayback(attempt)
    }

    private suspend fun retryChapter(attempt: TtsPlaybackAttempt, href: String): TtsPlaybackFailureReason? {
        retryChapterHref = null
        engine.reopenHandOver()
        // Play opened a new hand-over: this attempt's token is the one it just opened.
        return startChapterOrEnd(attempt, href, handOverToken = engine.handOverToken)
    }

    override fun pause() {
        engine.pause()
    }

    override fun chapterHandOverEnded() {
        handOverFrom = null
        handOverTo = null
        engine.endChapterGap()
    }

    override fun pausedAtChapterEnd(nextChapterHref: String) {
        engine.chapterEndPause = (handOverFrom ?: engineChapterHref)?.let { ended -> ChapterEndPause(ended, nextChapterHref) }
        chapterHandOverEnded()
        // As the closed reader's keeper does: a reopen and Play go on from the next chapter.
        sentencePlaceSaver.saveChapterStart(nextChapterHref)
    }

    override fun resume() {
        engine.resume()
    }

    override fun stop() = stopPlayback(keepPreparationOfferAnswer = false)

    override fun stopForChapterSkip() = stopPlayback(keepPreparationOfferAnswer = true)

    private fun stopPlayback(keepPreparationOfferAnswer: Boolean) {
        pausedStart.clear() // a stop holds nothing: Play reads the page shown (QA-BUG-0724)
        _playWentBack.value = null // and the notice about that reading goes
        jumpLanding = false
        handOverFrom = null
        retryChapterHref = null
        handOverTo = null
        attempts.cancelActive()
        engine.stop(keepPreparationOfferAnswer = keepPreparationOfferAnswer)
    }

    override fun followVoice() {
        followLog { "followVoice(): chapter=$engineChapterHref sentence=${engine.currentSentence.value != null}" }
        controllerScope.launch {
            val href = engineChapterHref ?: return@launch
            if (engine.currentSentence.value == null) return@launch
            // The voice's chapter first, with its sentence marks, then its sentence.
            if (!awaitChapter(href)) return@launch
            if (sentencesChapterHref != href) loadChapterSentences(href)
            follower.backToVoice()
        }
    }

    override fun onViewportResized() = follower.viewportResized()

    override fun onUserNavigation() {
        follower.readerTouchedPage()
        endLanding()
        _playWentBack.value = null
        jumpLanding = false // a page turned by the reader's hand (a tap, a volume key) is not a jump's landing
    }

    override fun onReaderPageTurn() {
        onUserNavigation()
        if (platform.keepsManuallyPausedPageOnReopen) noteManualPageTurn()
    }

    private fun noteManualPageTurn() {
        manualTurnWindow?.cancel()
        manualTurnWindow = controllerScope.launch { delay(PAGE_TOUCH_MOVE_WINDOW_MS) }
    }

    override fun onDeliberateJump() {
        if (platform.keepsManuallyPausedPageOnReopen) {
            manualTurnWindow?.cancel()
            manuallyTurnedPage = null
            manualReaderPause = null
        }
        val held = heldAt()
        val here = lastLocator
        // The same jump reported again (navigateKeepingAudio, then beginNavigation inside it) finds the sentence already let go.
        jumpLanding = held != null || pausedStart.hasJump
        touchBeforeJump = pageJustTouched // a tap that showed the controls, then this pick: the pick wins
        if (!jumpLanding) return
        // The paused sentence is let go first: with no page known yet, the first place that comes is the jump's spot.
        if (here == null) pausedStart.expectJump()
        followLog { "deliberate jump while paused (held in $held): the start moves to the place it lands on" }
        if (here != null) pausedStart.navigated(NavigationKind.JUMP, here, held)
        // The paused sentence is let go: Play reads from the place the jump chose, not where the voice stopped.
        if (engine.currentSentence.value != null && !engine.isSessionRunning.value && !engine.isHandingOver) engine.stop()
    }

    /** The chapter Play would resume in: the paused sentence's, or the chapter "End of ch." waits to read (QA-BUG-0724). */
    private fun heldAt(): String? =
        engine.chapterEndPause?.takeIf { engine.bookUuid == book.bookUuid }?.nextHref?.substringBefore('#')
            ?: engineChapterHref.takeIf {
                engine.currentSentence.value != null && !engine.isSessionRunning.value && !engine.isHandingOver
            }

    /** Whether the page left the place Play resumes at: another chapter, or a page the voice's sentence is not on. */
    private fun pageLeft(toHref: String?): Boolean =
        !follower.isFollowing.value || (toHref != null && lastLocator?.href?.substringBefore('#') != toHref.substringBefore('#'))

    private fun startLanding(land: suspend () -> Unit) {
        landing?.cancel()
        landing = controllerScope.launch { land() }
    }

    /** No later landing, no second look, following left as the page decides. */
    private fun endLanding() {
        if (landing?.isActive != true) return
        landing?.cancel()
        landing = null
        runCatching { Logger.d(tag = TAG) { "Reopen landing ended: the reader moved the page" } }
    }

    override fun isReadingThisBook(): Boolean = engine.isPlayingBook(book.bookUuid)

    override fun setRate(rate: Float) {
        selectedSettings.chooseRate(rate)
        restartForSettingsChange()
    }

    override fun setPitch(pitch: Float) {
        selectedSettings.choosePitch(pitch)
        restartForSettingsChange()
    }

    private fun restartForSettingsChange() {
        // The voice, speed or pitch decides which prepared audio counts, so the row has to
        // be read again for the new setting.
        refreshPreparedAudio()
        attempts.onSettingsChanged()
        onVoiceSettingsChanged()
    }

    /** The voice, speed or pitch in force changed; preparation follows it (QA-BUG-2495). */
    protected open fun onVoiceSettingsChanged() = Unit

    /** Plays [index] again with the voice, speed and pitch in force right now. */
    private suspend fun restartAtIndex(index: Int) {
        engine.playFrom(
            index = index,
            voiceId = voiceId,
            rate = rate,
            pitch = pitch,
            completeChapterOnEnd = true,
            showPlaybackNotification = true,
        )
    }

    override fun skipToNextSentence() {
        val retry = retryChapterHref
        if (retry != null && engine.currentSentence.value == null) {
            // As Play does (retryChapter): a hand-over is open while the chapter loads, so the page move of the retry is not a stop,
            // and the attempt's token is the one just opened (round 11: any stop now ends the token it holds).
            engine.reopenHandOver()
            return continueToChapter(retry)
        }
        engine.skipToNextSentence()
    }

    override val isBookEnded: Boolean get() = engine.bookEnded && engine.bookUuid == book.bookUuid

    override fun skipToPreviousSentence() {
        engine.skipToPreviousSentence()
    }

    override fun readerClosing(href: String?, progression: Double?) {
        // A start that has not produced audio yet ends when the visible reader closes,
        // rather than timing out seconds later on Home.
        if (!engine.isPlayingBook(book.bookUuid) && !engine.isBetweenChapters) {
            attempts.cancelActive()
        }
        if (!platform.keepsManuallyPausedPageOnReopen || manualPageFrozenAtReaderClose) return
        // The outgoing navigator can repaginate as its controls disappear after Back has saved the page.
        manualPageFrozenAtReaderClose = true
        manualReaderPause = manualReaderPause?.takeIf { it.page.href == href && it.page.progression == progression }
    }

    override fun close() {
        sentencePlaceSaver.flush()
        var keptReading = false
        if (newestReader === readerToken) {
            newestReader = null
            keptReading = keepReadingAfterClose()
            attempts.close()
        }
        // The @Single engine must not keep this closed reader and its book controller (RA-34 review).
        if (engine.nextChapterOpening === nextChapterOpeningLookup) engine.nextChapterOpening = null
        stopPreview()
        wordCoordinator.close()
        wordPlayer.close()
        previewPlayer.close()
        // Read-aloud goes on after the reader closes, so its translations do too, until that reading ends.
        val keeping = closedReaderKeeping
        if (keptReading && keeping != null) keeping.invokeOnCompletion { endBilingual() } else endBilingual()
        TtsTrace.log("reader.closed", "keptReading" to keptReading)
        controllerScope.cancel()
    }

    /**
     * RA-11: narration and the audiobook player keep playing when their screen closes, so read
     * aloud does too. The place saving and the chapter hand-off this screen did go on without
     * it, until the reading ends or a reader opens on the book again.
     */
    private fun keepReadingAfterClose(): Boolean {
        val chapterText = closedReaderChapterText() ?: return false
        val reading = engine.isPlayingBook(book.bookUuid)
        // Closed between chapters: the engine still holds this book and the next chapter is due.
        val gapFrom = handOverFrom.takeIf { !reading && engine.bookUuid == book.bookUuid && engine.isBetweenChapters }
        // Paused by "End of ch." with the reader open: Play from the media card reads the next chapter.
        val pausedFrom = engine.chapterEndPause.takeIf { !reading && gapFrom == null && engine.bookUuid == book.bookUuid }
        if (!reading && gapFrom == null && pausedFrom == null) return false
        val readingOrder = knownReadingOrder
        val chapterHrefs = readingOrder.ifEmpty { chapterText.chapterHrefs() }
        val voice = voiceId
        val speechPitch = pitch
        val artwork = coverArtwork
        val toc = tableOfContents()
        val keeper = ReadAloudClosedReaderKeeper(
            engine = engine,
            bookUuid = book.bookUuid,
            chapterHrefs = chapterHrefs,
            chapterSentences = chapterText::readAloudSentences,
            savePlace = book.saveSentencePlace,
            playChapter = { href, chapterSentences ->
                // The same rule as with the reader open (RA-38), so the media card names the same chapter.
                val titles = readAloudChapterTitles(toc, readingOrder, href, chapterSentences, null, null)
                engine.setPlaybackInfo(
                    TtsPlaybackInfo(
                        serverId = book.serverId,
                        bookUuid = book.bookUuid,
                        bookType = book.bookType,
                        bookTitle = book.title() ?: DEFAULT_BOOK_TITLE,
                        chapterTitle = titles.firstOrNull(),
                        coverArtwork = artwork,
                        chapterHref = href,
                        sentenceChapterTitles = titles,
                        // As with the reader open: the book's last chapter ends the book (RA-29).
                        isLastChapter = chapterHrefs.lastOrNull() == href,
                        bookLanguage = book.language,
                    ),
                )
                engine.setSentences(chapterSentences)
                engine.playFrom(
                    index = 0,
                    voiceId = voice,
                    rate = engine.sessionRate,
                    pitch = speechPitch,
                    showPlaybackNotification = true,
                    // A Next pressed during the hand-over moves the new chapter's start on (RA-29).
                    handOver = true,
                )
            },
            leftLibrary = book.leftLibrary,
            clearPlace = book.clearSentencePlace,
            // The keeper's own "End of ch." wait: the next chapter's start kept, the player held for Play.
            sleepTimer = if (pausedFrom != null) KeptSleepTimer(atChapterEnd = true) else keptSleepTimer,
            manualReaderPause = manualReaderPause?.takeIf {
                it.stillHeldBy(engine) && (manualPageFrozenAtReaderClose || it.page.isSameReadingPage(lastLocator))
            },
        )
        keepScreenless(keeper, handOverFrom = gapFrom ?: pausedFrom?.endedHref, playAt = pausedFrom?.nextHref)
        return true
    }

    /** Where the chapters come from with no reader on screen; null keeps read aloud to the screen. */
    protected open fun closedReaderChapterText(): ChapterTextSource? = null

    /** RA-34: the first sentences of the chapter after [chapterHref], read from the book. */
    private suspend fun nextChapterOpening(bookUuid: String, chapterHref: String): List<String>? {
        if (bookUuid != book.bookUuid) return null
        val text = closedReaderChapterText() ?: return null
        val order = knownReadingOrder.ifEmpty { runCatching { bookController.readingOrderHrefs() }.getOrDefault(emptyList()) }
            .ifEmpty { text.chapterHrefs() }
        val at = order.indexOf(chapterHref.substringBefore('#')).takeIf { it >= 0 } ?: return null
        val next = order.getOrNull(at + 1) ?: return null
        return text.readAloudSentences(next)?.map { sentence -> sentence.text }
    }

    /**
     * Reopened after read aloud went on past the closed reader and has stopped: go to the
     * sentence it reached (RA-11). Its marks exist once the chapter's sentences are read.
     */
    private suspend fun landOnClosedReaderPlace(saved: ReadAloudSentencePlace) {
        // Reading on another device after the place was saved wins.
        val place = closedPlaceToLand(saved, book.otherDeviceReadAtMs()) ?: return
        withTimeoutOrNull(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS) { readyChapterHref.first { it != null } } ?: return
        if (!awaitChapter(place.href)) return
        // Only the chapter was kept (a media-overlay book): its start is the place.
        val elementId = place.elementId ?: return
        // A Stop: the page goes to where reading stopped, and nothing is lit there (QA-BUG-1186). A pause keeps its sentence lit.
        landOnSentence(place.href, elementId, durationMs = 0L, lit = false)
    }

    /**
     * Turns to [elementId]'s page with its highlight, the way the voice turns to a sentence
     * (round 3, finding 1): by the sentence, never by a page's progression. Waits until the
     * reader has laid the chapter out (the read aloud bar's room repaginates it after the
     * chapter is shown), looks again once the page settled, and logs after the turn.
     */
    private suspend fun landOnSentence(href: String, elementId: String, durationMs: Long, lit: Boolean = true) {
        withTimeoutOrNull(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS) { readyChapterHref.first { it != null } } ?: return
        if (!awaitChapter(href)) return
        awaitLayoutSettled()
        // A Play inside the settle wait has the voice reading and lighting its own sentence: a landing on where reading
        // stopped would light that one over it, or unlight the voice's (QA-BUG-1193).
        fun voiceStarted() = !lit && engine.currentSentence.value != null
        if (voiceStarted()) return
        if (!loadChapterSentences(href)) return
        if (sentences.none { sentence -> sentence.elementId == elementId }) return
        val sentence = lastLocator?.sentenceLocator(href, elementId) ?: return
        if (voiceStarted()) return
        follower.landOn(sentence, durationMs)
        awaitLayoutSettled()
        if (voiceStarted()) return
        // A layout pass after the turn took the page back: once more.
        if (!isOnPage(elementId)) {
            follower.landOn(sentence, durationMs)
            awaitLayoutSettled()
            if (voiceStarted()) return
        }
        if (!lit) follower.unlight()
        logLanding(stoppedAt = elementId)
    }

    /** Until the page has not moved for [LAYOUT_SETTLE_MS], at most the chapter-ready timeout. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private suspend fun awaitLayoutSettled() {
        withTimeoutOrNull(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS) { bookController.currentLocator.debounce(LAYOUT_SETTLE_MS).first() }
    }

    /** Names the sentence read aloud stopped at and the first one on the page landed on (RA-11 checks). */
    private suspend fun logLanding(stoppedAt: String) {
        val landedOn = runCatching { bookController.getVisibleSentenceId() }.getOrNull()
        val onPage = runCatching { isOnPage(stoppedAt) }.getOrDefault(false)
        runCatching { Logger.d(tag = TAG) { "Reopen landed: stopped at $stoppedAt, page starts at $landedOn, stopped sentence on page=$onPage" } }
    }

    /** Reopened on reading paused while the reader was closed: the paused sentence's page, highlighted. */
    private suspend fun landOnPausedSentence() {
        val href = engineChapterHref ?: return
        val sentence = engine.currentSentence.value ?: return
        val elementId = sentence.elementId ?: return
        landOnSentence(href, elementId, engine.currentSentenceDurationMs.value)
    }

    protected fun refreshPreparedAudio() {
        preparedAudioRevision.value += 1
    }

    private fun resumeNarrationAfterPreview() {
        if (!resumeNarrationAfterPreview) return
        resumeNarrationAfterPreview = false
        if (engine.currentSentence.value != null) {
            attempts.request(TtsPlaybackAction.PREVIEW_RESUME) {
                attempts.prepareStart(it)
                engine.resume()
                null
            }
        } else if (isSentencePlaybackEnabled) {
            attempts.request(TtsPlaybackAction.PREVIEW_RESUME) { attempt ->
                startPlayback(attempt)
            }
        }
    }

    /**
     * Starts where there is something to read: here, or in the next chapter that has text
     * (TTS-F14). The decision itself is [startAtFirstChapterWithText], so it can be tested.
     */
    private suspend fun startPlayback(
        attempt: TtsPlaybackAttempt,
        sentenceIndex: Int? = null,
        handOverToken: Long? = null,
    ): TtsPlaybackFailureReason? {
        val readingOrder = bookController.readingOrderHrefs()
        knownReadingOrder = readingOrder
        val startHref = lastLocator?.href
        val failure = startAtFirstChapterWithText(
            maxChapterMoves = readingOrder.size,
            // The page's chapter: the page may have left the voice's chapter before it stopped.
            hasSentencesHere = { if (loadedSentencesArePages(sentences, sentencesChapterHref, lastLocator?.href)) true else loadChapterText() },
            startHere = { startLoadedPlayback(attempt, sentenceIndex, handOverToken) },
            goToNextChapter = { goToNextChapter(readingOrder) },
            // A plain Play (no index, no hand-over) that walked past an empty chapter is not a deliberate start: it may still use the kept place.
            startAtChapterStart = {
                startLoadedPlayback(attempt, sentenceIndex = if (sentenceIndex == null && handOverToken == null) null else 0, handOverToken = handOverToken)
            },
        )
        // Play on files with no text up to the book's end ends the book as the hand-over does (F13b 2).
        if (handOverToken == null && failure == TtsPlaybackFailureReason.CONTENT_UNAVAILABLE && endBookBefore(startHref, readingOrder)) {
            return TtsPlaybackFailureReason.OPERATION_CANCELLED
        }
        return failure
    }

    /**
     * Ends the book quietly on the last page with text before [href]; false when there is none or one cannot be read. The chapter is
     * found from the book's text, not by turning to each file (F13c D): the page turns once, and a slow page
     * still ends quietly.
     */
    private suspend fun endBookBefore(href: String?, readingOrder: List<String>): Boolean {
        val text = closedReaderChapterText() ?: return false
        for (candidate in readingOrder.take(readingOrder.indexOf(href).coerceAtLeast(0)).asReversed()) {
            // A chapter that cannot be read may hold text: stop rather than end the book before it (F13 round 4).
            val sentences = text.readAloudSentences(candidate) ?: return false
            if (sentences.isEmpty()) continue
            engine.markBookEnded()
            returnToLastPage(candidate)
            return true
        }
        return false
    }

    /** Moves one chapter forward in the spine; false at the end of the book, null when it could not (RA-48). */
    private suspend fun goToNextChapter(readingOrder: List<String>): Boolean? {
        val currentHref = lastLocator?.href ?: return null
        val currentIndex = readingOrder.indexOf(currentHref)
        if (currentIndex < 0) return null
        val nextHref = readingOrder.getOrNull(currentIndex + 1) ?: return false
        return awaitChapter(nextHref).takeIf { it }
    }

    /** The book ended after [href], in chapters with no text: the page goes back to its last sentence (RA-48 a). */
    private suspend fun returnToLastPage(href: String) {
        if (!awaitChapter(href) || !loadChapterSentences(href)) return
        val elementId = sentences.lastOrNull { sentence -> sentence.elementId != null }?.elementId ?: return
        val sentence = lastLocator?.sentenceLocator(href, elementId) ?: return
        follower.landOn(sentence, 0L)
    }

    private suspend fun startLoadedPlayback(
        attempt: TtsPlaybackAttempt,
        sentenceIndex: Int? = null,
        handOverToken: Long? = null,
        // The page's chapter, or one read from the book off the page (RA-57).
        chapterHref: String? = sentencesChapterHref,
        chapterSentences: List<TtsSentence> = sentences,
        visibleFixedHref: String? = null,
    ): TtsPlaybackFailureReason? {
        pausedStart.clear() // a reading starts here: nothing of an earlier pause is held (QA-BUG-0724)
        jumpLanding = false
        val settings = getReaderSettingsUseCase().first()
        selectedSettings.applySaved(
            voiceId = settings.ttsVoiceId,
            rate = settings.ttsRate,
            pitch = settings.ttsPitch,
        )

        // A media session's notification needs no permission: Play never waits on the ask (RA-27).
        controllerScope.launch { platform.ensureNotificationPermission() }
        chapterStartBegins()
        try {
            // Before the start timer runs: a fetch can take longer than a start may.
            beforeChapterPlays(chapterHref)
            if (visibleFixedHref != null && !bookController.isVisibleFixedResource(visibleFixedHref)) {
                return TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
            }
            attempts.prepareStart(attempt)
            // The voice is asked for by this attempt's owner (a Listen's hidden reader or the user); a cancelled Listen's start is refused.
            // A chapter hand-over or a retry goes on with the voice that plays: it keeps its owner.
            if (handOverToken != null) {
                if (!engine.takeHandOver(handOverToken)) return TtsPlaybackFailureReason.OPERATION_CANCELLED
            } else if (!engine.takePlayback(attempt.owner)) {
                return TtsPlaybackFailureReason.OPERATION_CANCELLED
            }
            engine.setPlaybackOperationCorrelationId(attempt.correlationId)
            engine.setPlaybackInfo(createPlaybackInfo(chapterHref, chapterSentences))
            engine.setSentences(chapterSentences)
            engineChapterHref = chapterHref
            // A start the engine refused (a Stop outdated the hand-over meanwhile) ends the attempt, or it waits for the start timeout.
            // QA-BUG-1194: a tap or a chapter start passes its index, a plain Play asks for the kept place; either lets it go only once the start began.
            val startIndex = sentenceIndex ?: resolveStartIndex()
            val started = engine.playFrom(
                index = startIndex,
                voiceId = voiceId,
                rate = rate,
                pitch = pitch,
                showPlaybackNotification = true,
                handOver = handOverToken != null,
                handOverToken = handOverToken,
            )
            if (!started) return TtsPlaybackFailureReason.OPERATION_CANCELLED
            // Only a start that began lets the kept place go: a plain Play used it, a tap, a chapter start or a hand-over passed its own index (QA-BUG-1194).
            dropKeptPlace()
        } finally {
            chapterStartFinished()
        }
        return null
    }

    /**
     * Runs [block] as the reader itself: every start an attempt makes (chapter start, a voice, speed or pitch restart, resume) and the
     * prepare of the chosen voice. iPhone marks it for its memory guard, so a switch of neural voice may let go of the reader's own engine.
     */
    protected open suspend fun <T> asReader(block: suspend () -> T): T = block()

    /** A start of the reader (every attempt's start), as [asReader]. iPhone also tells its memory guard a start begins. */
    protected open suspend fun <T> asReaderStart(action: TtsPlaybackAction, block: suspend () -> T): T = asReader(block)

    /** iPhone: a start whose neural warm-up was refused reads on in the voice in force after it (see [TtsPlaybackAttempts]); false elsewhere. */
    protected open val readsOnAfterRefusedWarmUp: Boolean get() = false

    /** Platform step before a chapter starts, such as fetching its prepared audio (iPhone, R7b). */
    protected open suspend fun beforeChapterPlays(chapterHref: String?) = Unit

    /** A chapter start begins: [beforeChapterPlays], then the engine's start. iPhone holds its neural model in use until [chapterStartFinished]. */
    protected open fun chapterStartBegins() = Unit

    /** The chapter start ended, the engine having taken over (or it failed or was cancelled): always paired with [chapterStartBegins]. */
    protected open fun chapterStartFinished() = Unit

    /** The book's Contents, for the media notification's chapter line (RA-38). */
    protected open fun tableOfContents(): List<TocItemUiModel> = emptyList()

    private suspend fun createPlaybackInfo(chapterHref: String?, chapterSentences: List<TtsSentence>): TtsPlaybackInfo {
        if (!isCoverArtworkLoaded) {
            coverArtwork = book.cover()
            isCoverArtworkLoaded = true
        }
        val chapterTitles = readAloudChapterTitles(
            toc = tableOfContents(),
            readingOrder = bookController.searchReadingOrder(),
            chapterHref = chapterHref,
            sentences = chapterSentences,
            locatorHref = lastLocator?.href,
            locatorTitle = lastLocator?.title,
        )
        return TtsPlaybackInfo(
            serverId = book.serverId,
            bookUuid = book.bookUuid,
            bookType = book.bookType,
            bookTitle = book.title() ?: DEFAULT_BOOK_TITLE,
            chapterTitle = chapterTitles.firstOrNull(),
            coverArtwork = coverArtwork,
            chapterHref = chapterHref,
            sentenceChapterTitles = chapterTitles,
            isLastChapter = chapterHref != null &&
                bookController.readingOrderHrefs().lastOrNull() == chapterHref,
            bookLanguage = book.language,
        )
    }

    private suspend fun awaitChapter(chapterHref: String?): Boolean {
        if (chapterHref == null) return true
        // A contents entry can carry an anchor; the locator only ever names the file.
        val fileHref = chapterHref.substringBefore('#')
        if (lastLocator?.href != fileHref) {
            bookController.goToTocEntry(tableOfContents(), chapterHref)
        }
        return withTimeoutOrNull(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS) {
            readyChapterHref.first { readyHref -> readyHref == fileHref }
            true
        } ?: false
    }

    private suspend fun loadChapterSentences(
        expectedChapterHref: String? = lastLocator?.href,
    ): Boolean = loadChapterText(expectedChapterHref) == true

    /** Loads the chapter's sentences: true with text, false with none, null when it could not be loaded (RA-48). */
    private suspend fun loadChapterText(
        expectedChapterHref: String? = lastLocator?.href,
    ): Boolean? {
        val chapterHref = expectedChapterHref
            ?: withTimeoutOrNull(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS) {
                readyChapterHref.first { href -> href != null }
            }
            ?: return null
        if (lastLocator?.href != chapterHref) return null

        val fixed = bookController.isVisibleFixedResource(chapterHref)
        val chapterSentences = if (fixed) bookController.getVisibleFixedChapterSentences(chapterHref) ?: return null
            else bookController.getChapterSentences()
        if (lastLocator?.href != chapterHref || fixed && !bookController.isVisibleFixedResource(chapterHref)) return null
        if (chapterSentences.isEmpty()) return false

        sentences = chapterSentences
        sentencesChapterHref = chapterHref
        if (isSentencePlaybackEnabled) {
            bookController.enableSentenceTapDetection()
        }
        return true
    }

    /** The first sentence on screen in the loaded chapter, or 0. */
    protected suspend fun resolveStartIndex(useKept: Boolean = true): Int {
        // After a reopen or process death: the sentence kept, when it is in this chapter (RA-12).
        placeRead.await()
        val kept = resumePlace.takeIf { useKept } // let go by the caller once the start began (QA-BUG-1194 round 5)
        val visibleId = bookController.getVisibleSentenceId()
        val pageFirst = visibleId?.let { id -> sentences.indexOfFirst { it.elementId == id } } ?: -1
        val fromKept = resumeIndexFromPlace(
            kept, sentencesChapterHref, sentences,
            firstVisibleElementId = { visibleId },
            fromEarlierProcess = kept.isFromEarlierProcess(),
            isOnPage = ::isOnPage,
        )
        val chosen = fromKept ?: pageFirst.coerceAtLeast(0)
        // QA-BUG-1194: a later sighting of a Play that did not start on the page shown can be told from this line.
        runCatching { Logger.d(tag = TAG) { "Play start: chosen idx=$chosen, first idx on page=$pageFirst, from kept place=${fromKept != null}" } }
        return chosen
    }

    /**
     * The page shown may be a document without the sentence marks: built again under the same chapter (scroll mode
     * switched, a rotation, the chapter loaded again after paging two away) or another chapter turned to while the
     * voice reads its own. The highlight and the double tap both need the marks, so they are put back, with the tap
     * listener and the highlight of the sentence being read (QA-BUG-0686). One selector asks; a page
     * that does not answer is asked once more and then left alone, never read as unmarked.
     */
    /** A newer ask replaces one not yet answered and keeps its refollow: the reflow's own page report comes after it. */
    private fun askMarks(pageHref: String, refollow: Boolean = false) {
        followLog { "askMarks($pageHref, refollow=$refollow) following=${follower.isFollowing.value}" }
        marksWanted.update { pending -> MarksAsk(pageHref, refollow || pending?.refollow == true) }
    }

    /** False: the page did not answer, so the ask is kept (with its refollow) to be tried again. */
    private suspend fun restoreMarks(ask: MarksAsk): Boolean {
        val pageHref = ask.pageHref
        val narratedHref = engineChapterHref.takeIf { engine.currentSentence.value != null }
        if (!isSentencePlaybackEnabled && narratedHref == null) return true
        if (pageHref in chaptersWithoutSentences) return true
        TtsTrace.log("ui.marks.ask", "ch" to pageHref)
        var marks = bookController.sentenceMarks()
        TtsTrace.log("ui.marks", "ch" to pageHref, "state" to marks)
        if (marks == SentenceMarks.UNKNOWN) {
            delay(MARKS_RETRY_MS)
            marks = bookController.sentenceMarks()
        }
        val voicePage = pageHref == narratedHref
        if (marks == SentenceMarks.MISSING) {
            if (voicePage) highlightUndone = true
            // Null: the page did not answer, so the next move asks again; only a chapter that answered "none" is left alone.
            val found = bookController.getChapterSentencesOrNull() ?: return false
            if (found.isEmpty()) {
                chaptersWithoutSentences += pageHref
                return true
            }
        } else if (marks != SentenceMarks.PRESENT) {
            return false
        }
        // Whole whatever the probe said: a run cancelled by a newer page leaves the spans in and the rest undone, which
        // the next run's probe reads as PRESENT, so it finishes the job. Cancelled at once by a newer page, never held up
        // by a page that does not answer. (A page with its highlight is not redrawn on every move: it would blink.)
        if (isSentencePlaybackEnabled) bookController.enableSentenceTapDetection()
        val narratedNow = engineChapterHref.takeIf { engine.currentSentence.value != null }
        if (pageHref != narratedNow || engine.currentSentence.value?.elementId == null) return true
        if (!highlightUndone) return true
        follower.redraw(refollow = ask.refollow) { engine.isSessionRunning.value }
        highlightUndone = false
        return true
    }

    private suspend fun isOnPage(elementId: String): Boolean =
        bookController.checkSentenceVisibility(elementId).visibleFraction > 0.0

    private fun LocatorState.isSameReadingPage(other: LocatorState?): Boolean =
        href == other?.href && progression == other.progression

    /**
     * The sentence's place: its chapter and its id, never the shown page's progression, which
     * would take the page back where it is (round 3, finding 1).
     */
    private fun LocatorState.sentenceLocator(href: String, elementId: String): LocatorState =
        copy(href = href, progression = null, position = null, totalProgression = null, fragments = listOf(elementId))

    internal companion object {
        /** The phone reader can rejoin a session started from the car exactly as it rejoins its own closed reader. */
        internal fun keepScreenless(keeper: ReadAloudClosedReaderKeeper, handOverFrom: String? = null, playAt: String? = null): Job {
            closedReaderKeeping?.cancel()
            closedReader = keeper
            return keeper.start(keeperScope(), handOverFrom, playAt).also { closedReaderKeeping = it }
        }

        /** The service released its EPUB. A keeper from a subsequent phone/car start keeps its ownership. */
        internal fun releaseScreenless(job: Job) {
            if (closedReaderKeeping === job) {
                closedReaderKeeping = null
                closedReader = null
            }
            job.cancel()
        }

        /** Whether read aloud is reading on with no reader open (a keeper runs); for tests. */
        internal fun isKeepingAfterClose(): Boolean = closedReaderKeeping?.isActive == true

        /** The reading kept going after its reader closed; at most one, as the engine is one. */
        private var closedReaderKeeping: Job? = null

        /** The keeper [closedReaderKeeping] runs. */
        private var closedReader: ReadAloudClosedReaderKeeper? = null

        /** The reader opened last; null once it closed. */
        private var newestReader: Any? = null

        /** A keeper's failure is logged and ends it; it never reaches the app. */
        private fun keeperScope() = CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate +
                CoroutineExceptionHandler { _, error ->
                    runCatching { Logger.e(error, tag = TAG) { "Read aloud with the reader closed failed" } }
                },
        )

        // Covers synthesis/player startup after notification permission is resolved.
        private const val TTS_PLAYBACK_START_TIMEOUT_MS = 30_000L
        private const val PREVIEW_START_TIMEOUT_MS = 30_000L
        private const val PREVIEW_MAX_DURATION_MS = 60_000L
        private const val DEFAULT_BOOK_TITLE = "Reading Aloud"
        private const val TAG = "ReadAloudController"
        private const val MAX_WORD_RATE = 1f

        /** Longer than the reader's own repagination after a size change (300 ms on Android). */
        private const val LAYOUT_SETTLE_MS = 800L
        private const val MARKS_RETRY_MS = 500L
        /** How long after a touch on the page a page move still counts as the touch's (a swipe's turn, a link). */
        private const val PAGE_TOUCH_MOVE_WINDOW_MS = 1_500L

        /** How long Play waits for the page to be back at a jump's landing before it reads from the page as it is. */
        private const val PAUSED_JUMP_SETTLE_MS = 1_500L
    }
}
