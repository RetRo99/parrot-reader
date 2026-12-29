package com.retro99.reader.ui.reader

import co.touchlab.kermit.Logger
import com.retro99.reader.domain.model.isSameReadingPlaceAs
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.usecase.ObserveLinkedCopiesUseCase
import com.retro99.books.domain.model.ReaderCapabilities
import com.retro99.server.api.positionDeviceName

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getOrElse

import androidx.compose.ui.text.intl.Locale
import androidx.lifecycle.viewModelScope
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.epub.api.EpubFileChecker
import com.retro99.epub.api.EpubPageListReader
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.ReadaloudTimingReader
import com.retro99.reader.ui.model.ComicPosition
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.withResolvedChapter
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.getString
import resources.translations.reader_page_number
import com.retro99.reader.ui.previously.awaitPreviewEnd
import com.retro99.reader.ui.previously.buildPreviouslyCard
import com.retro99.reader.ui.previously.previouslyAiSummary
import com.retro99.reader.ui.previously.readBefore
import com.retro99.reader.ui.previously.sentencesBefore
import com.retro99.reader.ui.previously.daysAway
import com.retro99.reader.ui.previously.PreviouslyOffers
import com.retro99.reader.ui.previously.remainingWords
import com.retro99.reader.ui.previously.shouldOfferPreviously
import com.retro99.reader.ui.reader.comic.ComicAction
import com.retro99.reader.ui.reader.comic.ComicBookController
import com.retro99.reader.ui.reader.comic.ComicReaderPrefs
import com.retro99.reader.ui.reader.comic.ComicUiState
import com.retro99.preferences.implementation.usecase.GetUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.SaveUserPreferenceUseCase
import com.github.michaelbull.result.onFailure
import com.github.michaelbull.result.onSuccess
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.FeatureAction
import com.retro99.analytics.api.FeatureName
import com.retro99.analytics.api.FeatureUsed
import com.retro99.analytics.api.SettingChanged
import com.retro99.analytics.api.SettingScope
import com.retro99.analytics.api.FeatureUsageAnalyticsEvent
import com.retro99.analytics.api.ReaderNavigationMethod
import com.retro99.analytics.api.ReaderNavigationTracker
import com.retro99.analytics.api.UsageOperation
import com.retro99.analytics.api.UsageAction
import com.retro99.analytics.api.logFeatureUsage
import com.retro99.analytics.api.trackUsageOperation
import com.retro99.analytics.api.ProductAnalyticsEvent
import com.retro99.analytics.api.ProductOutcome
import com.retro99.analytics.api.ProductUsage
import com.retro99.analytics.api.ReaderOpenTracker
import com.retro99.analytics.api.SearchScope
import com.retro99.analytics.api.FeatureExposureTracker
import com.retro99.analytics.api.UsageFeature
import com.retro99.analytics.api.UsageMode
import com.retro99.analytics.api.UsageEndReason
import com.retro99.analytics.api.UsageSession
import com.retro99.analytics.api.ContinueReadingOpenOperation
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.NavigationAnalyticsEvent
import com.retro99.analytics.api.NavigationAnalyticsEvent.ContinueReadingOpenOutcome
import com.retro99.analytics.api.NavigationAnalyticsEvent.ContinueReadingOpenReasonCode
import com.retro99.analytics.api.ReaderAnalyticsEvent
import com.retro99.analytics.api.beginContinueReadingOpen
import com.retro99.analytics.api.completeContinueReadingOpen
import com.retro99.analytics.api.continueReadingOpenOperation as createContinueReadingOpenOperation
import com.retro99.analytics.api.diagnosticContext
import com.retro99.base.bookLanguageCode
import com.retro99.base.formatCurrentTime
import com.retro99.base.now
import com.retro99.base.progressPercentOf
import com.retro99.base.text.percentDecode
import com.retro99.base.nowMillis
import com.retro99.base.result.AppError
import com.retro99.base.result.log
import com.retro99.base.ui.BaseViewModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.components.ConflictSide
import com.retro99.books.ui.components.conflictSourceName
import com.retro99.reader.domain.linked.LinkedResumeOffer
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReaderInitializationData
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.recap.RecapChapter
import com.retro99.reader.domain.recap.RecapLanguages
import com.retro99.reader.domain.recap.RecapPosition
import com.retro99.reader.domain.recap.RecapSessionRecorder
import com.retro99.reader.domain.recap.RecapSettings
import com.retro99.reader.domain.usecase.GetCustomReaderFontsUseCase
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.FindLinkedResumeUseCase
import com.retro99.reader.domain.usecase.InitializeReaderUseCase
import com.retro99.reader.domain.usecase.ObserveAppliedPositionUseCase
import com.retro99.reader.domain.usecase.PropagateToLinkedCopiesUseCase
import com.retro99.reader.domain.usecase.ResolveLinkedResumeUseCase
import com.retro99.reader.domain.usecase.ResolveSavedBookUseCase
import com.retro99.reader.ui.reader.saved.ListeningSentence
import com.retro99.reader.ui.reader.saved.MarkMeasuring
import com.retro99.reader.ui.reader.saved.searchMeasuringCurrent
import com.retro99.reader.ui.reader.saved.MarkSelectors
import com.retro99.reader.ui.reader.saved.ReaderSavedContext
import com.retro99.reader.ui.reader.saved.ReaderSavedItems
import com.retro99.reader.ui.reader.saved.SavedAction
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.saved.domain.usecase.DeleteSavedItemUseCase
import com.retro99.saved.domain.usecase.ObserveBookSavedItemsUseCase
import com.retro99.saved.domain.usecase.ObserveSavedSyncStateUseCase
import com.retro99.saved.domain.usecase.RestoreSavedItemUseCase
import com.retro99.saved.domain.usecase.SaveSavedItemsUseCase
import com.retro99.reader.domain.usecase.SaveReaderSettingsUseCase
import com.retro99.reader.domain.usecase.SaveReadingProgressUseCase
import com.retro99.reader.domain.usecase.SetCurrentlyReadingUseCase
import com.retro99.reader.ui.di.InitialAudioPosition
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.di.ReaderScopeLease
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.reader.ui.model.PositionConflictUiModel
import com.retro99.reader.ui.model.PositionSettleUi
import com.retro99.reader.ui.model.afterFailedChoice
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.toDomainModelKeeping
import com.retro99.reader.ui.model.toPositionUiModel
import com.retro99.reader.ui.model.toUiData
import com.retro99.reader.ui.model.toUiModel
import com.retro99.reader.ui.navigator.AudioController
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.VisibleSentenceDetector
import com.retro99.reader.ui.navigator.SavedPageScript
import com.retro99.reader.ui.navigator.PAGE_EDGE_SCRIPT
import com.retro99.reader.ui.navigator.nudgeToPlace
import com.retro99.reader.ui.navigator.KeptSleepTimer
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.playback.SleepTimer
import com.retro99.reader.ui.navigator.READ_ALOUD_CHAPTER_READY_TIMEOUT_MS
import com.retro99.reader.ui.navigator.NarrationController
import com.retro99.reader.ui.navigator.reflowsFrom
import com.retro99.reader.ui.navigator.TTS_SYSTEM_VOICE_KEY
import com.retro99.reader.ui.navigator.TtsController
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import com.retro99.reader.ui.navigator.forVoice
import com.retro99.reader.ui.navigator.isSpeechServerFailure
import com.retro99.reader.ui.navigator.TtsPlaybackOperation
import com.retro99.reader.ui.navigator.TtsPreviewState
import com.retro99.reader.ui.navigator.anchorPageStarts
import com.retro99.reader.ui.navigator.firstSentenceFromAnchor
import com.retro99.reader.ui.navigator.narrationChapterStartFragment
import com.retro99.reader.ui.publication.goToTocEntry
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.service.EpubPublicationService
import com.retro99.reader.ui.navigator.ChapterPreparationOffer
import com.retro99.reader.ui.tts.TtsChapterPreparationRequest
import com.retro99.reader.ui.tts.CastController
import com.retro99.reader.ui.tts.TtsAudioGenerator
import com.retro99.reader.ui.tts.TtsCacheDirectory
import com.retro99.reader.ui.tts.TtsPreparedAudioEncoder
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.isChapterExportVoice
import com.retro99.reader.ui.tts.ChapterAudioExportJobs
import com.retro99.reader.ui.tts.ChapterExportKeepAlive
import com.retro99.reader.ui.tts.ChapterExportSaveGuard
import com.retro99.reader.ui.tts.canExportChapterAudio
import com.retro99.reader.ui.tts.discardChapterAudioExport
import com.retro99.reader.ui.tts.renderChapterAudioExport
import com.retro99.reader.ui.tts.ArturOfferAnswer
import com.retro99.reader.ui.tts.arturToOffer
import com.retro99.reader.ui.tts.endsOffer
import com.retro99.reader.ui.tts.CastStatus
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.sameBook
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.isOwnVoice
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsVoicePreparationState
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.neuralVoicePackage
import com.retro99.statistics.domain.ActiveSessionTimer
import com.retro99.statistics.domain.OpenReadingSession
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.sync.domain.RoutineSyncScheduler
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Path
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import org.koin.core.scope.Scope
import org.koin.mp.KoinPlatform.getKoin
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@KoinViewModel
class ReaderViewModel(
    @InjectedParam private val serverId: String,
    @InjectedParam private val bookUuid: String,
    @InjectedParam private val bookType: BookType,
    @InjectedParam private val isLastBookOnLaunch: Boolean,
    @InjectedParam private val onClose: (ReaderCloseSource) -> Unit,
    @InjectedParam private val onSettingsClick: () -> Unit,
    @InjectedParam private val onManageCloudStorage: () -> Unit,
    @InjectedParam private val readerOpenTrace: ReaderOpenTrace,
    @InjectedParam private val linkedResumeResolved: Boolean,
    @InjectedParam private val onComparePositions: () -> Unit,
    /** "Turn on" on a prepared chapter's backup line: the Parrot Cloud upload consent. */
    @InjectedParam private val onOpenCloudUploadConsent: () -> Unit,
    /** Dropbox needs the user: sign in (null) or allow saving again (the server to sign in for). */
    @InjectedParam private val onOpenDropbox: (reconnectServerId: String?) -> Unit,
    @Provided private val initializeReaderUseCase: InitializeReaderUseCase,
    @Provided private val serverRegistry: com.retro99.server.api.ServerRegistry,
    @Provided private val saveReadingProgressUseCase: SaveReadingProgressUseCase,
    @Provided private val resolvePositionConflictUseCase: com.retro99.reader.domain.usecase.ResolvePositionConflictUseCase,
    @Provided private val getReadingProgressWithConflictUseCase: com.retro99.reader.domain.usecase.GetReadingProgressWithConflictUseCase,
    @Provided private val findLinkedResumeUseCase: FindLinkedResumeUseCase,
    @Provided private val resolveLinkedResumeUseCase: ResolveLinkedResumeUseCase,
    @Provided private val observeAppliedPositionUseCase: ObserveAppliedPositionUseCase,
    @Provided private val observeArrivedPositionUseCase: com.retro99.reader.domain.usecase.ObserveArrivedPositionUseCase,
    @Provided private val propagateToLinkedCopiesUseCase: PropagateToLinkedCopiesUseCase,
    @Provided private val getReaderSettingsUseCase: GetReaderSettingsUseCase,
    @Provided private val getCustomReaderFontsUseCase: GetCustomReaderFontsUseCase,
    @Provided private val saveReaderSettingsUseCase: SaveReaderSettingsUseCase,
    @Provided private val openReadingSession: OpenReadingSession,
    @Provided private val syncNowUseCase: SyncNowUseCase,
    @Provided private val setCurrentlyReadingUseCase: SetCurrentlyReadingUseCase,
    @Provided private val observeBookSavedItemsUseCase: ObserveBookSavedItemsUseCase,
    @Provided private val saveSavedItemsUseCase: SaveSavedItemsUseCase,
    @Provided private val deleteSavedItemUseCase: DeleteSavedItemUseCase,
    @Provided private val restoreSavedItemUseCase: RestoreSavedItemUseCase,
    @Provided private val observeSavedSyncStateUseCase: ObserveSavedSyncStateUseCase,
    @Provided private val resolveSavedBookUseCase: ResolveSavedBookUseCase,
    @Provided private val observeLinkedCopiesUseCase: ObserveLinkedCopiesUseCase,
    @Provided private val fileSharer: FileSharer,
    private val chapterAudioEncoder: TtsPreparedAudioEncoder?,
    @Provided private val dictionaryService: com.retro99.dictionary.DictionaryService,
    @Provided private val textHandoff: com.retro99.base.ui.lookup.TextHandoff,
    @Provided private val lookupSettings: com.retro99.saved.ui.dictionary.LookupSettings,
    @Provided private val sentenceTranslator: com.retro99.base.ui.translate.SentenceTranslator,
    @Provided private val languageModeSettings: com.retro99.saved.ui.dictionary.LanguageModeSettings,
    @Provided private val pendingSavedJump: com.retro99.saved.domain.PendingSavedJump,
    @Provided private val publicationService: EpubPublicationService,
    @Provided private val analytics: Analytics,
    @Provided private val sleepTimer: SleepTimer,
    @Provided private val productUsage: ProductUsage,
    @Provided private val supertonicTermsStore: SupertonicTermsStore,
    @Provided private val getUserPreferenceUseCase: GetUserPreferenceUseCase,
    @Provided private val saveUserPreferenceUseCase: SaveUserPreferenceUseCase,
    @Provided private val preferences: Preferences,
    @Provided private val userRegistry: com.retro99.user.api.UserRegistry,
    @Provided private val recapSessionRecorder: RecapSessionRecorder,
    @Provided private val recapSettings: RecapSettings,
    @Provided private val recapRepository: com.retro99.reader.domain.recap.RecapRepository,
    @Provided private val installationDeviceIdentity: com.retro99.server.api.InstallationDeviceIdentity,
    @Provided private val epubPageListReader: EpubPageListReader,
    @Provided private val epubTextReader: EpubTextReader,
    @Provided private val bookXRay: com.retro99.reader.domain.xray.BookXRay,
    @Provided private val askSettings: com.retro99.reader.domain.ask.AskSettings,
    @Provided private val askEngine: com.retro99.reader.domain.ask.AskEngine,
    @Provided private val bookLengths: com.retro99.books.domain.BookLengthsRepository,
) : BaseViewModel<ReaderViewState, ReaderIntent>(
    ReaderViewState(
        bookUuid = bookUuid,
        bookType = bookType,
        canExportChapterAudio = chapterAudioEncoder != null,
        hasAcceptedSupertonicTerms = supertonicTermsStore.hasAcceptedCurrentTerms(),
        panelPinned = getUserPreferenceUseCase<Boolean>(PreferencesKey.ReaderPanelPinned) == true,
    )
) {

    private val openTracker = ReaderOpenTracker(analytics, bookType.value,
        readerOpenTrace.entryPoint ?: if (isLastBookOnLaunch) "app_launch" else "book_detail")
    private val usageSession = UsageSession(analytics, productUsage::meaningfulSession)
    private val featureExposure = FeatureExposureTracker(analytics, "reader")
    private var navigationTarget: ((PositionUiModel) -> Boolean)? = null
    private var navigationTimeout: kotlinx.coroutines.Job? = null
    private val navigationTracker = ReaderNavigationTracker(analytics)
    private val pausedChapterJump = PausedChapterJump()
    private data class SearchReturn(
        val origin: PositionUiModel,
        val originPage: Int?,
        val target: String,
        val startedAt: kotlin.time.TimeMark,
    )

    private var pendingSearchReturn: SearchReturn? = null

    /** Every jump's way back and forward (R3), and the one place a jump tells read aloud it is deliberate (QA-BUG-0724). */
    private val returns = ReturnTracker(::reportDeliberateListeningJump)

    private var pendingLinkReadingPlace: Pair<ReaderReturnPlace, Long>? = null

    /** The reader leaves [from] by a [kind] jump: read aloud moves its start, and the return dot has a place to go back to. */
    private fun leaveReturnPoint(from: PositionUiModel?, kind: JumpKind) {
        returningReadingPlace = null
        pendingLinkReadingPlace = null
        pendingSearchReturn = null
        if (kind != JumpKind.SCRUB) lastScrubAtMs = Long.MIN_VALUE // another kind of jump ends a scrub run
        returns.jumped(from, kind)
        updateState { state ->
            state.copy(
                returnHistory = returns.history,
                // A link event conveys the origin only. Wait for an actual page move to commit it.
                journeyReturn = if (kind == JumpKind.LINK) state.journeyReturn else state.rememberReadingPlace(from, kind),
                returnedReadingPlace = null,
            )
        }
    }

    /** The reader chose another place to be at (a conflict side, the Positions panel, a resume offer): its way back, unless it stays put. */
    private fun leaveForChosenPlace(to: PositionUiModel, recordReturn: Boolean = true) {
        cancelPlaybackRestart()
        val here = viewState.value.currentPosition
        if (here?.sameReturnLocation(to) == true) return
        leaveReturnPoint(here.takeIf { recordReturn }, JumpKind.POSITION)
    }

    /** A "Back to where I was" pill took the reader to [origin]: the history agrees it was left. */
    private fun pillReturned(origin: PositionUiModel) {
        val history = returns.returnedTo(origin, viewState.value.currentPosition)
        updateState { it.copy(returnHistory = history) }
    }

    /** Back (or forward) to the place the return history names; nothing happens when there is none. */
    private fun returnStep(forward: Boolean) {
        val here = viewState.value.currentPosition
        val to = (if (forward) returns.forward(here) else returns.back(here)) ?: return
        // Either way the "Back to where I was" pill is done: the history owns the way back.
        updateState { it.copy(returnHistory = returns.history, jumpOrigin = null) }
        navigateKeepingAudio { bookController.goToPosition(to.place) }
    }

    private fun reportDeliberateListeningJump() {
        if (!preservesListeningPlace()) {
            if (isTtsControllerCreated) ttsController.onDeliberateJump()
            return
        }
        cancelListeningStart()
        val state = viewState.value
        when (state.listenSource) {
            ListenSource.DEVICE_VOICE -> if (isTtsControllerCreated) ttsController.onUserNavigation()
            ListenSource.NARRATION -> if (state.isPlaying) syncCoordinator.noteRecordedPageTurn()
        }
    }

    private fun preservesListeningPlace(): Boolean = !hiddenListen && viewState.value.hasTextLayer

    private fun beginNavigation(method: ReaderNavigationMethod, target: (PositionUiModel) -> Boolean) {
        if (isWebPlatform()) dismissPositionNotice()
        cancelPlaybackRestart()
        readFromJob?.cancel() // a go-to by the reader ends the notice's pending "read from where you were"
        if (isTtsControllerCreated) ttsController.onUserNavigation() // ends a reopen landing (round 4, finding 1)
        reportDeliberateListeningJump()
        contentsPick.userNavigated()
        pausedChapterJump.forget()
        finishNavigation(ProductOutcome.Cancelled)
        navigationTracker.begin(method, currentUsageMode())
        navigationTarget = target
        navigationTimeout = viewModelScope.launch {
            delay(READER_NAVIGATION_TIMEOUT_MS)
            finishNavigation(ProductOutcome.Failed)
        }
    }

    private fun finishNavigation(outcome: ProductOutcome) {
        navigationTracker.complete(outcome)
        navigationTarget = null
        navigationTimeout?.cancel()
        navigationTimeout = null
    }
    private var contentReady = false
    private var completionInitialized = false
    private var searchStartedAt = TimeSource.Monotonic.markNow()
    private var searchReportedGeneration: Long? = null

    private var continueReadingOpenOperation = createContinueReadingOpenOperation(
        entryPoint = readerOpenTrace.entryPoint,
        mediaType = bookType.value,
        correlationId = readerOpenTrace.correlationId,
    )
    private var continueReadingOpenResolved = false

    /**
     * Two reader screens for one book share this scope, so neither may close it or the
     * controllers in it while the other is alive (TTS-F10). The lease counts the holders;
     * the hold is given back in [onCleared].
     */
    private val readerScopeLease: ReaderScopeLease by lazy { getKoin().get() }

    /** True once this reader has a hold to give back; a reader that never opened the scope
     * must not decrement another one's. */
    private var hasReaderScopeHold = false

    /** The chapter [ReaderViewState.currentAudioPositionMs] belongs to: narration's, or the restored position's. */
    private var audioTimeHref: String? = null

    private val narrationFileKey = NarrationFilePlace.key(userRegistry.getActiveProfileIdOrDefault(), serverId, bookUuid)

    private fun savedNarrationFile(href: String?, audioMs: Long?): String? {
        val saved = openedPlace ?: return null
        if (saved.observedAt == null || saved.audioTimestampMs != audioMs) return null
        val stored = preferences.getStringOrNull(narrationFileKey) ?: return null
        return NarrationFilePlace.fileForLocalSave(
            stored, href, audioMs, saved.observedAt, saved.sourceDeviceId, installationDeviceIdentity.getOrCreate().id,
        )
    }

    private val readerScope: Scope by lazy {
        hasReaderScopeHold = true
        readerScopeLease.acquire(bookUuid) {
            getKoin().getOrCreateScope<ReaderScope>(bookUuid)
        }.apply {
            viewState.value.publicationState?.let { pubState ->
                val initialPositionMs = pubState.position?.audioTimestampMs
                val initialHref = pubState.position?.href
                pubState.publication?.let { publication -> declare(publication) }
                declare(
                    InitialAudioPosition(
                        positionMs = initialPositionMs,
                        href = initialHref,
                        audioFile = savedNarrationFile(initialHref, initialPositionMs),
                    )
                )
            }
        }
    }

    // These three are reader-scoped and therefore shared with any other screen open on the
    // same book, so the lease closes them when the last screen lets go — not this
    // ViewModel's addCloseable, which closed them under the survivor (TTS-F10).
    /** The open comic's navigator; set before anything asks for [bookController]. */
    private var comicController: ComicBookController? = null
    private var comicPagesRead = 0
    /** "Page N" for each comic page: a comic has no chapters, so saved items name the page. */
    private var comicPageTitles: List<String> = emptyList()

    private val bookController: BookController by lazy {
        comicController ?: readerScope.get<BookController>().also {
            readerScopeLease.addCloseable(bookUuid, it)
        }
    }

    private val audioController: AudioController by lazy {
        readerScope.get<AudioController>().also {
            readerScopeLease.addCloseable(bookUuid, it)
        }
    }

    private val ttsController: TtsController by lazy {
        readerScope.get<TtsController>().also { controller ->
            readerScopeLease.addCloseable(bookUuid, controller)
            isTtsControllerCreated = true
            if (listeningEndsWithReader) {
                val state = viewState.value
                controller.readerOpened(NowPlayingInfo(serverId, bookUuid, bookType, state.bookTitle, state.bookCoverUrl))
            }
        }
    }
    private var isTtsControllerCreated = false

    private var activeNarrationController: NarrationController? = null

    /** Element id of the sentence the device voice last read; used to hand over to narration. */
    private var ttsCurrentSentence: com.retro99.reader.ui.tts.TtsSentence? = null
    /** Latest preview request, used to restore its row if stopping the previous preview emits IDLE. */
    private var latestTtsPreviewKey: String? = null

    private val syncCoordinator: ReaderSyncCoordinator by lazy {
        readerScope.get<ReaderSyncCoordinator>().also {
            readerScopeLease.addCloseable(bookUuid, it)
            it.pauseAtChapterEnd = ::takeSleepAtChapterEnd
            it.narrationSentence = ::narrationSentenceFor
            it.onNarrationDoubleTap = ::enterListening
        }
    }

    /** The overlay sentence recorded narration starts at for [fragmentId] of the page shown ([NarrationSentence]). */
    private suspend fun narrationSentenceFor(fragmentId: String, chapterHref: String?): String {
        val href = chapterHref ?: viewState.value.currentPosition?.href ?: return fragmentId
        val clipIds = readingNarrationTiming()?.resource(href)?.clips?.mapNotNull { it.fragmentId }?.toSet()
            ?: return fragmentId
        if (fragmentId in clipIds) return fragmentId
        val enclosing = NarrationSentence.parseIds(bookController.runPageScript(NarrationSentence.enclosingIdsScript(fragmentId)))
        return NarrationSentence.pick(fragmentId, enclosing, clipIds).also { picked ->
            Logger.d(tag = "NarrationSentence") { "requested=$fragmentId picked=$picked href=$href enclosing=${enclosing.take(3)}" }
        }
    }

    private val ttsOperationReporter: ReaderTtsOperationReporter by lazy {
        ReaderTtsOperationReporter(
            reports = readerScope.get<TtsPlaybackOperationReports>(),
            analytics = analytics,
        )
    }

    private val playbackReporter: ReaderPlaybackReporter by lazy {
        ReaderPlaybackReporter(
            reports = readerScope.get<NarrationPlaybackReports>(),
            analytics = analytics,
            bookUuid = bookUuid,
        )
    }

    private val readingSpeedTracker: ReadingSpeedTracker by lazy {
        readerScope.get<ReadingSpeedTracker>()
    }

    /** Job for the time update coroutine, cancelled when showCurrentTime is disabled */
    private var timeUpdateJob: Job? = null


    /** Job counting the open book's words for its time left; cancelled when another book opens or the reader closes. */
    private var bookWordsJob: Job? = null

    /** Job for the current EPUB text search. */
    private var bookSearchJob: Job? = null
    private var bookSearchGeneration = 0L
    private var searchAccent = 0
    private var searchSoft = 0
    private var searchOnAccent = 0
    private var searchEink = false
    private var searchBoundaries: List<SearchChapterBoundary>? = null
    private var contentsGroupsInitialized = false

    /** Job for the second scan that reveals matches past the spoiler boundary. */
    private var bookSearchAheadJob: Job? = null

    /** Furthest point reached in this book: the search spoiler boundary. */
    private var furthestReadMark: SearchBoundaryMark? = null

    /** True when the reveal was asked for while the first scan is still running. */
    private var revealAfterScan = false

    /** Steps to the first revealed match once the rest of the book has been scanned. */
    private var stepAfterReveal = false

    /** Job for downloading and loading the selected neural voice model. */
    private val ttsPreparationSlot = TtsPreparationJobSlot()
    private var ttsPreparationJob: Job? by ttsPreparationSlot::job

    /** Job for preparing sentence elements and enabling double-tap TTS playback. */
    private var ttsSentencePlaybackJob: Job? = null
    private var offeredChapterPreparationJob: Job? = null
    // Lazy: the global Koin is not there when a reader is built outside the app (wiring tests); nothing runs before the first export.
    private val chapterAudioExportJobs by lazy {
        ChapterAudioExportJobs(viewModelScope, getKoin().getOrNull<ChapterExportKeepAlive>(), onCancelRequested = ::closeChapterAudioExport)
    }
    private val chapterExportSaveGuard = ChapterExportSaveGuard()
    private var isObservingTtsPlaybackOperations = false

    /** Serializes full reader-settings updates so concurrent controls cannot lose changes. */
    private val readerSettingsSaveMutex = Mutex()

    /** Wall-clock start for the saved session; active duration uses a monotonic timer. */
    private var bookOpenedTimestamp: Long = 0L
    private val statisticsTimer = ActiveSessionTimer()

    /** What a checkpoint keeps: the session as close() would save it now. */
    private val statisticsSessionSoFar = { statisticsSession(statisticsTimer.elapsedMs(), nowMillis(), recapSessionId) }

    /** This reader's entry in OpenReadingSession, from the book's opening until its session is saved. */
    private var statisticsSessionId: String? = null

    /** Recap session id, minted when the book opens; null until then. */
    private var recapSessionId: String? = null

    /** Feeds read text to the recap; null unless cloud recaps are on. */
    private var recapCapture: ReaderRecapCapture? = null

    /** False while the app is in the background (reader stopped). */
    private var isReaderVisible = true

    /**
     * Home's Listen loads this reader out of sight (round 4): it is no reading session, so it records no statistics, recap or
     * "book closed", and its close saves a place only when read aloud moved on. See [closeWrites].
     */
    private var hiddenListen = false

    /** Read aloud of this reader reached playback (reported a sentence or a time): the voice of a Listen really played. */
    private var voicePlayed = false

    /**
     * Read aloud reported progress. The place saved by a hidden reader is the one it was at now, nothing later that read aloud did
     * not report (round 6, item 2); and the voice has played (item 3).
     */
    internal fun noteReadAloudProgress() {
        voicePlayed = true
        restoredPositionSaveGuard.readAloudReported(
            viewState.value.currentPosition,
            chapterHref = if (isTtsControllerCreated) ttsController.readAloudChapterHref else null,
            nearChapterStart = ttsCurrentSentence?.let { isNearChapterStart(it.index, viewState.value.ttsSentenceCount) } ?: false,
        )
    }

    /** The Home Listen request this hidden reader belongs to: the owner of the voice it asks the engine for (round 7). */
    private var hiddenListenOwner: Long? = null

    /** Set by the hidden host while it composes, before the book opens; [owner] is the Listen request's id. */
    fun markHiddenListen(owner: Long? = null) {
        hiddenListenOwner = owner
        hiddenListen = true
        isReaderVisible = false
    }

    /** Checkpoints the auto-open target before process death can bypass the Reader close action. */
    private var currentBookTargetCheckpoint: CurrentBookTargetCheckpoint? = null

    private val currentBookTargetSaveState = CurrentBookTargetSaveState()

    /** Guards against Close and back both navigating away from the reader. */
    private var hasRequestedClose: Boolean = false

    /** Prevents success, failure and close callbacks from reporting multiple launch outcomes. */
    private val lastBookLaunchOutcomeGate = LastBookLaunchOutcomeGate()

    /** Attribution follows the active last-book launch attempt, including an explicit Reader retry. */
    private var lastBookLaunchSourceScreen: String = "home"
    private var lastBookLaunchEntryPoint: String = "app_launch"


    private val routineSyncScheduler = RoutineSyncScheduler(
        scope = viewModelScope,
        nowMillis = ::nowMillis,
        requestSync = { routineSchedule ->
            syncNowUseCase(
                SyncRequest(
                    reason = SyncTriggerReason.ROUTINE_PROGRESS,
                    scope = SyncScope.Books(setOf(bookUuid)),
                    urgency = SyncUrgency.ROUTINE,
                    routineSchedule = routineSchedule,
                ),
            )
        },
    )

    private var positionSaveFailureCorrelationId: String? = null
    private var positionSaveFailureReported = false
    private var positionSaveAttemptReported = false
    private var positionSaveSuccessReported = false

    private data class PositionWrite(val position: PositionDomainModel, val narrationFile: String? = null)

    private fun positionWrite(position: PositionDomainModel): PositionWrite {
        if (viewState.value.listenSource != ListenSource.NARRATION) return PositionWrite(position)
        val href = position.locatorHref ?: return PositionWrite(position)
        val audioMs = position.audioTimestampMs ?: return PositionWrite(position)
        val file = (activeNarrationController as? AudioController)?.narrationFileAt(href, audioMs) ?: return PositionWrite(position)
        val observedAt = position.observedAt ?: Clock.System.now().toString()
        return PositionWrite(position.copy(observedAt = observedAt), NarrationFilePlace.encode(href, audioMs, file, observedAt))
    }

    private val positionSaveCoordinator: ReaderPositionSaveCoordinator<PositionWrite> by lazy {
        ReaderPositionSaveCoordinator(
            scope = viewModelScope,
            save = { write ->
                val position = write.position
                com.retro99.reader.ui.tts.TtsTrace.log(
                    "place.reading", "ch" to position.locatorHref, "prog" to position.progression,
                    "total" to position.totalProgression, "css" to position.cssSelector, "audioMs" to position.audioTimestampMs,
                )
                saveReadingProgressUseCase(position).onSuccess {
                    write.narrationFile?.let { file ->
                        runCatching { preferences.putString(narrationFileKey, file) }
                            .onFailure { analytics.logException(it, DiagnosticContext(screen = "reader", operation = "save_narration_audio_file", outcome = "failed")) }
                    }
                }
            },
            onAttempted = ::reportPositionSaveAttempt,
            onSucceeded = ::onPositionSaveSucceeded,
            onFailed = ::onPositionSaveFailed,
            onCancelled = ::onPositionSaveCancelled,
        )
    }

    init {
        observeSleepTimer()
        initializeReader()
        observeProductUsage()
        bookLengths.observeAll().map { lengths -> lengths[bookUuid] }.distinctUntilChanged()
            .onEach { length -> updateState { it.copy(bookLength = length) } }
            .launchIn(viewModelScope)
        observeShowCurrentTimeSetting()
        viewState.map { state -> state.bookLanguage to state.ttsVoices }.distinctUntilChanged()
            .onEach { offerArturIfDue() }
            .launchIn(viewModelScope)
        furthestReadMark = getUserPreferenceUseCase<SearchBoundaryMark>(
            PreferencesKey.FurthestReadPosition(serverId, bookUuid),
        )
        updateState { state ->
            state.copy(lastSupertonicVoiceId = getUserPreferenceUseCase<String>(PreferencesKey.LastSupertonicVoice))
        }
    }

    /**
     * Observes the showCurrentTime setting and starts/stops time updates accordingly.
     * When enabled, updates the current time immediately and then every minute.
     * When disabled, cancels the time update coroutine and clears the current time.
     */
    private fun observeShowCurrentTimeSetting() {
        getReaderSettingsUseCase()
            .map { it.showCurrentTime }
            .distinctUntilChanged()
            .onEach { showCurrentTime ->
                if (showCurrentTime) {
                    startTimeUpdates()
                } else {
                    stopTimeUpdates()
                }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Starts periodic updates of the current time.
     * Updates immediately and then every minute.
     */
    private fun startTimeUpdates() {
        // Cancel any existing job before starting a new one
        timeUpdateJob?.cancel()
        timeUpdateJob = viewModelScope.launch {
            while (true) {
                updateState { it.copy(currentTime = formatCurrentTime()) }
                delay(TIME_UPDATE_INTERVAL_MS)
            }
        }
    }

    /**
     * Stops the periodic time updates and clears the current time display.
     */
    private fun stopTimeUpdates() {
        timeUpdateJob?.cancel()
        timeUpdateJob = null
        updateState { it.copy(currentTime = "") }
    }

    override fun onIntent(intent: ReaderIntent) {
        when (intent) {
            is ReaderIntent.PromptVisible -> analytics.logFeatureUsage(FeatureUsageAnalyticsEvent.Operation(
                intent.operation, UsageAction.Shown, "reader", ProductOutcome.Succeeded,
            ))
            is ReaderIntent.FeatureVisible -> {
                if (isReaderVisible) featureExposure.expose(intent.feature, intent.available)
            }
            ReaderIntent.ToggleBookSearch -> toggleBookSearch()
            is ReaderIntent.SearchBook -> searchBook(intent.query, intent.submitOnly)
            is ReaderIntent.ReaderVisibilityChanged -> setReaderVisible(intent.visible)
            ReaderIntent.SubmitBookSearch -> searchBook(viewState.value.bookSearchQuery, submitted = true)
            ReaderIntent.ClearBookSearchRecents -> {
                saveUserPreferenceUseCase(PreferencesKey.RecentBookSearches(serverId, bookUuid), emptyList<RecentBookSearch>())
                updateState { it.copy(bookSearchRecents = emptyList()) }
            }
            ReaderIntent.CloseBookSearch -> closeBookSearch()
            ReaderIntent.PreviousSearchResult -> stepSearchResult(-1)
            ReaderIntent.NextSearchResult -> stepSearchResult(1)
            ReaderIntent.ReturnToSearchOrigin -> viewState.value.searchOrigin?.let { origin ->
                // The pill's own place, and the history agrees it was left.
                pillReturned(origin)
                navigateKeepingAudio { bookController.goToPosition(origin); closeBookSearch() }
            }
            ReaderIntent.ReturnBack -> returnStep(forward = false)
            ReaderIntent.ReturnToReadingPlace -> returnToReadingPlace()
            ReaderIntent.StayAtReadingPlace -> clearReadingReturn()
            ReaderIntent.ReadingControlsLearned -> readingControlsLearned()
            is ReaderIntent.SeekToBookProgress -> seekToBookProgress(intent.progression)
            ReaderIntent.ReturnForward -> returnStep(forward = true)
            is ReaderIntent.SelectBookTab -> selectBookTab(intent.tab)
            ReaderIntent.ToggleFindBar -> updateState { it.copy(isFindBarVisible = !it.isFindBarVisible) }
            is ReaderIntent.RevealSearchAhead -> revealSearchAhead(intent.stepNext)
            ReaderIntent.DismissSearchContinuePrompt -> updateState { it.copy(showSearchContinuePrompt = false) }
            is ReaderIntent.UpdateSearchDecorations -> {
                searchAccent = intent.accent; searchSoft = intent.soft; searchOnAccent = intent.onAccent; searchEink = intent.eink
                refreshSearchDecorations()
            }
            is ReaderIntent.GoToSearchResult -> navigateKeepingAudio(searchResult = intent.result) { goToSearchResult(intent.result) }
            is ReaderIntent.SeekToChapterProgress -> seekToChapterProgress(intent.progression)
            is ReaderIntent.SeekInNarrationChapter -> seekInNarrationChapter(intent.chapterMs)
            is ReaderIntent.DismissOrigin -> updateState { it.withoutOrigin(intent.search) }
            ReaderIntent.ReturnToJumpOrigin -> viewState.value.jumpOrigin?.let { origin ->
                pillReturned(origin)
                navigateKeepingAudio {
                    bookController.goToPosition(origin)
                    updateState { it.copy(jumpOrigin = null) }
                }
            }
            is ReaderIntent.StartListening -> startListening(intent.source, intent.autoPlay)
            is ReaderIntent.SwitchListenSource -> switchListenSource(intent.source)
            ReaderIntent.ToggleListenSheet -> toggleListenSheet()
            is ReaderIntent.PreviewListeningStart -> updateState { it.copy(listeningStartPoint = intent.point) }
            is ReaderIntent.PlayListeningFrom -> playListeningFrom(intent.point)
            is ReaderIntent.ChooseListeningVoice -> selectTtsVoice(intent.voiceId, fromListening = true)
            ReaderIntent.ToggleChapterAudioQueue -> updateState { state ->
                state.copy(isChapterAudioQueueVisible = !state.isChapterAudioQueueVisible)
            }
            is ReaderIntent.RemoveFromChapterAudioQueue -> viewModelScope.launch {
                ttsController.removeChapterFromQueue(intent.jobId)
            }
            is ReaderIntent.StopInChapterAudioQueue -> viewModelScope.launch {
                ttsController.stopChapterInQueue(intent.jobId)
            }
            ReaderIntent.ClearChapterAudioQueue -> viewModelScope.launch {
                ttsController.clearChapterAudioQueue()
            }
            ReaderIntent.StopListening -> stopListening()
            ReaderIntent.BackToVoice -> goBackToListeningVoice()
            ReaderIntent.ViewportResized -> if (isTtsControllerCreated) ttsController.onViewportResized()
            ReaderIntent.SavedPageViewportChanged -> if (!hasRequestedClose) {
                com.retro99.saved.ui.savedPagePercentages.viewportChanged()
                savedItems.onLayoutChanged()
            }
            is ReaderIntent.UpdateSettings -> updateSettings(intent.settings)
            ReaderIntent.ToggleSettings -> toggleSettings()
            ReaderIntent.Close -> close()
            ReaderIntent.CloseToLibrary -> close(ReaderCloseSource.MissingCopyLibrary)
            ReaderIntent.OnSettingsClicked -> onSettingsClick()
            ReaderIntent.UseLocalPosition -> resolveConflict(useLocal = true)
            ReaderIntent.UseRemotePosition -> resolveConflict(useLocal = false)
            is ReaderIntent.ChooseSettlePosition -> resolveConflict(intent.shown.movedToOther, intent.shown)
            is ReaderIntent.DismissSettleBar -> updateState {
                if (it.isResolvingConflict || it.positionSettleBar != intent.shown) it else it.copy(positionSettleBar = null)
            }
            ReaderIntent.ContinueLinkedResume -> continueLinkedResume()
            ReaderIntent.StayLinkedResume -> stayLinkedResume()
            ReaderIntent.CompareLinkedPositions -> {
                if (viewState.value.isResolvingConflict) return
                // Comparing isn't an answer: nothing is recorded.
                updateState { state -> state.copy(linkedResumeOffer = null) }
                onComparePositions()
            }
            ReaderIntent.GoToNextPage -> goToNextPage()
            ReaderIntent.GoToPreviousPage -> goToPreviousPage()
            ReaderIntent.TogglePlayback -> togglePlayback()
            ReaderIntent.ReadFromWhereYouWere -> readFromWhereYouWere()
            ReaderIntent.DismissPlayBackNotice -> updateState { it.copy(playBackNotice = null) }
            ReaderIntent.DismissPlayBackFailed -> updateState { it.copy(showPlayBackFailed = false) }
            is ReaderIntent.SelectTtsVoice -> {
                pendingListeningVoiceId = null
                selectTtsVoice(intent.voiceId)
            }
            is ReaderIntent.DownloadNeuralVoicePackage -> {
                downloadNeuralVoicePackage(intent.voicePackage)
            }

            is ReaderIntent.UpdateNeuralVoicePackage -> {
                updateNeuralVoicePackage(intent.voicePackage)
            }

            is ReaderIntent.DeleteNeuralVoicePackage -> {
                deleteNeuralVoicePackage(intent.voicePackage)
            }

            is ReaderIntent.RetryTtsVoicePreparation -> {
                retryTtsVoicePreparation(intent.voicePackage)
            }

            ReaderIntent.AcceptSupertonicTermsAndDownload -> {
                acceptSupertonicTermsAndDownload()
            }

            is ReaderIntent.PreviewTtsVoice -> previewTtsVoice(intent.voiceId, intent.text)
            ReaderIntent.StopTtsPreview -> stopTtsPreview()
            ReaderIntent.OpenVoiceSettings -> openVoiceSettings()
            ReaderIntent.RefreshTtsVoices -> viewModelScope.launch {
                val refreshedVoices = ttsController.availableVoices()
                updateState { state -> state.copy(ttsVoices = refreshedVoices) }
            }
            is ReaderIntent.AnswerChapterPreparationOffer -> answerChapterPreparationOffer(intent)
            is ReaderIntent.RetryOfferedChapterPreparation -> retryOfferedChapterPreparation(intent.offer)
            ReaderIntent.CancelTtsVoicePreparation -> cancelTtsVoicePreparation()
            ReaderIntent.ConfirmMobileDataDownload -> confirmMobileDataDownload()
            ReaderIntent.DeclineMobileDataDownload -> declineMobileDataDownload()
            is ReaderIntent.AnswerArturOffer -> answerArturOffer(intent.answer)
            ReaderIntent.PrepareChapter -> prepareChapter()
            ReaderIntent.ContinueChapterPreparation -> continueChapterPreparation()
            ReaderIntent.ReadPreparedChapterLive -> setPreparedChapterReadLive(true)
            ReaderIntent.UsePreparedChapterAudio -> setPreparedChapterReadLive(false)
            ReaderIntent.PrepareRestWithSavedVoice -> prepareRestWithSavedVoice()
            ReaderIntent.PrepareInChosenVoice -> prepareInChosenVoice()
            is ReaderIntent.PrepareNextChapters -> prepareNextChapters(intent.hrefs)
            is ReaderIntent.ExportChapterAudio -> exportChapterAudio(intent.href, intent.title)
            ReaderIntent.CloseChapterAudioExport -> closeChapterAudioExport()
            ReaderIntent.SaveChapterAudioExport -> saveChapterAudioExport()
            ReaderIntent.CancelChapterPreparation -> ttsController.cancelChapterPreparation()
            ReaderIntent.DeletePreparedChapter -> deletePreparedChapter(everywhere = true)
            ReaderIntent.DeletePreparedChapterFromThisPhone -> deletePreparedChapter(everywhere = false)
            ReaderIntent.DownloadPreparedChapter -> downloadPreparedChapter()
            ReaderIntent.AllowPreparationNotifications -> allowPreparationNotifications()
            ReaderIntent.ManageCloudStorage -> onManageCloudStorage()
            ReaderIntent.TurnOnCloudUploads -> onOpenCloudUploadConsent()
            ReaderIntent.DownloadDropboxAudio -> downloadDropboxAudio()
            ReaderIntent.TurnOnDropboxSharing -> viewModelScope.launch {
                ttsController.turnOnDropboxSharing()?.let { needs -> onOpenDropbox(needs.serverId) }
            }
            ReaderIntent.DismissDropboxOffer -> ttsController.dismissDropboxOffer()
            is ReaderIntent.PreviouslyListen -> {
                updateState { it.copy(previouslySpeaking = true) }
                ttsController.previewVoice(viewState.value.selectedTtsVoiceId, intent.text)
                // Idle again (the voice finished, failed or was stopped) puts the button back to Listen.
                viewModelScope.launch {
                    awaitPreviewEnd(ttsController.previewState)
                    updateState { it.copy(previouslySpeaking = false) }
                }
            }
            ReaderIntent.PreviouslyStop -> {
                ttsController.stopPreview()
                updateState { it.copy(previouslySpeaking = false) }
            }
            ReaderIntent.PreviouslyClose -> {
                if (isTtsControllerCreated) ttsController.stopPreview()
                updateState { it.copy(previouslyCard = null, previouslySpeaking = false) }
            }
            is ReaderIntent.Ask -> readerAsk.handle(intent.action)
            is ReaderIntent.AcceptSupertonicTermsAndSelect -> {
                supertonicTermsStore.acceptCurrentTerms()
                updateState { state -> state.copy(hasAcceptedSupertonicTerms = true) }
                selectTtsVoice(intent.voiceId)
            }
            ReaderIntent.CloseVoiceSettings -> closeVoiceSettings()
            is ReaderIntent.SetTtsRate -> setTtsRate(intent.rate)
            is ReaderIntent.SetTtsPitch -> setTtsPitch(intent.pitch)
            is ReaderIntent.SetTtsEnabled -> setTtsEnabled(intent.enabled)
            ReaderIntent.ToggleAudioOnlyMode -> toggleAudioOnlyMode()
            ReaderIntent.ToggleCast -> toggleCast()
            ReaderIntent.RetryCast -> castController?.setEnabled(true)
            ReaderIntent.ShowCastVoices -> showCastVoices()
            ReaderIntent.HideCastVoices -> {
                stopTtsPreview()
                updateState { it.copy(isCastVoicesVisible = false) }
            }
            is ReaderIntent.PickCastVoice -> viewModelScope.launch { castController?.pickVoice(intent.characterId, intent.voiceId) }
            is ReaderIntent.OpenCastThisIs -> openCastThisIs(intent.href, intent.before, intent.quote)
            ReaderIntent.DismissCastThisIs -> updateState { it.copy(castThisIs = null) }
            is ReaderIntent.ChooseCastSpeaker -> chooseCastSpeaker(intent.characterId, intent.newName)
            is ReaderIntent.SeekTo -> seekTo(intent.audioTimestampMs)
            is ReaderIntent.SetPlaybackSpeed -> setPlaybackSpeed(intent.speed)
            is ReaderIntent.StartSleepTimer -> startSleepTimer(intent.durationMs)
            is ReaderIntent.StartCustomSleepTimer -> startCustomSleepTimer(intent.minutes)
            ReaderIntent.ExtendSleepTimer -> sleepTimer.extend(SLEEP_EXTEND_MINUTES * SleepTimer.MS_PER_MINUTE)
            ReaderIntent.CancelSleepTimer -> cancelSleepTimer()
            ReaderIntent.SleepAtChapterEnd -> sleepAtChapterEnd()
            ReaderIntent.DismissSleepTimerWarning -> sleepTimer.dismissWarning()
            is ReaderIntent.SkipForward -> skipForward(intent.milliseconds)
            is ReaderIntent.SkipBackward -> skipBackward(intent.milliseconds)
            ReaderIntent.ToggleToc -> toggleToc()
            is ReaderIntent.SetContentsDocked -> updateState { it.copy(contentsDocked = intent.docked) }
            is ReaderIntent.SetPanelPinned -> {
                saveUserPreferenceUseCase(PreferencesKey.ReaderPanelPinned, intent.pinned)
                updateState { it.copy(panelPinned = intent.pinned) }
            }
            is ReaderIntent.ToggleContentsGroup -> toggleContentsGroup(intent.flatIndex)
            is ReaderIntent.SelectContentsTab -> selectContentsTab(intent.tab)
            is ReaderIntent.GoToChapter -> pickChapter(intent.href, intent.currentPosition)
            ReaderIntent.GoToNextChapter -> goToNextChapter()
            ReaderIntent.GoToPreviousChapter -> goToPreviousChapter()
            is ReaderIntent.GoToChapterAndPlay -> goToChapterAndPlay(intent.href, intent.currentPosition)
            ReaderIntent.GoToNextChapterAndPlay -> goToNextChapterAndPlay()
            ReaderIntent.GoToPreviousChapterAndPlay -> goToPreviousChapterAndPlay()
            is ReaderIntent.SetHighlightColor -> setHighlightColor(intent.colorArgb)
            ReaderIntent.Retry -> retry()
            ReaderIntent.DismissNoAudioMessage -> dismissNoAudioMessage()
            ReaderIntent.DismissTtsVoiceFellBack -> updateState { it.copy(ttsVoiceFallback = null) }
            ReaderIntent.RetryTtsPlayback -> retryTtsPlayback()
            ReaderIntent.DismissTtsPlaybackFailed -> dismissTtsPlaybackFailed()
            ReaderIntent.DismissTtsVoiceMissing -> updateState { it.copy(ttsVoiceMissingName = null) }
            ReaderIntent.RetryPositionSave -> retryPositionSave()
            ReaderIntent.ToggleBookmarks -> toggleBookmarks()
            is ReaderIntent.Saved -> handleSaved(intent.action)
            is ReaderIntent.Pronunciation -> pronunciation?.on(intent.action)
            is ReaderIntent.Comic -> handleComic(intent.action)
        }
    }

    private fun dismissNoAudioMessage() {
        updateState { it.copy(showNoAudioMessage = false) }
    }

    private fun dismissTtsPlaybackFailed() {
        updateState { it.copy(showTtsPlaybackFailed = false) }
    }

    private fun retryTtsPlayback() {
        updateState { it.copy(showTtsPlaybackFailed = false) }
        togglePlayback()
    }

    private fun retryPositionSave() {
        if (positionSaveCoordinator.retry()) {
            updateState { it.copy(showPositionSaveFailed = false) }
        }
    }

    private fun retry() {
        openTracker.retry()
        updateState { it.copy(error = null) }
        beginContinueReadingOpenRetry()
        if (isLastBookOnLaunch) {
            lastBookLaunchSourceScreen = "reader"
            lastBookLaunchEntryPoint = "reader_retry"
            lastBookLaunchOutcomeGate.beginAttempt()
            analytics.logEvent(
                NavigationAnalyticsEvent.LastBookLaunchAttempted(
                    bookType = bookType.name.lowercase(),
                    stage = "retry",
                    screen = "reader",
                    sourceScreen = lastBookLaunchSourceScreen,
                    entryPoint = lastBookLaunchEntryPoint,
                ),
            )
            analytics.logBreadcrumb(
                DiagnosticContext(
                    screen = "reader",
                    sourceScreen = lastBookLaunchSourceScreen,
                    entryPoint = lastBookLaunchEntryPoint,
                    action = "open_last_book",
                    operation = "reader_open",
                    stage = "retry",
                    outcome = "started",
                    mediaType = bookType.name.lowercase(),
                ),
            )
        }
        initializeReader()
    }

    private fun goToNextPage() {
        pageTurned()
        bookController.goToNextPage()
    }

    private fun goToPreviousPage() {
        pageTurned()
        bookController.goToPreviousPage()
    }

    private fun observeSettingsChanges() {
        getReaderSettingsUseCase()
            .onEach { settings ->
                com.retro99.saved.ui.savedPagePercentages.settings(settings)
                val uiSettings = settings.toUiModel()
                val previousTtsEnabled = viewState.value.publicationState?.settings?.ttsEnabled
                bookController.setSettings(uiSettings)
                updatePublicationState { it.copy(settings = uiSettings) }
                if (
                    viewState.value.isTtsReadAloud &&
                    !viewState.value.isReadAloud &&
                    previousTtsEnabled != null &&
                    previousTtsEnabled != uiSettings.ttsEnabled
                ) {
                    applyTtsEnabled(uiSettings.ttsEnabled)
                }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Updates the PublicationState within the ViewState.
     * Only applies the update if publicationState is not null.
     */
    private inline fun updatePublicationState(crossinline update: (PublicationState) -> PublicationState) {
        updateState { state ->
            state.publicationState?.let { pubState ->
                state.copy(publicationState = update(pubState))
            } ?: state
        }
    }

    private var bookPageList: kotlinx.coroutines.Deferred<com.retro99.epub.api.EpubPageList?>? = null
    private var bookPages: BookPages? = null

    /** The book pages on screen at [locator]: print pages, or else positions (see [BookPages]). */
    private suspend fun bookPageFor(locator: com.retro99.reader.ui.model.LocatorState): BookPageInfo? {
        // The position count needs the navigator's publication, so it is asked for until known.
        val pages = bookPages ?: BookPages(bookPageList?.await(), bookController.positionCount())
            .also { pages ->
                if (pages.hasPrintPages || pages.computedPage(1) != null) bookPages = pages
                // The book page shows this same count.
                if (!pages.hasPrintPages) bookController.positionCount()?.let { count ->
                    viewModelScope.launch { saveBookPositions(bookLengths, bookUuid, count) }
                }
            }
        val page = if (pages.hasPrintPages) {
            val ids = pages.ids(locator.href)
            val (before, onScreen) = if (ids.isEmpty()) -1 to -1 else
                PrintPageScript.parse(bookController.runPageScript(PrintPageScript.script(ids))) ?: return null
            pages.printPage(locator.href, before, onScreen, atFileStart = (locator.progression ?: 1.0) <= 0.0)
        } else {
            pages.computedPage(locator.position)
        }
        // A fixed-layout book's chapter pages are always "Page 1 of 1".
        return page?.copy(always = pages.fixedLayout)
    }

    private fun observeBookLocationChanges() {
        observeListeningPreview()
        bookController.recordedPageTurnInputs.onEach {
            if (isWebPlatform()) dismissPositionNotice()
            pendingLinkReadingPlace = null
            returningReadingPlace = null
            readingControlsLearned()
            updateState { it.copy(pageTurns = it.pageTurns + 1) }
            if (viewState.value.returnedReadingPlace != null) updateState { it.copy(returnedReadingPlace = null) }
        }.launchIn(viewModelScope)
        bookController.pageTouches.onEach {
            pendingSearchReturn = null
            contentsPick.pageTouched()
        }.launchIn(viewModelScope)
        // The place the link left comes with the event: the reader may have moved by the time this runs.
        bookController.linkJumps.onEach { left ->
            cancelPlaybackRestart()
            val state = viewState.value
            val here = state.currentPosition
            val from = left?.toPositionUiModel(basePosition = here, createdAt = now().toString()) ?: here
            leaveReturnPoint(from, JumpKind.LINK)
            if (state.journeyReturn == null) {
                pendingLinkReadingPlace = state.rememberReadingPlace(from, JumpKind.LINK)?.let { it to nowMillis() }
            }
        }.launchIn(viewModelScope)
        bookController.currentLocator
            .onEach { locator ->
                val currentState = viewState.value
                val recapNavigated = navigationTarget != null
                val positionUiModel = locator.toPositionUiModel(
                    basePosition = currentState.currentPosition,
                    createdAt = now().toString(),
                )
                if (navigationTarget?.invoke(positionUiModel) == true) finishNavigation(ProductOutcome.Succeeded)
                observeSearchReturn(positionUiModel, locator.chapterInfo?.currentPage)
                contentsPick.pageMoved(locator.href, locator.progression)
                noteOpenReaderMoved(locator.href, locator.progression)
                originsFade(positionUiModel, locator.chapterInfo?.currentPage, locator.chapterInfo?.totalPages)
                val moved = currentState.currentPosition?.let { old ->
                    pageChanged(old, currentState.chapterInfo?.currentPage, positionUiModel, locator.chapterInfo?.currentPage)
                } == true
                if (moved) {
                    val pending = pendingLinkReadingPlace
                    pendingLinkReadingPlace = null
                    pending?.let { (origin, startedAt) ->
                        if (nowMillis() - startedAt < READER_NAVIGATION_TIMEOUT_MS && !origin.matches(positionUiModel)) {
                            updateState { it.copy(journeyReturn = it.journeyReturn ?: origin) }
                        }
                    }
                }
                val returnPlace = currentState.journeyReturn
                if (returnPlace != null) {
                    if (returningReadingPlace != null) Logger.d(tag = "ScrubReturn") {
                        "locator ${positionUiModel.href}@${positionUiModel.progression} total=${positionUiModel.totalProgression} moved=$moved matches=${returnPlace.matches(positionUiModel)}"
                    }
                    if (returnPlace.matches(positionUiModel)) {
                        if (returningReadingPlace == returnPlace) finishReadingReturn(returnPlace)
                        else if (moved) clearReadingReturn()
                    } else if (moved && normaliseTocHref(positionUiModel.href) == normaliseTocHref(returnPlace.position.href)) {
                        val anchor = returnPlace.pageAnchor()
                        if (anchor != null) viewModelScope.launch {
                            val relation = SavedPageScript.parseRelation(bookController.runPageScript(SavedPageScript.placeRelation(anchor)))
                            val latest = viewState.value
                            if (relation == "on" && latest.journeyReturn == returnPlace && latest.currentPosition == positionUiModel) {
                                if (returningReadingPlace == returnPlace) finishReadingReturn(returnPlace)
                                else clearReadingReturn()
                            }
                        }
                    }
                }
                updatePosition(positionUiModel)
                savePdfPageCount(positionUiModel)
                if (!contentReady && !hasRequestedClose) {
                    contentReady = true
                    if (currentState.hasTextLayer) {
                        val readingOrder = bookController.searchReadingOrder()
                        updateState { it.copy(bookSearchReadingOrder = it.bookSearchReadingOrder.ifEmpty { readingOrder }) }
                    }
                    if (currentState.hasTextLayer) viewModelScope.launch {
                        val starts = bookController.chapterStartProgressions()
                        val order = viewState.value.bookSearchReadingOrder.ifEmpty { bookController.searchReadingOrder() }
                        updateState {
                            it.copy(
                                chapterStartProgressions = starts,
                                journeyChapterProgressions = starts.filter { value -> value > 0.0 && value < 1.0 },
                                journeyPartProgressions = topLevelTickProgressions(it.tableOfContents, order, starts),
                            )
                        }
                    }
                    openTracker.complete(ProductOutcome.Succeeded)
                    refreshProductUsage()
                }
                positionUiModel.totalProgression?.let { progress ->
                    // The length the view state keeps; reading the table on every page turn read all of it.
                    completionOf(progress, viewState.value.bookLength)?.let { completed ->
                        productUsage.observeCompletion("$serverId:$bookUuid", completed, currentUsageMode(), initial = !completionInitialized)
                    }
                    completionInitialized = true
                }
                positionUiModel.toRecapPage(locator.chapterInfo?.currentPage)
                    ?.let { page -> recapCapture?.onPageShown(page, navigated = recapNavigated,
                        scrollMode = currentState.currentSettings?.scrollMode == true) }

                // Update chapter info from the enriched locator state
                // (word count is used internally by ReadingSpeedTracker via the locator flow)
                val bookPage = bookPageFor(locator)
                updateState { it.copy(chapterInfo = locator.chapterInfo, bookPage = bookPage) }
                refreshSearchDecorations()
                savedItems.onPageChanged(positionUiModel)
            }
            .launchIn(viewModelScope)
    }

    private var pdfPagesSaved: Int? = null

    /** Where the book was when it opened (or when a late place last moved it): a different place later means a page was turned. */
    private var openedAt: Pair<String?, Double?>? = null
    private var pageTurnedSinceOpen = false

    /** What the open put on the screen, with the time it was read: what a late place from KOReader sync is weighed against. */
    private var openedPlace: PositionDomainModel? = null
    private val previouslyOffers = PreviouslyOffers(
        load = { key -> getUserPreferenceUseCase<Long>(PreferencesKey.PreviouslyOffered(serverId, bookUuid)) },
        save = { _, at -> saveUserPreferenceUseCase(PreferencesKey.PreviouslyOffered(serverId, bookUuid), at) },
    )

    private fun noteOpenReaderMoved(href: String?, progression: Double?) {
        val first = openedAt
        if (first == null) {
            openedAt = href to progression
            return
        }
        if (openPlaceMoved(first, href, progression)) pageTurnedSinceOpen = true
    }

    /** A panel, search, selection or sheet was used since the book opened, even if it is closed again. */
    private var panelUsedSinceOpen = false

    /** When the reader started to open (and so asked KOReader for the place), and when the place it opened at was set. */
    private var openRequestedAt: kotlin.time.TimeMark? = null
    private var openedPlaceAt: kotlin.time.TimeMark? = null

    private fun openActivity() = OpenActivity(
        pageTurned = pageTurnedSinceOpen,
        panelUsed = panelUsedSinceOpen,
        sinceRequestMillis = openRequestedAt?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE,
        openForMillis = openedPlaceAt?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE,
    )

    /** This copy's stored length, read now (not the view state's, which may not have loaded yet), for "completed" at open. */
    private suspend fun storedBookLength(): com.retro99.books.domain.BookLength? = bookLengths.observeAll().first()[bookUuid]

    /** A PDF's page count, from the first shown page past the first, kept so "finished" is its last page. */
    private fun savePdfPageCount(position: PositionUiModel) {
        if (position.href != PdfPosition.HREF) return
        val pages = PdfPosition.pageCount(position.position, position.totalProgression) ?: return
        if (pages == pdfPagesSaved) return
        pdfPagesSaved = pages
        val uuid = bookUuid
        viewModelScope.launch { bookLengths.save(uuid, com.retro99.books.domain.BookLength(pages = pages)) }
    }

    /**
     * Observes reading time info from the ReadingSpeedTracker.
     * The tracker handles all the logic internally (settings, page info, word count).
     */
    private fun observeReadingTimeInfo() {
        readingSpeedTracker.readingTimeInfo
            .onEach { readingTimeInfo ->
                updateState { it.copy(chapterReadingTimeInfo = readingTimeInfo) }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Persists a confident reading speed measurement to settings.
     */
    private fun observeReadingSpeedPersistence() {
        readingSpeedTracker.establishedReadingSpeedWpm
            .filterNotNull()
            .distinctUntilChanged()
            .combine(getReaderSettingsUseCase()) { wpm, settings -> wpm to settings }
            .onEach { (wpm, settings) ->
                if (settings.readingSpeedWpm != wpm) {
                    saveReaderSettingsUpdate { latestSettings ->
                        latestSettings.copy(readingSpeedWpm = wpm)
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    private fun observeAudioPlaybackState() {
        audioController.audioPlaybackState
            .onEach { state ->
                updateAudioPosition(
                    positionMs = state.currentPositionMs,
                    totalDurationMs = state.totalDurationMs,
                )
            }
            .launchIn(viewModelScope)

        audioController.currentAudioLocator
            .onEach { audioLocator ->
                val audioHref = audioLocator?.locator?.href ?: return@onEach
                audioTimeHref = audioHref
                if (audioHref != narrationSpanHref) {
                    narrationSpanHref = audioHref
                    viewModelScope.launch { updateNarrationChapterSpan(audioHref) }
                }
                val currentHref = viewState.value.currentPosition?.href
                if (!viewState.value.hasTextLayer && audioHref != currentHref) {
                    updatePublicationState { pubState ->
                        pubState.copy(
                            position = pubState.position?.copy(href = audioHref),
                        )
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    private fun initializeReader() {
        openRequestedAt = kotlin.time.TimeSource.Monotonic.markNow()
        viewModelScope.launch {
            runReaderOpen(
                onCancelled = { openTracker.complete(ProductOutcome.Cancelled, "reader_open_cancelled") },
                onUnexpected = { error -> failInitialization(error, "unexpected_reader_open_failure") },
            ) {
                initializeReaderUseCase(serverId, bookUuid, bookType)
                    .onSuccess { data ->
                        // A kind this platform reads (EPUB; PDF on Android) opens through the publication;
                        // the others show their own reader.
                        if (data.bookKind == BookKind.COMIC && BookKind.COMIC in ReaderCapabilities.readableKinds) {
                            updateState { it.copy(bookKind = data.bookKind) }
                            openComic(data)
                        } else if (data.bookKind in ReaderCapabilities.readableKinds) {
                            if (data.bookKind != BookKind.EPUB) updateState { it.copy(bookKind = data.bookKind) }
                            openPublication(data)
                        } else {
                            updateState { it.copy(bookKind = data.bookKind, bookTitle = data.bookTitle) }
                        }
                    }
                    .onFailure { error -> failInitialization(error, "reader_initialization_failed") }
            }
        }
    }

    private fun failInitialization(error: AppError, reasonCode: String) {
        completeContinueReadingOpenFailure(error, stage = "initialization")
        if (!isContinueReadingCancellation(error)) {
            analytics.logEvent(
                ReaderAnalyticsEvent.BookOpenFailed(
                    bookUuid = bookUuid,
                    bookType = bookType.name,
                    errorMessage = error.message ?: "Unknown reader initialization error",
                ),
            )
        }
        reportReaderOpenFailure(error = error, stage = "initialization", reasonCode = reasonCode)
        updateState { it.copy(error = error) }
    }

    /**
     * A comic opens in Parrot's own reader ([ComicBookController]); positions, sync, bookmarks
     * and statistics go through the same paths as a publication's.
     */
    private suspend fun openComic(data: ReaderInitializationData) {
        val comic = getKoin().get<EpubFileChecker>().openComic(data.localEbookPath)
        if (comic == null) {
            failInitialization(AppError.UnknownError(IllegalStateException("This comic can't be opened.")), "comic_open_failed")
            return
        }
        val thisDeviceName = installationDeviceIdentity.positionDeviceName()
        val conflictServerName = conflictSourceName(serverId, serverRegistry)
        val (storedPosition, conflict) = data.progressResult.toUiData()
        chapterHrefs = { comic.pages }
        val position = storedPosition.withResolvedChapter(chapterHrefs)
        openedPlace = data.progressResult.placeOnOpen()
        openedPlaceAt = kotlin.time.TimeSource.Monotonic.markNow()
        restoredPositionSaveGuard.restored(position)
        val prompt = readerStartupPrompt(
            linkedResumeResolved,
            conflict,
            remoteName = conflictServerName,
            thisDeviceName = thisDeviceName,
            findLinkedResume = ::findLinkedResume,
        )
        val start = ComicPosition.pageIndex(position?.href, position?.position, position?.totalProgression, comic.pages)
        // "Finished" is the last page once the page count is known.
        viewModelScope.launch { bookLengths.save(data.bookUuid, com.retro99.books.domain.BookLength(pages = comic.pages.size)) }
        comicPageTitles = comic.pages.indices.map { index -> getString(StringRes.reader_page_number, index + 1) }
        val controller = ComicBookController(comic, start)
        comicController = controller
        val prefs = getUserPreferenceUseCase<ComicReaderPrefs>(PreferencesKey.ComicReader) ?: ComicReaderPrefs()
        val rightToLeft = getUserPreferenceUseCase<Boolean>(PreferencesKey.ComicRightToLeft(serverId, bookUuid)) ?: comic.rightToLeft
        startStatisticsSession()
        analytics.logEvent(ReaderAnalyticsEvent.BookOpened(bookUuid = data.bookUuid, bookType = data.bookType.name))
        position?.let(::trackFurthestPosition)
        position?.totalProgression?.let { progress ->
            completionOf(progress, storedBookLength())?.let { productUsage.observeCompletion("$serverId:$bookUuid", it, UsageMode.Reading, initial = true) }
            completionInitialized = true
        }
        updateState { state ->
            state.copy(
                bookUuid = data.bookUuid,
                bookTitle = data.bookTitle,
                bookAuthor = data.bookAuthor,
                bookCoverUrl = data.bookCoverUrl,
                bookKind = BookKind.COMIC,
                publicationState = PublicationState(publication = null, settings = data.initialSettings.toUiModel(), position = position),
                bookType = data.bookType,
                comic = ComicUiState(
                    pages = comic.pages,
                    page = start,
                    rightToLeft = rightToLeft,
                    settings = prefs,
                    showTapZones = !prefs.tapZonesSeen,
                    source = controller,
                ),
                positionConflict = prompt.positionConflict,
                positionSettleBar = prompt.positionSettleBar,
                conflictServerName = conflictServerName,
                thisDeviceName = thisDeviceName,
                linkedResumeOffer = prompt.linkedResumeOffer,
                error = null,
            )
        }
        completeContinueReadingOpen(outcome = ContinueReadingOpenOutcome.Succeeded)
        scheduleCurrentBookTargetCheckpoint()
        var shownPage = start
        controller.page
            .onEach { page ->
                // A forward turn of one page or one spread counts as a page read (statistics).
                if (page > shownPage && page <= shownPage + 2) comicPagesRead++
                shownPage = page
                updateState { state -> state.copy(comic = state.comic?.copy(page = page)) }
            }
            .launchIn(viewModelScope)
        controller.widePages
            .onEach { wide -> updateComic { it.copy(widePages = wide) } }
            .launchIn(viewModelScope)
        observeBookLocationChanges()
        observeAppliedPositions()
        observeArrivedPositions(data.downloadedAtOpen)
        savedItems.start(serverId, bookUuid)
        pronunciation?.start()
    }

    private fun handleComic(action: ComicAction) {
        val controller = comicController ?: return
        when (action) {
            is ComicAction.Shown -> {
                controller.twoPagesShown = action.twoPages
                if (action.page != controller.page.value) {
                    controller.showPage(action.page)
                    pageTurned()
                } else {
                    // The same first page in a new pairing (turned sideways, a wide page found): its bookmark may differ.
                    viewState.value.currentPosition?.let(savedItems::onPageChanged)
                }
            }
            is ComicAction.GoTo -> {
                // The origin first: the page reports its landing as soon as it is shown.
                val target = ComicPosition.locator(controller.pages, action.page).href
                val moves = action.page != controller.page.value
                setJumpOrigin(viewState.value.currentPosition, landing = if (moves) { place -> place.href == target } else null)
                if (action.page !in controller.shownPages()) leaveReturnPoint(viewState.value.currentPosition, JumpKind.PAGE)
                controller.showPage(action.page)
            }
            ComicAction.Next -> controller.goToNextPage()
            ComicAction.Previous -> controller.goToPreviousPage()
            ComicAction.ToggleDisplay -> updateComic { it.copy(isDisplayVisible = !it.isDisplayVisible) }
            is ComicAction.SetFitWidth -> saveComicPrefs { it.copy(fitWidth = action.fitWidth) }
            is ComicAction.SetTwoPages -> saveComicPrefs { it.copy(twoPages = action.twoPages) }
            is ComicAction.SetRightToLeft -> {
                saveUserPreferenceUseCase(PreferencesKey.ComicRightToLeft(serverId, bookUuid), action.rightToLeft)
                updateComic { it.copy(rightToLeft = action.rightToLeft) }
            }
            ComicAction.ShowTapZones -> updateComic { it.copy(showTapZones = true, isDisplayVisible = false) }
            ComicAction.HideTapZones -> {
                updateComic { it.copy(showTapZones = false) }
                saveComicPrefs { it.copy(tapZonesSeen = true) }
            }
        }
    }

    private fun updateComic(change: (ComicUiState) -> ComicUiState) {
        updateState { state -> state.copy(comic = state.comic?.let(change)) }
    }

    private fun saveComicPrefs(change: (ComicReaderPrefs) -> ComicReaderPrefs) {
        val prefs = change(viewState.value.comic?.settings ?: return)
        saveUserPreferenceUseCase(PreferencesKey.ComicReader, prefs)
        updateComic { it.copy(settings = prefs) }
    }

    /**
     * "Previously...": a book last read [lastReadAtMs] or earlier, at least the chosen days ago, is
     * offered a card built from the text before [position]. Once per return. Never breaks the open.
     */
    private suspend fun offerPreviously(position: PositionUiModel?, lastReadAtMs: Long?) {
        try {
            val now = nowMillis()
            val days = getReaderSettingsUseCase().first().previouslyDays
            val progression = position?.totalProgression
            if (!shouldOfferPreviously(lastReadAtMs, now, days, progression) || lastReadAtMs == null || position == null) return
            val chapterProgression = position.progression ?: return
            // The old "Last time" sheet waits while this is on offer.
            updateState { it.copy(previouslyOffered = true) }
            val href = position.href.substringBefore('#')
            val sentences = ttsController.chapterSentenceTexts(href) ?: return clearPreviouslyOffer()
            // The place is found by the words the page showed; without them nothing of this chapter counts.
            val earlier = if (sentencesBefore(sentences, chapterProgression, position.textAnchor?.after.orEmpty(), position.textAnchor?.before.orEmpty()).isEmpty()) {
                val order = ttsController.chapterReadingOrder()
                order.take(order.indexOf(href).coerceAtLeast(0)).asReversed().take(3).map { ttsController.chapterSentenceTexts(it).orEmpty() }
            } else emptyList()
            val read = readBefore(sentences, chapterProgression, position.textAnchor?.after.orEmpty(), position.textAnchor?.before.orEmpty(), earlier)
            val words = withTimeoutOrNull(5_000) { viewState.first { it.bookWords != null }.bookWords }
            val card = buildPreviouslyCard(
                chapterTitle = position.title,
                before = read,
                percent = bookPercent(progression, viewState.value.bookLength),
                wordsLeft = words?.let { remainingWords(it, position.href, chapterProgression) },
                wpm = viewState.value.chapterReadingTimeInfo?.wordsPerMinute,
                daysAway = daysAway(lastReadAtMs, now),
            ) ?: return clearPreviouslyOffer()
            if (!previouslyOffers.claim("$serverId:$bookUuid", lastReadAtMs)) return clearPreviouslyOffer()
            updateState { it.copy(previouslyCard = card) }
            // The AI recap, if this user has one: the sheet shows the card now and gains it when it arrives.
            val summary = withTimeoutOrNull(8_000) {
                combine(
                    recapRepository.observeHistory(bookUuid),
                    recapSettings.observeCloudRecapsEnabled(),
                    recapSettings.observeFeatureAvailable(),
                ) { history, enabled, available -> previouslyAiSummary(history, enabled, available, progression) }
                    .first { it != null }
            }
            if (summary != null) updateState { state -> state.copy(previouslyCard = state.previouslyCard?.copy(summary = summary)) }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            clearPreviouslyOffer()
        }
    }

    private fun clearPreviouslyOffer() = updateState { it.copy(previouslyOffered = false) }

    private suspend fun openPublication(data: ReaderInitializationData) {
        val thisDeviceName = installationDeviceIdentity.positionDeviceName()
        val conflictServerName = conflictSourceName(serverId, serverRegistry)
        val settings = data.initialSettings.toUiModel()
        val customFonts = getCustomReaderFontsUseCase().first()
        val bookType = data.bookType
        val (storedPosition, conflict) = data.progressResult.toUiData()
        // A Dropbox book's place pulled from Parrot Cloud names its chapter by a reference: find this copy's file.
        val pages = viewModelScope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            epubPageListReader.readPageList(data.localEbookPath).get()
        }
        // A PDF has no reading order: its one place is `pdf`. An EPUB whose order came back empty resolves nothing.
        val isPdf = data.localEbookPath.endsWith(".pdf", ignoreCase = true)
        chapterHrefs = { pages.await()?.readingOrder.orEmpty().ifEmpty { if (isPdf) listOf(PdfPosition.HREF) else emptyList() } }
        val position = storedPosition.withResolvedChapter(chapterHrefs)
        Logger.d(tag = "ParrotReaderPosition") {
            "stored place at open: href=${position?.href} chapterIndex=${position?.chapterIndex} progression=${position?.progression} total=${position?.totalProgression}"
        }
        openedPlace = data.progressResult.placeOnOpen()
        openedPlaceAt = kotlin.time.TimeSource.Monotonic.markNow()
        restoredPositionSaveGuard.restored(position)
        // Checked while the publication opens; it waits at most 2 seconds for servers.
        val startupPrompt = viewModelScope.async {
            readerStartupPrompt(
                linkedResumeResolved,
                conflict,
                remoteName = conflictServerName,
                thisDeviceName = thisDeviceName,
                findLinkedResume = ::findLinkedResume,
            )
        }

        val pageListPath = data.localEbookPath
        openedEbookPath = data.localEbookPath
        attachCast(data.bookUuid, data.localEbookPath)
        bookPageList = pages
        bookWordsJob?.cancel()
        updateState { it.copy(bookWords = null) }
        publicationService.openPublication(
            filePath = data.localEbookPath,
            serverId = data.serverId,
            bookUuid = data.bookUuid,
            bookType = bookType,
        ).onSuccess { publication ->
            // Track book opened event
            startStatisticsSession()
            startRecapSession(data.serverId, data.bookUuid, position, publication.language)
            analytics.logEvent(
                ReaderAnalyticsEvent.BookOpened(
                    bookUuid = data.bookUuid,
                    bookType = bookType.name,
                )
            )

            // One prompt at most: a newer linked copy replaces the same-copy conflict, and
            // book detail's answer (linkedResumeResolved) replaces both.
            val prompt = startupPrompt.await()

            val firstReading = storedPosition == null && data.bookKind == BookKind.EPUB &&
                bookType == BookType.EBOOK && !hiddenListen && prompt.positionConflict == null && prompt.linkedResumeOffer == null
            val openPosition = position ?: if (firstReading) epubFirstReadingPosition(pages.await(), publication.ownTableOfContents) else null
            val showControlsHint = firstReading &&
                getUserPreferenceUseCase<Boolean>(PreferencesKey.ReaderControlsHintSeen) != true

            // Create PublicationState with initial settings and position
            val publicationState = PublicationState(
                publication = publication,
                settings = settings,
                position = openPosition,
                customFonts = customFonts,
            )
            position?.let(::trackFurthestPosition)
            audioTimeHref = position?.href
            position?.totalProgression?.let { progress ->
                completionOf(progress, storedBookLength())?.let { productUsage.observeCompletion("$serverId:$bookUuid", it, UsageMode.Reading, initial = true) }
                completionInitialized = true
            }

            updateState { state ->
                state.copy(
                    bookUuid = data.bookUuid,
                    bookTitle = data.bookTitle,
                    bookAuthor = data.bookAuthor,
                    bookCoverUrl = data.bookCoverUrl,
                    publicationState = publicationState,
                    bookType = bookType,
                    positionConflict = prompt.positionConflict,
                    positionSettleBar = prompt.positionSettleBar,
                    conflictServerName = conflictServerName,
                    thisDeviceName = thisDeviceName,
                    linkedResumeOffer = prompt.linkedResumeOffer,
                    showReadingControlsHint = showControlsHint,
                    panelPinned = getUserPreferenceUseCase<Boolean>(PreferencesKey.ReaderPanelPinned) ?: (data.bookKind == BookKind.EPUB),
                    error = null,
                    currentAudioPositionMs = position?.audioTimestampMs ?: 0L,
                    tableOfContents = publication.tableOfContents,
                    contentsFoundByParrot = publication.foundContents != null,
                    bookLanguage = publication.language,
                )
            }
            completeContinueReadingOpen(outcome = ContinueReadingOpenOutcome.Succeeded)
            scheduleCurrentBookTargetCheckpoint()
            if (isLastBookOnLaunch) {
                reportLastBookLaunchOutcome(
                    outcome = NavigationAnalyticsEvent.LastBookLaunchOutcome.Succeeded,
                    stage = "usable_content",
                    reasonCode = null,
                )
            }
            // The book's time left in Contents: every chapter's words, counted once the book is open,
            // and kept for this copy so "finished" can read the words left.
            bookWordsJob?.cancel()
            if (data.bookKind == BookKind.EPUB) bookWordsJob = viewModelScope.launch {
                countAndSaveBookLength(
                    pageListPath, epubTextReader, data.bookUuid, bookLengths, bookPageList,
                    positionCount = bookController::positionCount,
                ) { words ->
                    updateState { it.copy(bookWords = words) }
                }
            }
            // Start observing after publication is ready
            observeBookLocationChanges()
            observeAppliedPositions()
            observeArrivedPositions(data.downloadedAtOpen)
            observeReadingTimeInfo()
            observeReadingSpeedPersistence()
            if (data.bookKind == BookKind.EPUB) viewModelScope.launch { offerPreviously(position, openedPlace?.timestamp) }
            observeSettingsChanges()
            observeCustomFontChanges()
            savedItems.start(serverId, bookUuid)
            pronunciation?.start()
            // Initialize audio after publication is in state
            if (publication.hasMediaOverlays) {
                initAudio()
                // Recorded narration is the default on a fresh open. Web can rejoin this
                // book's held device voice, so the reader's controls must drive that voice.
                val rejoiningDeviceVoice = listeningEndsWithReader && ttsController.isReadingThisBook()
                if (rejoiningDeviceVoice) {
                    updateState { it.copy(activeSource = ListenSource.DEVICE_VOICE, isListening = true) }
                }
                initTts(keepNarrationActive = !rejoiningDeviceVoice)
            } else {
                if (bookType == BookType.READALOUD) {
                    // Track when a ReadAloud book is missing media overlays and show snackbar
                    analytics.logEvent(
                        ReaderAnalyticsEvent.ReadAloudMissingMediaOverlays(
                            bookUuid = data.bookUuid,
                        ),
                    )
                    updateState { state -> state.copy(showNoAudioMessage = true) }
                }
                // No text to speak in a PDF yet (run L1).
                if (currentViewState().hasTextLayer) initTts()
            }
        }.onFailure { error ->
            completeContinueReadingOpenFailure(error, stage = "publication")
            if (!isContinueReadingCancellation(error)) {
                analytics.logEvent(
                    ReaderAnalyticsEvent.BookOpenFailed(
                        bookUuid = data.bookUuid,
                        bookType = bookType.name,
                        errorMessage = error.message ?: "Unknown publication error",
                    )
                )
            }
            reportReaderOpenFailure(
                error = error,
                stage = "publication",
                reasonCode = "publication_open_failed",
            )
            updateState { it.copy(error = error) }
        }
    }

    private fun reportReaderOpenFailure(
        error: AppError,
        stage: String,
        reasonCode: String,
    ) {
        val isContinueReadingCancellation = isContinueReadingCancellation(error)
        val resolvedReasonCode = when {
            isContinueReadingCancellation -> ContinueReadingOpenReasonCode.ReaderOpenCancelled.value
            error is AppError.AuthError && stage == "initialization" -> "server_not_authenticated"
            else -> reasonCode
        }
        openTracker.complete(if (isContinueReadingCancellation) ProductOutcome.Cancelled else ProductOutcome.Failed, resolvedReasonCode)
        val context = DiagnosticContext(
            screen = "reader",
            sourceScreen = when {
                continueReadingOpenOperation != null -> "home"
                isLastBookOnLaunch -> lastBookLaunchSourceScreen
                else -> null
            },
            entryPoint = continueReadingOpenOperation?.entryPoint?.value
                ?: lastBookLaunchEntryPoint.takeIf { isLastBookOnLaunch },
            action = when {
                continueReadingOpenOperation != null -> "open_continue_reading"
                isLastBookOnLaunch -> "open_last_book"
                else -> "open_book"
            },
            operation = if (continueReadingOpenOperation != null) "continue_reading_open" else "reader_open",
            stage = stage,
            outcome = if (isContinueReadingCancellation) "cancelled" else "failed",
            reasonCode = resolvedReasonCode,
            mediaType = bookType.name.lowercase(),
            correlationId = continueReadingOpenOperation?.correlationId,
        )
        if (isLastBookOnLaunch) {
            reportLastBookLaunchOutcome(
                outcome = NavigationAnalyticsEvent.LastBookLaunchOutcome.Failed,
                stage = "terminal",
                reasonCode = resolvedReasonCode,
                error = error,
            )
        } else if (error.shouldReportException) {
            error.log(analytics, context)
        } else {
            analytics.logBreadcrumb(context)
        }
    }

    private fun isContinueReadingCancellation(error: AppError): Boolean =
        continueReadingOpenOperation != null && error is AppError.AuthError && error.isCancellation

    private fun beginContinueReadingOpenRetry() {
        val previous = continueReadingOpenOperation ?: return
        continueReadingOpenOperation = analytics.beginContinueReadingOpen(
            entryPoint = previous.entryPoint,
            mediaType = previous.mediaType,
            isRetry = true,
        )
        continueReadingOpenResolved = false
    }

    private fun completeContinueReadingOpenFailure(error: AppError, stage: String) {
        val outcome = if (error is AppError.AuthError && error.isCancellation) {
            ContinueReadingOpenOutcome.Cancelled
        } else {
            ContinueReadingOpenOutcome.Failed
        }
        completeContinueReadingOpen(
            outcome = outcome,
            reasonCode = continueReadingOpenFailureReason(error, stage),
        )
    }

    private fun completeContinueReadingOpen(
        outcome: ContinueReadingOpenOutcome,
        reasonCode: ContinueReadingOpenReasonCode? = null,
    ) {
        val operation = continueReadingOpenOperation ?: return
        if (continueReadingOpenResolved) return
        analytics.completeContinueReadingOpen(operation, outcome, reasonCode)
        continueReadingOpenResolved = true
    }

    private fun continueReadingOpenFailureReason(
        error: AppError,
        stage: String,
    ): ContinueReadingOpenReasonCode = when {
        error is AppError.AuthError && error.isCancellation -> ContinueReadingOpenReasonCode.ReaderOpenCancelled
        error is AppError.AuthError && stage == "initialization" -> ContinueReadingOpenReasonCode.ServerNotAuthenticated
        error is AppError.AuthError -> ContinueReadingOpenReasonCode.PublicationOpenFailed
        error is AppError.NetworkError && error.isConnectivity -> ContinueReadingOpenReasonCode.NetworkUnavailable
        error is AppError.NetworkError && error.isTimeout -> ContinueReadingOpenReasonCode.RequestTimeout
        error is AppError.NetworkError && stage == "initialization" -> ContinueReadingOpenReasonCode.ReaderInitializationFailed
        error is AppError.NetworkError -> ContinueReadingOpenReasonCode.PublicationOpenFailed
        stage == "initialization" -> ContinueReadingOpenReasonCode.ReaderInitializationFailed
        else -> ContinueReadingOpenReasonCode.PublicationOpenFailed
    }

    private fun reportLastBookLaunchOutcome(
        outcome: NavigationAnalyticsEvent.LastBookLaunchOutcome,
        stage: String,
        reasonCode: String?,
        error: AppError? = null,
    ) {
        if (!isLastBookOnLaunch || !lastBookLaunchOutcomeGate.tryResolve()) return

        analytics.logEvent(
            NavigationAnalyticsEvent.LastBookLaunchCompleted(
                screen = "reader",
                outcome = outcome,
                stage = stage,
                reasonCode = reasonCode,
                bookType = bookType.name.lowercase(),
                sourceScreen = lastBookLaunchSourceScreen,
                entryPoint = lastBookLaunchEntryPoint,
            ),
        )
        val context = DiagnosticContext(
            screen = "reader",
            sourceScreen = lastBookLaunchSourceScreen,
            entryPoint = lastBookLaunchEntryPoint,
            action = "open_last_book",
            operation = "reader_open",
            stage = stage,
            outcome = outcome.value,
            reasonCode = reasonCode,
            mediaType = bookType.name.lowercase(),
        )
        if (error != null && error.shouldReportException) {
            error.log(analytics, context)
        } else {
            analytics.logBreadcrumb(context)
        }
    }

    private fun observeCustomFontChanges() {
        getCustomReaderFontsUseCase()
            .onEach { customFonts ->
                updatePublicationState { it.copy(customFonts = customFonts) }
            }
            .launchIn(viewModelScope)
    }

    private fun initAudio() {
        activeNarrationController = audioController
        observeNarrationPlaybackState(audioController)

        // Start sync coordinator (this also triggers lazy initialization of audioController)
        // Note: Initial audio position is handled via constructor injection in AudioController
        syncCoordinator.start(viewModelScope, audioController)
        syncCoordinator.recordedAway
            .onEach { away -> updateState { it.copy(isAwayFromRecordedNarration = away) } }
            .launchIn(viewModelScope)

        // Set now-playing info for mini-player display
        val state = viewState.value
        startingAs(audioController, hiddenListenOwner) {
            audioController.setNowPlayingInfo(
                bookUuid = state.bookUuid,
                bookTitle = state.bookTitle,
                coverUrl = state.bookCoverUrl,
            )
        }

        audioController.audioPlaybackState
            .map { it.isPlayerReady }
            .distinctUntilChanged()
            .filter { it }
            .onEach {
                val retained = audioController.hasRetainedPlayback()
                updateState {
                    it.copy(isAudioPlayerReady = true, isListening = it.isListening || retained && it.listenSource == ListenSource.NARRATION)
                }
            }
            .launchIn(viewModelScope)
        observeAudioPlaybackState()
        observeRecordedListeningPlace()
    }

    private fun observeRecordedListeningPlace() {
        if (hiddenListen) return
        val displayedPage = viewState.map { state ->
            state.currentPosition?.takeIf { state.hasTextLayer && state.isListening && state.listenSource == ListenSource.NARRATION }
        }.distinctUntilChanged()
        viewModelScope.launch {
            combine(displayedPage, audioController.currentAudioLocator.map { it?.locator }.distinctUntilChanged()) { page, locator ->
                page to locator
            }.collectLatest { (page, locator) ->
                val chapter = if (page != null && locator != null) recordedChapter(locator) else null
                val match = if (page != null && locator != null) recordedListeningPlace(page, locator, chapter) else null
                val chapterTitle = chapter?.title ?: locator?.title?.takeIf { page != null && it.isNotBlank() }
                updateState { it.copy(recordedListeningReturn = match, recordedListeningChapterTitle = chapterTitle) }
                if (page != null && locator != null && viewState.value.listenPanel == ListenPanelState.Listen) {
                    val marker = readingNarrationTiming()?.resource(locator.href)?.pageSync
                        ?.get(locator.fragments?.firstOrNull()?.let(::percentDecode))?.fragmentId
                    val excerpt = if (normaliseTocHref(page.href) == normaliseTocHref(locator.href)) sentenceExcerpt(marker)
                    else sentenceExcerpt(marker, locator.href)
                    updateState { state ->
                        if (state.listenSource == ListenSource.NARRATION && state.listenPanel == ListenPanelState.Listen) {
                            state.copy(listeningPreview = state.listeningPreview.copy(voiceExcerpt = excerpt))
                        } else state
                    }
                }
            }
        }
    }

    private fun recordedChapter(locator: LocatorState): TocItemUiModel? {
        val state = viewState.value
        val entries = state.tableOfContents.filter { normaliseTocHref(it.href) == normaliseTocHref(locator.href) }
        val fragment = locator.fragments?.firstOrNull()?.let(::percentDecode)
        return entries.firstOrNull { fragment != null && tocFragment(it.href) == fragment }
            ?: entries.singleOrNull()
            ?: locator.progression?.let { progression ->
                findTocLocation(
                    state.tableOfContents, locator.href, progression, state.bookSearchReadingOrder, state.tocAnchorStarts,
                )?.item?.takeIf { it in entries }
            }
    }

    private suspend fun recordedListeningPlace(
        page: PositionUiModel,
        locator: LocatorState,
        chapter: TocItemUiModel?,
    ): RecordedListeningReturn? {
        val resource = readingNarrationTiming()?.resource(locator.href) ?: return null
        val fragment = locator.fragments?.firstOrNull()?.let(::percentDecode)
        val precise = fragment != null && fragment in resource.pageSync
        val sameFile = normaliseTocHref(page.href) == normaliseTocHref(locator.href)
        val away = if (!sameFile) {
            bookController.hasFacingRecordedResource(locator.href) == false
        } else if (precise) {
            val visibility = bookController.checkSentenceVisibility(checkNotNull(fragment))
            visibility.isKnown && !visibility.showsOnPage
        } else false
        if (!away) return null

        if (precise) {
            return RecordedListeningReturn(chapterTitle = chapter?.title ?: locator.title, hasPreciseSync = true)
        }
        return chapter?.let { RecordedListeningReturn(chapterTitle = it.title, hasPreciseSync = false, chapterHref = it.href) }
    }

    private fun goBackToListeningVoice() {
        val state = viewState.value
        if (state.listenSource != ListenSource.NARRATION || !state.hasTextLayer) {
            contentsPick.backToVoice()
            return
        }
        val place = state.recordedListeningReturn ?: return
        if (place.hasPreciseSync) {
            viewModelScope.launch { syncCoordinator.backToRecordedNarration(allowPaused = true) }
        } else {
            place.chapterHref?.let(bookController::goToChapter)
        }
    }

    private fun initTts(keepNarrationActive: Boolean = false) {
        observeTtsPlaybackOperations()
        viewModelScope.launch {
            viewState.map { state ->
                state.listenSource == ListenSource.DEVICE_VOICE && state.isTtsReadAloud &&
                    state.selectedTtsVoiceId == null && !state.playbackReadyForGuide
            }.distinctUntilChanged().collectLatest { probeDefaultVoice ->
                if (!probeDefaultVoice) return@collectLatest
                // A downloaded pack can finish voice discovery before Android has initialized its built-in voice.
                val ready = ttsController.prepareVoice(null) {}
                com.retro99.reader.ui.tts.TtsTrace.log("guide.defaultVoice", "ready" to ready)
                updateState { it.copy(defaultVoiceReadyForGuide = ready) }
            }
        }
        viewModelScope.launch {
            try {
                ttsSetup().run(keepNarrationActive)
            } finally {
                listeningStart.cancelEarlyPlay()
            }
        }
    }

    private fun ttsSetup(): ReaderTtsSetup = ReaderTtsSetup(
        ttsController = ttsController,
        locators = bookController.currentLocator,
        readSettings = {
            val settings = getReaderSettingsUseCase().first()
            ReaderTtsSetupSettings(
                voiceId = settings.ttsVoiceId,
                isTtsEnabled = settings.ttsEnabled,
            )
        },
        bookLanguage = { currentViewState().bookLanguage },
        hasAcceptedSupertonicTerms = { currentViewState().hasAcceptedSupertonicTerms },
        actions = ReaderTtsSetupActions(
            takeOverNarration = { activeNarrationController = ttsController },
            showVoices = { voices, selectedVoiceId ->
                updateState { state ->
                    state.copy(
                        showNoAudioMessage = false,
                        ttsVoices = voices,
                        selectedTtsVoiceId = selectedVoiceId,
                    )
                }
            },
            startCollectors = {
                // The "End of ch." that went on with the reading while the reader was closed.
                if (!listeningEndsWithReader) {
                    ttsController.sleepTimerKeptWhileClosed()?.let { sleepAtChapterEnd(isNew = false) }
                }
                observeNarrationPlaybackState(ttsController)
                observeTtsPreviewState()
                observeTtsSentenceProgress()
                observeTtsVoicePreparationState()
                observeChapterPreparation()
            },
            markReadAloudAvailable = {
                updateState { state -> state.copy(isTtsReadAloud = true) }
                viewState.value.let { state ->
                    listeningStart.ready(
                        source = state.listenSource,
                        hasNarration = state.isReadAloud,
                        readAloudAvailable = state.isTtsReadAloud,
                        voicesLoaded = state.ttsVoices.isNotEmpty(),
                        readAloudEnabled = state.currentSettings?.ttsEnabled == true,
                        isPlaying = state.isReadingOn,
                        voiceNeedsSetup = deviceVoiceNeedsSetup(state),
                    )
                }
            },
            saveSelectedVoice = { readVoiceId, selectedVoiceId ->
                saveReaderSettingsUpdate { latestSettings ->
                    if (latestSettings.ttsVoiceId == readVoiceId) {
                        latestSettings.copy(ttsVoiceId = selectedVoiceId)
                    } else {
                        latestSettings
                    }
                }
            },
            enableSentencePlayback = { enableTtsSentencePlayback() },
            prepareVoice = { voiceId -> prepareTtsVoice(voiceId) },
        ),
    )

    private fun observeTtsPlaybackOperations() {
        if (isObservingTtsPlaybackOperations) return
        isObservingTtsPlaybackOperations = true
        ttsController.voiceFallbacks
            .onEach { reason ->
                updateState { state ->
                    voiceFallbackToShow(reason, state.isListenSheetVisible)?.let { state.copy(ttsVoiceFallback = it) } ?: state
                }
            }
            .launchIn(viewModelScope)
        ttsController.neuralFallbacks
            .onEach { fallbacks -> updateState { it.copy(neuralVoiceFallbacks = fallbacks) } }
            .launchIn(viewModelScope)
        ttsController.playWentBack
            .onEach { went ->
                runCatching { co.touchlab.kermit.Logger.d(tag = "PlayBack") { "playWentBack is now ${if (went != null) "set" else "null"}" } }
                val order = if (went != null) ttsController.chapterReadingOrder() else emptyList()
                updateState { it.copy(playBackNotice = playBackNotice(went, order)) }
            }
            .launchIn(viewModelScope)
        ttsController.playbackOperations
            .onEach { operation ->
                // What the outcome does to this screen: each screen has its own banner and
                // its own usage session, so both of these belong to every collector.
                updateSentenceListening(operation)
                when (operation) {
                    is TtsPlaybackOperation.Attempted ->
                        updateState { it.copy(showTtsPlaybackFailed = false, ttsVoiceMissingName = null, ttsSpeechServerFailure = null) }
                    is TtsPlaybackOperation.Failed -> {
                        usageSession.checkpoint(UsageEndReason.Error)
                        if (operation.reasonCode == TtsPlaybackFailureReason.VOICE_UNUSABLE) {
                            // Retrying cannot help; the row says what can (plan 3.6).
                            updateState { state ->
                                state.copy(
                                    ttsVoiceMissingName = state.ttsVoices.firstOrNull { it.id == state.selectedTtsVoiceId }?.name
                                        ?: state.selectedTtsVoiceId.orEmpty(),
                                )
                            }
                        } else {
                            val keptPlace = operation.reasonCode == TtsPlaybackFailureReason.START_TIMEOUT
                            // A chapter that could not be loaded is not the book's end: Retry tries it again (RA-48 b).
                            val chapterUnavailable = operation.reasonCode == TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
                            updateState {
                                it.copy(
                                    showTtsPlaybackFailed = true,
                                    ttsPlaybackFailureReason = operation.reasonCode,
                                    ttsSpeechServerFailure = operation.reasonCode.forVoice(it.selectedTtsVoiceId).takeIf { reason -> reason.isSpeechServerFailure },
                                    ttsPlaybackKeptPlace = keptPlace,
                                    ttsChapterUnavailable = chapterUnavailable,
                                )
                            }
                        }
                    }
                    is TtsPlaybackOperation.Succeeded -> updateState { it.copy(ttsSpeechServerFailure = null) }
                    is TtsPlaybackOperation.Cancelled -> Unit
                }
                // The report belongs to the attempt, not to the screen: a second reader of
                // the same book shares the record and reports nothing (QA-BUG-0100).
                ttsOperationReporter.report(operation)
            }
            .launchIn(viewModelScope)
    }

    private var pendingListeningVoiceId: String? = null

    private fun selectTtsVoice(voiceId: String?, listRefreshed: Boolean = false, fromListening: Boolean = false) {
        if (fromListening) pendingListeningVoiceId = null
        if (voiceId.isOwnVoice() && !listRefreshed && viewState.value.ttsVoices.none { voice -> voice.id == voiceId }) {
            // The own voice appears once its model and sample are both on the phone, after the list was loaded: ask again.
            viewModelScope.launch {
                val refreshedVoices = ttsController.availableVoices()
                updateState { state -> state.copy(ttsVoices = refreshedVoices) }
                selectTtsVoice(voiceId, listRefreshed = true, fromListening = fromListening)
            }
            return
        }
        val selectedVoice = viewState.value.ttsVoices
            .firstOrNull { voice -> voice.id == voiceId }
        if (
            selectedVoice?.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC &&
            !currentViewState().hasAcceptedSupertonicTerms
        ) {
            return
        }
        if (selectedVoice?.needsDownload == true) {
            // Keep the current source until the new voice is usable.
            if (fromListening) pendingListeningVoiceId = selectedVoice.id
            updateState { state -> state.copy(pendingTtsVoiceId = selectedVoice.id) }
            prepareTtsVoice(selectedVoice.id)
            return
        }
        val isNeural = selectedVoice?.isNeural == true
        analytics.logEvent(
            ReaderAnalyticsEvent.TtsVoiceSelected(
                bookUuid = bookUuid,
                voiceId = voiceId ?: TTS_SYSTEM_VOICE_KEY,
                isNeural = isNeural,
            ),
        )
        stopTtsPreview()
        ttsController.selectVoice(voiceId)
        lastSupertonicVoiceToSave(voiceId, selectedVoice, currentViewState().hasAcceptedSupertonicTerms)?.let { saved ->
            saveUserPreferenceUseCase(PreferencesKey.LastSupertonicVoice, saved)
            updateState { state -> state.copy(lastSupertonicVoiceId = saved) }
        }
        updatePublicationState { publicationState ->
            publicationState.copy(
                settings = publicationState.settings.copy(ttsVoiceId = voiceId),
            )
        }
        launchReaderSettingsUpdate { settings -> settings.copy(ttsVoiceId = voiceId) }
        updateState { state ->
            state.copy(
                selectedTtsVoiceId = voiceId,
                pendingTtsVoiceId = null,
                failedTtsVoicePackage = null,
                failedTtsVoicePackageDeletion = null,
                ttsPreviewingVoiceId = null,
                isTtsPreviewPlaying = false,
            )
        }

        if (fromListening) switchListenSource(ListenSource.DEVICE_VOICE)
        if (isNeural && voiceId != null) {
            prepareTtsVoice(voiceId)
        } else {
            ttsPreparationJob?.cancel()
            ttsPreparationJob = null
            updateState { state ->
                state.copy(
                    isTtsVoicePreparing = false,
                    preparingTtsVoicePackage = null,
                    ttsVoicePreparationProgress = null,
                )
            }
        }
    }

    private fun cancelTtsVoicePreparation() {
        pendingListeningVoiceId = null
        updateState { state ->
            state.copy(pendingTtsVoiceId = null, failedTtsVoicePackage = null)
        }
        val preparingPackage = currentViewState().preparingTtsVoicePackage
        ttsPreparationJob?.cancel()
        // QA-BUG-0196: the job above only waits for the download; the platform runs it.
        preparingPackage?.let { pack -> ttsController.cancelVoicePreparation(pack) }
    }

    private fun downloadNeuralVoicePackage(voicePackage: NeuralVoicePackage) {
        if (
            voicePackage == NeuralVoicePackage.SUPERTONIC &&
            !currentViewState().hasAcceptedSupertonicTerms
        ) {
            return
        }
        val neuralVoice = currentViewState().ttsVoices
            .firstOrNull { voice ->
                voice.neuralVoicePackage == voicePackage && voice.needsDownload
            }
            ?: return
        prepareTtsVoice(neuralVoice.id)
    }

    /** Shows the one-time offer of the Slovenian voice when a Slovenian book is open and artur is not installed. */
    private fun offerArturIfDue() {
        val state = currentViewState()
        if (state.arturOffer != null || arturOfferDismissed) return
        val language = bookLanguageCode(state.bookLanguage) ?: return
        val voice = arturToOffer(
            state.bookLanguage,
            state.ttsVoices,
            answered = getUserPreferenceUseCase<Boolean>(PreferencesKey.VoiceOfferAnswered(language)) == true,
        ) ?: return
        updateState { it.copy(arturOffer = ArturOffer(voice.downloadSizeBytes?.toNetworkMegabytes())) }
    }

    /** Set when the sheet was closed without an answer: it stays away until the book is opened again. */
    private var arturOfferDismissed = false

    private fun answerArturOffer(answer: ArturOfferAnswer) {
        if (!answer.endsOffer()) arturOfferDismissed = true
        val download = answer == ArturOfferAnswer.Download
        val language = bookLanguageCode(currentViewState().bookLanguage) ?: return
        // A button ends the offer for this language for good; a scrim tap or back press only closes the sheet.
        if (answer.endsOffer()) saveUserPreferenceUseCase(PreferencesKey.VoiceOfferAnswered(language), true)
        // The Voices sheet shows the progress and asks about mobile data, so a download opens it.
        updateState { it.copy(arturOffer = null, listenPanel = if (download) it.listenPanel.voice() else it.listenPanel) }
        if (download) downloadNeuralVoicePackage(NeuralVoicePackage.PIPER_SL_ARTUR)
    }

    private fun updateNeuralVoicePackage(voicePackage: NeuralVoicePackage) {
        val voiceId = currentViewState().ttsVoices
            .firstOrNull { voice -> voice.neuralVoicePackage == voicePackage }
            ?.id
            ?: return
        prepareTtsVoice(voiceId, updateToLatest = true)
    }

    private fun acceptSupertonicTermsAndDownload() {
        supertonicTermsStore.acceptCurrentTerms()
        updateState { state -> state.copy(hasAcceptedSupertonicTerms = true) }
        downloadNeuralVoicePackage(NeuralVoicePackage.SUPERTONIC)
    }

    private fun retryTtsVoicePreparation(voicePackage: NeuralVoicePackage) {
        val voiceId = currentViewState().ttsVoices
            .firstOrNull { voice -> voice.neuralVoicePackage == voicePackage }
            ?.id
            ?: return
        // Whether the voice is selected once it arrives is pendingTtsVoiceId's business, as
        // for any other download; retrying does not have an opinion of its own (TTS-F19).
        prepareTtsVoice(voiceId)
    }

    /** The download waiting for the mobile data answer (QA-BUG-0195). */
    private var mobileDataRequest: Pair<String, Boolean>? = null

    private fun confirmMobileDataDownload() {
        currentViewState().pendingMobileDataChapterDownload?.let { ask ->
            updateState { state -> state.copy(pendingMobileDataChapterDownload = null) }
            // "Download now" holds for this kind of download until the app closes (QA-BUG-0343).
            rememberMobileDataAnswer(ask)
            when (ask) {
                ChapterDownloadAsk.CHAPTER -> downloadPreparedChapter(mobileDataAccepted = true)
                ChapterDownloadAsk.DROPBOX_BOOK -> downloadDropboxAudio(mobileDataAccepted = true)
            }
            return
        }
        val (voiceId, updateToLatest) = mobileDataRequest ?: return
        mobileDataRequest = null
        updateState { state -> state.copy(pendingMobileDataPack = null) }
        prepareTtsVoice(voiceId, updateToLatest, mobileDataAccepted = true)
    }

    private fun declineMobileDataDownload() {
        mobileDataRequest = null
        updateState { state -> state.copy(pendingMobileDataPack = null, pendingMobileDataChapterDownload = null, pendingTtsVoiceId = null) }
    }

    private fun prepareTtsVoice(
        voiceId: String,
        updateToLatest: Boolean = false,
        mobileDataAccepted: Boolean = false,
    ) {
        val voicePackage = voiceId.neuralVoicePackage() ?: return
        if (
            voicePackage == NeuralVoicePackage.SUPERTONIC &&
            !currentViewState().hasAcceptedSupertonicTerms
        ) {
            return
        }
        val activePackage = currentViewState().preparingTtsVoicePackage
        if (currentViewState().isTtsVoicePreparing && activePackage != voicePackage) {
            return
        }
        val downloads = updateToLatest ||
            currentViewState().ttsVoices.firstOrNull { voice -> voice.id == voiceId }?.needsDownload == true
        if (
            downloads && !currentViewState().isTtsVoicePreparing &&
            voicePackDownloadStart(ttsController.isMeteredConnection(), mobileDataAccepted) ==
            VoicePackDownloadStart.ASK_ABOUT_MOBILE_DATA
        ) {
            mobileDataRequest = voiceId to updateToLatest
            updateState { state -> state.copy(pendingMobileDataPack = voicePackage) }
            return
        }
        ttsPreparationJob?.cancel()
        val initialProgress = currentViewState().ttsVoices
            .firstOrNull { voice -> voice.id == voiceId }
            ?.let { voice ->
                if (voice.needsDownload || updateToLatest) {
                    TtsPreparationProgress.Downloading(
                        downloadedBytes = 0L,
                        totalBytes = voice.downloadSizeBytes,
                    )
                } else {
                    TtsPreparationProgress.Finalizing
                }
            }
            ?: TtsPreparationProgress.Finalizing
        val preparationJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val runningJob = currentCoroutineContext()[Job]
            updateState { state ->
                state.copy(
                    isTtsVoicePreparing = true,
                    preparingTtsVoicePackage = voicePackage,
                    ttsVoicePreparationProgress = initialProgress,
                    failedTtsVoicePackage = null,
                )
            }
            // Cancelled until something else happens: the notification's Cancel, the
            // sheet's Cancel and a delete of the pack all cancel this job, and a cancelled
            // job never reaches the assignment below (TTS-F19).
            var end = TtsVoicePreparationEnd.Cancelled
            try {
                val isPrepared = ttsController.prepareVoice(voiceId, updateToLatest) { progress ->
                    updateState { state ->
                        state.copy(ttsVoicePreparationProgress = progress)
                    }
                }
                end = ttsVoicePreparationEnd(isPrepared, ttsController.voiceLoadRefusal(voiceId))
                if (isPrepared) {
                    val refreshedVoices = ttsController.availableVoices()
                    updateState { state ->
                        state.copy(
                            ttsVoices = refreshedVoices,
                            failedTtsVoicePackage = null,
                        )
                    }
                }
            } finally {
                ttsPreparationSlot.endIfCurrent(runningJob) {
                    // A failure the user's own cancellation caused is a cancellation: a
                    // delete of a downloading pack made the card show a failed download.
                    val resolvedEnd = if (runningJob?.isCancelled == true) {
                        TtsVoicePreparationEnd.Cancelled
                    } else {
                        end
                    }
                    applyTtsVoicePreparationEnd(resolvedEnd, voicePackage)
                }
            }
        }
        ttsPreparationJob = preparationJob
        preparationJob.start()
    }

    /**
     * The sheet after a preparation ends: no progress, and whatever
     * [resolveTtsVoicePreparationEnd] says about the voice that was waiting for it.
     *
     * A user-cancelled download reports no outcome, which is what the sheet's own Cancel
     * reports: the notification's Cancel now does the same thing, not a different thing.
     */
    private fun applyTtsVoicePreparationEnd(
        end: TtsVoicePreparationEnd,
        voicePackage: NeuralVoicePackage,
    ) {
        val decision = resolveTtsVoicePreparationEnd(end, currentViewState().pendingTtsVoiceId)
        updateState { state ->
            state.copy(
                isTtsVoicePreparing = false,
                preparingTtsVoicePackage = null,
                ttsVoicePreparationProgress = null,
                pendingTtsVoiceId = if (decision.clearPendingSelection) {
                    null
                } else {
                    state.pendingTtsVoiceId
                },
                failedTtsVoicePackage = if (decision.showFailedPackage) voicePackage else null,
                ttsPreviewingVoiceId = if (decision.showFailedPackage) {
                    null
                } else {
                    state.ttsPreviewingVoiceId
                },
                isTtsPreviewPlaying = if (decision.showFailedPackage) {
                    false
                } else {
                    state.isTtsPreviewPlaying
                },
            )
        }
        val listeningVoiceId = pendingListeningVoiceId
        if (decision.clearPendingSelection || decision.selectVoiceId != null) pendingListeningVoiceId = null
        decision.selectVoiceId?.let { voiceId ->
            selectTtsVoice(voiceId, fromListening = voiceId == listeningVoiceId)
        }
    }

    private fun deleteNeuralVoicePackage(voicePackage: NeuralVoicePackage) {
        // RA-46: left in the slot so its end runs as a cancellation and the card leaves "preparing".
        val preparationJob = ttsPreparationJob
        viewModelScope.launch {
            ttsController.cancelVoicePreparation(voicePackage)
            preparationJob?.cancelAndJoin()
            updateState { state ->
                state.copy(
                    deletingTtsVoicePackage = voicePackage,
                    pendingTtsVoiceId = null,
                    // A delete the user asked for is not a failed download, even if the
                    // install it cancelled reported one first (run 4's leftover card).
                    failedTtsVoicePackage = null,
                    failedTtsVoicePackageDeletion = null,
                )
            }
            try {
                val deleted = ttsController.deleteNeuralVoicePackage(voicePackage)
                val refreshedVoices = ttsController.availableVoices()
                val packageStillDownloaded = refreshedVoices.any { voice ->
                    voice.neuralVoicePackage == voicePackage && !voice.needsDownload
                }
                if (deleted || !packageStillDownloaded) {
                    val selectedVoice = refreshedVoices.firstOrNull { voice ->
                        voice.id == currentViewState().selectedTtsVoiceId
                    }
                    val selectedVoiceWasDeleted =
                        selectedVoice?.neuralVoicePackage == voicePackage ||
                                currentViewState().selectedTtsVoiceId.neuralVoicePackage() ==
                                voicePackage
                    if (selectedVoiceWasDeleted) {
                        ttsController.selectVoice(null)
                        updatePublicationState { publicationState ->
                            publicationState.copy(
                                settings = publicationState.settings.copy(ttsVoiceId = null),
                            )
                        }
                        saveReaderSettingsUpdate { settings ->
                            settings.copy(ttsVoiceId = null)
                        }
                    }
                    updateState { state ->
                        state.copy(
                            ttsVoices = refreshedVoices,
                            selectedTtsVoiceId = if (selectedVoiceWasDeleted) {
                                null
                            } else {
                                state.selectedTtsVoiceId
                            },
                            isTtsVoicePreparing = false,
                            preparingTtsVoicePackage = null,
                            ttsVoicePreparationProgress = null,
                            failedTtsVoicePackage = null,
                            ttsPreviewingVoiceId = null,
                            isTtsPreviewPlaying = false,
                        )
                    }
                } else {
                    updateState { state ->
                        state.copy(failedTtsVoicePackageDeletion = voicePackage)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                analytics.logException(error, DiagnosticContext(screen = "reader", operation = "delete_voice_package", outcome = "failed"))
                updateState { state ->
                    state.copy(failedTtsVoicePackageDeletion = voicePackage)
                }
            } finally {
                updateState { state -> state.copy(deletingTtsVoicePackage = null) }
            }
        }
    }

    private fun openVoiceSettings() {
        updateState { state -> state.openingListenPanel(state.listenPanel.voice()) }
    }

    private fun closeVoiceSettings() {
        stopTtsPreview()
        updateState { state -> state.copy(listenPanel = state.listenPanel.back()) }
    }

    private fun setTtsRate(rate: Float) {
        stopTtsPreview()
        ttsController.setRate(rate)
        updatePublicationState { publicationState ->
            publicationState.copy(
                settings = publicationState.settings.copy(ttsRate = rate),
            )
        }
        launchReaderSettingsUpdate(SettingChanged(SettingScope.Tts, "tts_rate", newValue = rate.toString())) { settings ->
            settings.copy(ttsRate = rate)
        }
    }

    private fun setTtsPitch(pitch: Float) {
        stopTtsPreview()
        ttsController.setPitch(pitch)
        updatePublicationState { publicationState ->
            publicationState.copy(
                settings = publicationState.settings.copy(ttsPitch = pitch),
            )
        }
        launchReaderSettingsUpdate(SettingChanged(SettingScope.Tts, "tts_pitch", newValue = pitch.toString())) { settings ->
            settings.copy(ttsPitch = pitch)
        }
    }

    private fun setTtsEnabled(enabled: Boolean) {
        analytics.logEvent(ReaderAnalyticsEvent.TtsEnabledChanged(isEnabled = enabled))
        updatePublicationState { publicationState ->
            publicationState.copy(
                settings = publicationState.settings.copy(ttsEnabled = enabled),
            )
        }
        applyTtsEnabled(enabled)
        launchReaderSettingsUpdate { settings -> settings.copy(ttsEnabled = enabled) }
    }

    private fun applyTtsEnabled(enabled: Boolean) {
        if (!enabled) {
            disableTtsSentencePlayback()
            ttsPreparationSlot.cancel()
            stopTtsPreview()
        } else {
            enableTtsSentencePlayback()
            val selectedVoice = viewState.value.ttsVoices
                .firstOrNull { voice -> voice.id == viewState.value.selectedTtsVoiceId }
            when {
                selectedVoice?.needsDownload == true -> openVoiceSettings()
                selectedVoice?.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC &&
                        !currentViewState().hasAcceptedSupertonicTerms -> openVoiceSettings()

                selectedVoice?.isNeural == true -> prepareTtsVoice(selectedVoice.id)
            }
        }
    }

    private fun enableTtsSentencePlayback() {
        ttsSentencePlaybackJob?.cancel()
        ttsSentencePlaybackJob = viewModelScope.launch {
            if (!ttsController.enableSentencePlayback()) return@launch

            syncCoordinator.startNarration(
                scope = viewModelScope,
                narrationController = ttsController,
                playFromSentence = { event ->
                    playTtsFromSentence(
                        fragmentId = event.fragmentId,
                        chapterHref = event.chapterHref,
                        onAccepted = ::enterSentenceListening,
                    )
                },
            )
            if (listeningEndsWithReader) {
                ttsController.sleepTimerKeptWhileClosed()?.let { sleepAtChapterEnd(isNew = false) }
            }
        }
    }

    private fun disableTtsSentencePlayback() {
        cancelPlaybackRestart()
        ttsSentencePlaybackJob?.cancel()
        ttsSentencePlaybackJob = null
        syncCoordinator.stopNarration()
        ttsController.disableSentencePlayback()
    }

    private fun playTtsFromSentence(fragmentId: String, chapterHref: String?, onAccepted: (String) -> Unit = {}) {
        val selectedVoice = viewState.value.ttsVoices
            .firstOrNull { voice -> voice.id == viewState.value.selectedTtsVoiceId }
        if (selectedVoice?.needsDownload == true) {
            openVoiceSettings()
            return
        }
        if (
            selectedVoice?.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC &&
            !currentViewState().hasAcceptedSupertonicTerms
        ) {
            openVoiceSettings()
            return
        }

        ttsController.playFromSentence(fragmentId, chapterHref, onAccepted)
    }

    // Only a sentence tap that opened the dock needs to give it back on a failed start.
    private var sentenceListeningAttempt: String? = null

    private fun enterSentenceListening(correlationId: String) {
        if (hiddenListen || !isReaderVisible || activeNarrationController !== ttsController) return
        cancelPlaybackRestart()
        if (sentenceListeningAttempt != null || !viewState.value.isListening) {
            sentenceListeningAttempt = correlationId
            updateState { it.copy(isListening = true) }
        }
    }

    private fun updateSentenceListening(operation: TtsPlaybackOperation) {
        if (operation.correlationId != sentenceListeningAttempt || operation is TtsPlaybackOperation.Attempted) return
        sentenceListeningAttempt = null
        if (operation !is TtsPlaybackOperation.Succeeded) updateState { it.copy(isListening = false) }
    }

    private fun enterListening() {
        cancelPlaybackRestart()
        sentenceListeningAttempt = null
        updateState { it.copy(isListening = true) }
    }

    private fun previewTtsVoice(voiceId: String?, text: String) {
        val isNeural = viewState.value.ttsVoices
            .firstOrNull { voice -> voice.id == voiceId }
            ?.isNeural == true
        analytics.logEvent(
            ReaderAnalyticsEvent.TtsVoicePreviewed(
                bookUuid = bookUuid,
                voiceId = voiceId ?: TTS_SYSTEM_VOICE_KEY,
                isNeural = isNeural,
            ),
        )
        val voice = viewState.value.ttsVoices.firstOrNull { candidate ->
            candidate.id == voiceId
        }
        if (voice?.needsDownload == true) return
        if (
            voice?.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC &&
            !currentViewState().hasAcceptedSupertonicTerms
        ) {
            return
        }
        startTtsPreview(voiceId, text)
    }

    private fun startTtsPreview(voiceId: String?, text: String) {
        val previewKey = voiceId ?: TTS_SYSTEM_VOICE_KEY
        latestTtsPreviewKey = previewKey
        updateState { state ->
            state.copy(
                ttsPreviewingVoiceId = previewKey,
                isTtsPreviewPlaying = false,
            )
        }
        ttsController.previewVoice(voiceId, text)
    }

    private fun stopTtsPreview() {
        latestTtsPreviewKey = null
        updateState { state ->
            state.copy(
                ttsPreviewingVoiceId = null,
                isTtsPreviewPlaying = false,
            )
        }
        ttsController.stopPreview()
    }

    private fun observeTtsSentenceProgress() {
        val progress = ReaderTtsSentenceProgress(
            showSentenceNumber = { number ->
                updateState { state -> state.copy(ttsSentenceNumber = number) }
            },
            clearSentenceHighlight = { bookController.clearSentenceHighlight() },
            sentenceNumber = ttsController::sentenceNumber,
        )
        ttsController.currentSentence
            .onEach { sentence ->
                if (sentence != null) {
                    ttsCurrentSentence = sentence
                    updateState { state ->
                        if (state.listenSource == ListenSource.DEVICE_VOICE && state.listenPanel == ListenPanelState.Listen) {
                            state.copy(listeningPreview = state.listeningPreview.copy(voiceExcerpt = listeningExcerpt(sentence.text)))
                        } else state
                    }
                    noteReadAloudProgress()
                }
                progress.onCurrentSentence(sentence)
            }
            .launchIn(viewModelScope)
        ttsController.playingPreparedVoiceId
            .onEach { voiceId -> updateState { state -> state.copy(playingPreparedVoiceId = voiceId) } }
            .launchIn(viewModelScope)
        ttsController.preparedReadLive
            .onEach { live -> updateState { state -> state.copy(preparedReadLive = live) } }
            .launchIn(viewModelScope)
        ttsController.sentenceCount
            .onEach { count -> updateState { state -> state.copy(ttsSentenceCount = count) } }
            .launchIn(viewModelScope)
        ttsController.finishedSentences
            .onEach { finished -> recapCapture?.onSentenceFinished(finished) }
            .launchIn(viewModelScope)
        ttsController.isFollowingVoice
            .onEach { following -> updateState { state -> state.copy(isAwayFromVoice = !following) } }
            .launchIn(viewModelScope)
        // RA-11: reopened while read aloud went on after the reader closed: show its player.
        // shortcut: a narrated book reopens on its narration source; switch to the voice by hand.
        if (ttsController.isReadingThisBook() && !viewState.value.isReadAloud) {
            updateState { state -> state.copy(isListening = true) }
        }
    }

    /** Forwards the preparation state and the prepared audio of the chapter on screen. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeChapterPreparation() {
        updateState { state ->
            state.copy(
                canPrepareChapters = ttsController.canPrepareChapters,
                preparationDeviceName = ttsController.preparationDeviceName,
            )
        }
        ttsController.preparationPause
            .onEach { pause -> updateState { state -> state.copy(preparationPause = pause) } }
            .launchIn(viewModelScope)
        ttsController.chapterPreparation
            .onEach { preparation -> updateState { state -> state.copy(chapterPreparation = preparation) } }
            .launchIn(viewModelScope)
        // RA-50: where a shared file's Contents anchors start, so the header and Previous and Next
        // chapter find the entry the page is in.
        tocAnchorStartsReads(
            bookController.currentLocator,
            viewState.map { state -> state.currentSettings },
            viewState.map { state -> state.tableOfContents },
            ::readTocAnchorStarts,
        )
            .onEach { (href, anchors) -> updateState { state -> state.copy(tocAnchorStarts = keptAnchorStarts(state.tocAnchorStarts, href, anchors)) } }
            .launchIn(viewModelScope)
        bookController.currentLocator
            .map { locator -> locator.href }
            .distinctUntilChanged()
            .flatMapLatest { href -> ttsController.preparedChapterAudio(href) }
            .onEach { audio -> updateState { state -> state.copy(preparedChapterAudio = audio) } }
            .launchIn(viewModelScope)
        // QA-BUG-3046: the Listening panel's state and the page, one line per change, so a sheet that stays open can be traced.
        // Debug builds only: a release build starts neither collector.
        if (com.retro99.reader.ui.tts.TtsTrace.enabled) {
            viewState.map { state -> state.listenPanel }.distinctUntilChanged()
                .onEach { panel -> com.retro99.reader.ui.tts.TtsTrace.log("ui.sheet.state", "panel" to panel) }
                .launchIn(viewModelScope)
            bookController.currentLocator.map { locator -> locator.href }.distinctUntilChanged()
                .onEach { href -> com.retro99.reader.ui.tts.TtsTrace.log("ui.page.chapter", "href" to href) }
                .launchIn(viewModelScope)
        }
        // Counted while the Listening sheet is open, and again for each chapter the reader
        // moves to; a closed sheet reads nothing.
        combine(
            bookController.currentLocator.map { locator -> locator.href }.distinctUntilChanged(),
            viewState.map { state -> state.isListenSheetVisible }.distinctUntilChanged(),
        ) { href, isSheetOpen -> href.takeIf { isSheetOpen } }
            .flatMapLatest { href ->
                if (href == null) emptyFlow() else ttsController.preparedChapterText(href)
            }
            .onEach { text -> updateState { state -> state.copy(preparedChapterText = text) } }
            .launchIn(viewModelScope)
        ttsController.preparedChapterMeasured
            .onEach { measured -> updateState { state -> state.copy(preparedChapterMeasured = measured) } }
            .launchIn(viewModelScope)
        // The whole book's audio state, for the Contents list. Keyed on the contents
        // themselves, so it is read once per book rather than per chapter the reader moves
        // to, and not at all for a book with no contents.
        viewState
            .map { state -> state.tableOfContents.map { item -> item.href } }
            .distinctUntilChanged()
            .flatMapLatest { hrefs ->
                if (hrefs.isEmpty()) emptyFlow() else ttsController.preparedChapterStatuses(hrefs)
            }
            .onEach { statuses -> updateState { state -> state.copy(preparedChapterStatuses = statuses) } }
            .launchIn(viewModelScope)
        // What the Contents card would queue. Only while Contents is on screen: deciding
        // it reads chapter files, and nothing else asks the question. It is recomputed when
        // the prepared chapters or the queue change, because both change what is left.
        combine(
            viewState.map { state -> state.isContentsVisible }.distinctUntilChanged(),
            viewState.map { state -> state.preparedChapterStatuses }.distinctUntilChanged(),
            viewState.map { state -> state.chapterAudioQueue.map { entry -> entry.jobId } }
                .distinctUntilChanged(),
            bookController.currentLocator.map { locator -> locator.href }.distinctUntilChanged(),
        ) { isVisible, _, _, _ -> isVisible }
            .onEach { isVisible -> if (isVisible) refreshPrepareAhead() }
            .launchIn(viewModelScope)
        ttsController.isPreparedChapterVoiceSlow
            .onEach { isSlow -> updateState { state -> state.copy(isPreparedChapterVoiceSlow = isSlow) } }
            .launchIn(viewModelScope)
        ttsController.isLiveFallingBehind
            .distinctUntilChanged()
            .onEach { behind -> updateState { state -> state.copy(isLiveFallingBehind = behind) } }
            .launchIn(viewModelScope)
        viewState
            .map { state -> state.isListenSheetVisible && state.listenSource == ListenSource.DEVICE_VOICE }
            .distinctUntilChanged()
            .flatMapLatest { visible ->
                if (visible) ttsController.chapterPreparationOffer else flowOf(null)
            }
            .onEach { offer -> updateState { state -> state.copy(chapterPreparationOffer = offer) } }
            .launchIn(viewModelScope)
        ttsController.preparationOfferChapter
            .onEach { revision ->
                updateState { state ->
                    state.copy(
                        chapterPreparationFeedback = state.chapterPreparationFeedback
                            ?.takeIf { it.offer.chapterRevision == revision },
                        offeredPreparationRequest = state.offeredPreparationRequest
                            ?.takeIf { it.chapterRevision == revision },
                    )
                }
            }
            .launchIn(viewModelScope)
        ttsController.queuedChapterBlockedByStorage
            .onEach { block -> updateState { state -> state.copy(queuedChapterBlockedByStorage = block) } }
            .launchIn(viewModelScope)
        ttsController.areNotificationsAllowed
            .onEach { allowed -> updateState { state -> state.copy(areNotificationsAllowed = allowed) } }
            .launchIn(viewModelScope)
        // The running chapter's place in the contents, for "Preparing chapter 4". The job
        // knows an href; only the book's contents can turn that into a number.
        ttsController.chapterPreparation
            .map { preparation -> (preparation as? TtsChapterPreparationState.Running)?.let { it.bookId to it.chapterHref } }
            .distinctUntilChanged()
            .onEach { run ->
                updateState { state ->
                    // RA-45: another book's run has no place in this book's contents.
                    val href = run?.takeIf { (bookId, _) -> sameBook(bookId, state.bookUuid) }?.second
                    state.copy(preparingChapterNumber = href?.let { running -> state.chapterNumberOf(running) })
                }
            }
            .launchIn(viewModelScope)
        bookController.currentLocator
            .map { locator -> locator.href }
            .distinctUntilChanged()
            .flatMapLatest { href -> ttsController.preparedChapterCloud(href) }
            .onEach { cloud -> updateState { state -> state.copy(preparedChapterCloud = cloud) } }
            .launchIn(viewModelScope)
        ttsController.dropboxSheet()
            .onEach { sheet -> updateState { state -> state.copy(dropboxSheet = sheet) } }
            .launchIn(viewModelScope)
        // Where this chapter stands with the queue, which is what turns Prepare into Add to
        // queue and the row into "In the queue".
        bookController.currentLocator
            .map { locator -> locator.href }
            .distinctUntilChanged()
            .flatMapLatest { href -> ttsController.preparedChapterQueue(href) }
            .onEach { queue -> updateState { state -> state.copy(preparedChapterQueue = queue) } }
            .launchIn(viewModelScope)
        // The whole queue. Each row's book is named from this book's contents where it
        // belongs to this book, and left unnamed where it does not: the reader has one
        // book open and will not guess at another's title.
        ttsController.chapterAudioQueue
            .onEach { queue -> updateState { state -> state.copy(chapterAudioQueue = queue) } }
            .launchIn(viewModelScope)
    }

    private fun answerChapterPreparationOffer(intent: ReaderIntent.AnswerChapterPreparationOffer) {
        val state = viewState.value
        if (state.visibleChapterPreparationOffer != intent.offer || !ttsController.answerChapterPreparationOffer(intent.offer)) return
        updateState { it.copy(chapterPreparationOffer = null) }
        if (intent.prepare) prepareOfferedChapter(intent.offer)
    }

    private fun retryOfferedChapterPreparation(offer: ChapterPreparationOffer) {
        val state = viewState.value
        val feedback = state.visibleChapterPreparationFeedback ?: return
        if (feedback.offer != offer || !feedback.canRetry(state.chapterAudioQueue.size) ||
            !ttsController.isChapterPreparationOfferCurrent(offer) || offeredChapterPreparationJob?.isActive == true
        ) return
        val storageBlockedJobId = state.queuedChapterBlockedByStorage
            ?.takeIf { it.chapterHref == offer.nextHref }
            ?.jobId
        updateState { it.copy(chapterPreparationFeedback = null) }
        prepareOfferedChapter(offer, storageBlockedJobId)
    }

    private fun prepareOfferedChapter(offer: ChapterPreparationOffer, storageBlockedJobId: String? = null) {
        offeredChapterPreparationJob?.cancel()
        offeredChapterPreparationJob = viewModelScope.launch {
            val result = ttsController.prepareOfferedChapter(offer, preparationTitle(offer.nextHref), storageBlockedJobId)
                ?: return@launch
            if (!ttsController.isChapterPreparationOfferCurrent(offer)) return@launch
            updateState { state ->
                state.copy(
                    chapterPreparationFeedback = result.offerFeedback(offer),
                    offeredPreparationRequest = if (result == TtsChapterPreparationRequest.QUEUED ||
                        result == TtsChapterPreparationRequest.ALREADY_QUEUED
                    ) offer else state.offeredPreparationRequest,
                )
            }
        }
    }

    private fun preparationTitle(chapterHref: String): String? = viewState.value.tableOfContents
        .firstOrNull { item -> normaliseTocHref(item.href) == normaliseTocHref(chapterHref) }
        ?.title

    private fun prepareChapter() {
        viewModelScope.launch {
            val chapterHref = bookController.currentLocator.first().href
            val request = ttsController.prepareChapter(chapterHref, preparationTitle(chapterHref))
            when (preparedChapterPressOutcome(request)) {
                PreparedChapterPressOutcome.OPEN_VOICES -> openVoiceSettings()
                PreparedChapterPressOutcome.SHOW_FAILURE ->
                    updateState { state -> state.copy(showTtsPlaybackFailed = true) }
                PreparedChapterPressOutcome.NONE -> Unit
            }
        }
    }

    private fun exportChapterAudio(href: String, title: String) {
        val encoder = chapterAudioEncoder ?: return
        val state = currentViewState()
        if (!canExportChapterAudio(state.isTtsReadAloud, state.bookKind)) return
        val voice = if (state.selectedTtsVoiceId == null) {
            getKoin().get<TtsSynthesizer>().defaultVoice()
        } else {
            state.ttsVoices.firstOrNull { it.id == state.selectedTtsVoiceId }
        }
        if (voice?.isChapterExportVoice(state.hasAcceptedSupertonicTerms) != true) {
            openVoiceSettings()
            return
        }
        val settings = state.publicationState?.settings ?: return
        val started = ChapterAudioExportState.Rendering(title, exportVoiceLabel(voice.displayName()))
        updateState { it.copy(chapterAudioExport = started) }
        chapterAudioExportJobs.start { run ->
            try {
                val sentences = checkNotNull(ttsController.chapterSentenceTexts(href)) { "Chapter text is unavailable" }
                val generator = getKoin().get<TtsAudioGenerator>()
                val cache = getKoin().get<TtsCacheDirectory>()
                val file = renderChapterAudioExport(cache.path, title, encoder, keep = chapterExportSaveGuard.savingFiles) { wav ->
                    generator.writeChapterExportWav(
                        sentences, voice, settings.ttsRate, settings.ttsPitch, state.bookLanguage, wav,
                    ) { completed, total ->
                        // Only the newest export reports: a cancelled one may still be unwinding.
                        chapterAudioExportJobs.progress(run, completed, total)
                        if (chapterAudioExportJobs.isLatest(run)) updateState {
                            if (it.chapterAudioExport is ChapterAudioExportState.Rendering) {
                                it.copy(chapterAudioExport = started.copy(completed = completed, total = total))
                            } else it
                        }
                    }
                }
                if (chapterAudioExportJobs.isLatest(run)) {
                    updateState { it.copy(chapterAudioExport = ChapterAudioExportState.Ready(title, file)) }
                } else {
                    // Closed just as it finished: nobody will save it.
                    withContext(Dispatchers.Default) { discardChapterAudioExport(file) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                Logger.w(error, tag = "ChapterAudioExport") { "Could not export chapter audio" }
                if (chapterAudioExportJobs.isLatest(run)) updateState { it.copy(chapterAudioExport = ChapterAudioExportState.Failed) }
            }
        }
    }

    /** Close: a running export stops; a finished one is deleted, saved or not. */
    private fun closeChapterAudioExport() {
        chapterAudioExportJobs.cancel()
        val finished = (currentViewState().chapterAudioExport as? ChapterAudioExportState.Ready)?.file
        updateState { it.copy(chapterAudioExport = null) }
        // A copy still reading the file ends first: its onFinished deletes it then.
        if (finished != null && chapterExportSaveGuard.close(finished)) {
            viewModelScope.launch(Dispatchers.Default) { discardChapterAudioExport(finished) }
        }
    }

    /**
     * The system's save dialog copies the file after the person picks a place, and can be cancelled: the
     * export stays Ready, with its file, until Close.
     */
    private fun saveChapterAudioExport() {
        val export = currentViewState().chapterAudioExport as? ChapterAudioExportState.Ready ?: return
        if (export.saving) return
        val id = chapterExportSaveGuard.beginSave(export.file) ?: return
        try {
            updateState { it.copy(chapterAudioExport = export.copy(saving = true, saved = false, saveFailed = false)) }
            fileSharer.saveFileAs(export.file.name, export.file.toString(), "audio/mp4", export.title) { saved ->
                // The sharer may call from its copy thread.
                viewModelScope.launch { chapterExportSaveFinished(id, export.file, saved) }
            }
        } catch (error: Exception) {
            Logger.w(error, tag = "ChapterAudioExport") { "Could not open system file picker" }
            // The picker never opened: the export stays Ready and can be saved again (and Close still deletes it).
            chapterExportSaveGuard.finishSave(id)?.let { viewModelScope.launch(Dispatchers.Default) { discardChapterAudioExport(it) } }
            updateState { it.copy(chapterAudioExport = export.copy(saving = false, saved = false, saveFailed = true)) }
        }
    }

    private fun chapterExportSaveFinished(saveId: Int, file: Path, saved: Boolean) {
        // A callback of a save that already ended (or of an older one) must not touch a newer save's state.
        if (!chapterExportSaveGuard.isActive(saveId)) return
        // Close was pressed during the copy: the file waited for this moment.
        chapterExportSaveGuard.finishSave(saveId)?.let { viewModelScope.launch(Dispatchers.Default) { discardChapterAudioExport(it) } }
        updateState {
            val export = it.chapterAudioExport as? ChapterAudioExportState.Ready
            if (export?.file == file) it.copy(chapterAudioExport = export.copy(saving = false, saved = saved)) else it
        }
    }

    private fun continueChapterPreparation() {
        viewModelScope.launch {
            val chapterHref = bookController.currentLocator.first().href
            val chapterTitle = viewState.value.tableOfContents
                .firstOrNull { item -> normaliseTocHref(item.href) == normaliseTocHref(chapterHref) }
                ?.title
            when (preparedChapterPressOutcome(ttsController.continueChapterPreparation(chapterHref, chapterTitle))) {
                PreparedChapterPressOutcome.OPEN_VOICES -> openVoiceSettings()
                PreparedChapterPressOutcome.SHOW_FAILURE ->
                    updateState { state -> state.copy(showTtsPlaybackFailed = true) }
                PreparedChapterPressOutcome.NONE -> Unit
            }
        }
    }

    /**
     * The Contents card's "Prepare next 3". Each chapter is asked for in reading order, so
     * the queue's own order is the book's order; the queue refuses a duplicate or a full
     * queue by itself, and a chapter it cannot read was already left out of [hrefs].
     *
     * A refusal that needs the user — no usable voice, notifications denied — is shown once
     * for the first chapter rather than three times over.
     */
    private fun prepareNextChapters(hrefs: List<String>) {
        viewModelScope.launch {
            var outcomeShown = false
            hrefs.forEach { href ->
                val title = viewState.value.tableOfContents
                    .firstOrNull { item -> normaliseTocHref(item.href) == normaliseTocHref(href) }
                    ?.title
                val request = ttsController.prepareChapter(href, title)
                if (!outcomeShown) {
                    when (preparedChapterPressOutcome(request)) {
                        PreparedChapterPressOutcome.OPEN_VOICES -> {
                            openVoiceSettings()
                            outcomeShown = true
                        }
                        PreparedChapterPressOutcome.SHOW_FAILURE -> {
                            updateState { state -> state.copy(showTtsPlaybackFailed = true) }
                            outcomeShown = true
                        }
                        PreparedChapterPressOutcome.NONE -> Unit
                    }
                }
            }
            refreshPrepareAhead()
        }
    }

    /**
     * What "Prepare next 3" would queue now. Recomputed when Contents opens and whenever
     * the prepared chapters or the queue change, because both change what is left to offer.
     *
     * Reading the bytes of every chapter of the book to find the unreadable ones would be
     * wasteful, so only the forward chapters the choice could reach are asked about
     * ([PREPARE_AHEAD_TRUST_WINDOW]).
     */
    private suspend fun refreshPrepareAhead() {
        val state = viewState.value
        if (state.isReadAloud) {
            updateState { current -> current.copy(prepareNextHrefs = emptyList()) }
            return
        }
        val readingOrder = ttsController.chapterReadingOrder()
        if (readingOrder.isEmpty()) {
            updateState { current -> current.copy(prepareNextHrefs = emptyList()) }
            return
        }
        val currentHref = bookController.currentLocator.first().href
        val ready = state.preparedChapterStatuses
            .filterValues { status -> status is PreparedChapterStatus.Ready }
            .keys
        val queued = state.prepareAheadQueuedHrefs()
        // The window is taken before the bytes are read: these are the chapters the choice
        // could reach if every one of them turned out to be readable.
        val window = chooseNextChaptersToPrepare(
            readingOrder = prepareAheadCandidates(readingOrder, ready, queued, emptySet()),
            currentHref = currentHref,
            usesRecordedNarration = false,
            limit = PREPARE_AHEAD_TRUST_WINDOW,
        )
        val unreadable = if (window.isEmpty()) emptySet() else ttsController.unpreparableChapters(window)
        val hrefs = chooseNextChaptersToPrepare(
            readingOrder = prepareAheadCandidates(readingOrder, ready, queued, unreadable),
            currentHref = currentHref,
            usesRecordedNarration = false,
        )
        updateState { current -> current.copy(prepareNextHrefs = hrefs) }
    }

    private fun deletePreparedChapter(everywhere: Boolean) {
        viewModelScope.launch {
            ttsController.deletePreparedChapter(bookController.currentLocator.first().href, everywhere)
        }
    }

    private fun downloadPreparedChapter(mobileDataAccepted: Boolean = false) {
        viewModelScope.launch {
            val asks = ttsController.downloadPreparedChapter(
                bookController.currentLocator.first().href,
                mobileDataAcceptedFor(ChapterDownloadAsk.CHAPTER, mobileDataAccepted),
            )
            if (asks) updateState { state -> state.copy(pendingMobileDataChapterDownload = ChapterDownloadAsk.CHAPTER) }
        }
    }

    private fun downloadDropboxAudio(mobileDataAccepted: Boolean = false) {
        viewModelScope.launch {
            val asks = ttsController.downloadDropboxAudio(
                bookController.currentLocator.first().href,
                mobileDataAcceptedFor(ChapterDownloadAsk.DROPBOX_BOOK, mobileDataAccepted),
            )
            if (asks) updateState { state -> state.copy(pendingMobileDataChapterDownload = ChapterDownloadAsk.DROPBOX_BOOK) }
        }
    }

    private fun setPreparedChapterReadLive(readLive: Boolean) {
        viewModelScope.launch {
            ttsController.setChapterReadLive(bookController.currentLocator.first().href, readLive)
        }
    }

    private fun prepareRestWithSavedVoice() {
        viewModelScope.launch {
            val chapterHref = bookController.currentLocator.first().href
            val chapterTitle = viewState.value.tableOfContents
                .firstOrNull { item -> normaliseTocHref(item.href) == normaliseTocHref(chapterHref) }
                ?.title
            when (preparedChapterPressOutcome(ttsController.prepareRestWithSavedVoice(chapterHref, chapterTitle))) {
                PreparedChapterPressOutcome.OPEN_VOICES -> openVoiceSettings()
                PreparedChapterPressOutcome.SHOW_FAILURE ->
                    updateState { state -> state.copy(showTtsPlaybackFailed = true) }
                PreparedChapterPressOutcome.NONE -> Unit
            }
        }
    }

    private fun prepareInChosenVoice() {
        viewModelScope.launch {
            val chapterHref = bookController.currentLocator.first().href
            when (preparedChapterPressOutcome(ttsController.prepareInChosenVoice(chapterHref))) {
                PreparedChapterPressOutcome.OPEN_VOICES -> openVoiceSettings()
                PreparedChapterPressOutcome.SHOW_FAILURE ->
                    updateState { state -> state.copy(showTtsPlaybackFailed = true) }
                PreparedChapterPressOutcome.NONE -> Unit
            }
        }
    }

    private fun allowPreparationNotifications() {
        viewModelScope.launch { ttsController.requestNotificationPermission() }
    }

    private fun observeTtsPreviewState() {
        ttsController.previewState
            .onEach { state ->
                when (state) {
                    TtsPreviewState.IDLE -> updateState { viewState ->
                        viewState.copy(
                            ttsPreviewingVoiceId = null,
                            isTtsPreviewPlaying = false,
                        )
                    }

                    TtsPreviewState.LOADING -> updateState { viewState ->
                        viewState.copy(
                            ttsPreviewingVoiceId = latestTtsPreviewKey ?: viewState.ttsPreviewingVoiceId,
                            isTtsPreviewPlaying = false,
                        )
                    }

                    TtsPreviewState.SPEAKING -> updateState { viewState ->
                        viewState.copy(
                            ttsPreviewingVoiceId = latestTtsPreviewKey ?: viewState.ttsPreviewingVoiceId,
                            isTtsPreviewPlaying = true,
                        )
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    private fun observeTtsVoicePreparationState() {
        // The holder is app-wide: drop a finished download's result before collecting, so this
        // reader does not show a failure banner for a download it never started (TTS-F18).
        getKoin().get<TtsVoicePreparationStateHolder>().clearFinishedState()
        ttsController.voicePreparationState
            .onEach { preparationState ->
                when (preparationState) {
                    TtsVoicePreparationState.Idle -> updateState { state ->
                        state.copy(
                            isTtsVoicePreparing = false,
                            preparingTtsVoicePackage = null,
                            ttsVoicePreparationProgress = null,
                        )
                    }

                    is TtsVoicePreparationState.Running -> updateState { state ->
                        state.copy(
                            isTtsVoicePreparing = true,
                            preparingTtsVoicePackage = preparationState.voicePackage,
                            ttsVoicePreparationProgress = preparationState.progress,
                            failedTtsVoicePackage = null,
                            ttsVoicePackNeededFreeBytes = null,
                        )
                    }

                    is TtsVoicePreparationState.Complete -> {
                        val refreshedVoices = ttsController.availableVoices()
                        updateState { state ->
                            state.copy(
                                ttsVoices = refreshedVoices,
                                isTtsVoicePreparing = false,
                                preparingTtsVoicePackage = null,
                                ttsVoicePreparationProgress = null,
                                failedTtsVoicePackage = null,
                            )
                        }
                    }

                    is TtsVoicePreparationState.Failed -> updateState { state ->
                        state.copy(
                            isTtsVoicePreparing = false,
                            preparingTtsVoicePackage = null,
                            ttsVoicePreparationProgress = null,
                            failedTtsVoicePackage = preparationState.voicePackage,
                            ttsVoicePackNeededFreeBytes = preparationState.neededFreeBytes,
                        )
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    /**
     * A position that reaches this device while the book is open never moves or interrupts the
     * screen: the "Kept your place" bar offers it, and reading on here stays the newer reading.
     */
    private fun observeArrivedPositions(syncAfterOpen: Boolean) {
        viewState.onEach { if (it.isInUse()) panelUsedSinceOpen = true }.launchIn(viewModelScope)
        val sync = if (syncAfterOpen) suspend {
            Logger.d(tag = "BookOpenSync") { "Reader opened with saved position; starting background sync" }
            syncNowUseCase.forBookOpen(bookUuid)
            Unit
        } else null
        observeArrivedPositionUseCase(serverId, bookUuid, afterInitialPositions = sync)
            .onEach { arrived ->
                val state = viewState.value
                val position = state.currentPosition ?: return@onEach
                val audioTimestamp = narrationSaveTime(position.href, audioTimeHref, state.currentAudioPositionMs)
                val current = createPositionDomainModel(position, audioTimestamp)
                // A place from any server that was too slow for the open's wait: newer and further on, and nothing read
                // here since the book opened, so the open reader goes there, as the open itself would have.
                if (readerArrivalMovesOpenReader(state, openedPlace, arrived, openActivity())) {
                    val restored = arrived.toUiModel()
                    openedPlace = arrived
                    restoredPositionSaveGuard.restored(restored)
                    openedAt = null // the place the move lands on is the new "as opened"
                    updatePublicationState { it.copy(position = restored) }
                    bookController.goToPosition(restored)
                    // The way back is never lost: "Moved to X / Go back" (Go back keeps the place the person had).
                    updateState { it.copy(positionSettleBar = lateMoveBar(state, current, arrived)) }
                    return@onEach
                }
                readerArrivalBar(state, current, arrived)
                    ?.let { bar ->
                        // Spec: closing without moving keeps both; only reading on here is newer reading.
                        restoredPositionSaveGuard.restored(position.copy(audioTimestampMs = audioTimestamp))
                        updateState { it.copy(positionSettleBar = bar) }
                    }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Applies one side of a conflict, whether the interactive dialog answered it or the
     * quiet bar's action did; the bar mirrors the message afterwards (spec §2).
     */
    private fun resolveConflict(useLocal: Boolean, shown: PositionSettleUi? = null) {
        val state = viewState.value
        if (state.isResolvingConflict) return
        val settle = shown != null
        val conflict = (if (shown == null) state.positionConflict?.candidates
            else shown.takeIf { state.positionConflict == null && it == state.positionSettleBar }?.candidates) ?: return
        updateState {
            it.copy(
                isResolvingConflict = true,
                conflictResolutionError = null,
                resolvingConflictSide = if (useLocal) ConflictSide.Local else ConflictSide.Remote,
            )
        }
        viewModelScope.launch {
            // The quiet bar leaves saving enabled, including when restoring the open position changes its locator.
            val conflict = if (settle) {
                observeArrivedPositionUseCase.withCurrentGeneration(conflict)
                    ?: conflict
            } else conflict
            // "The server's" is the server's place now, not the cached one the dialog showed (it may have moved since).
            val live = if (useLocal) null else getReadingProgressWithConflictUseCase.liveRemote(serverId, bookUuid)
                ?.takeIf { !it.isSameReadingPlaceAs(conflict.remotePosition) }
            val selected = if (useLocal) conflict.localPosition else live ?: conflict.remotePosition
            analytics.trackUsageOperation(
                UsageOperation.Conflict,
                if (useLocal) UsageAction.Local else UsageAction.Remote,
                "reader",
                outcome = { if (it.isOk) {
                    if (useLocal) ProductOutcome.Queued else ProductOutcome.Succeeded
                } else ProductOutcome.Failed },
            ) {
                if (useLocal) resolvePositionConflictUseCase.useLocal(conflict)
                else resolvePositionConflictUseCase.useRemote(conflict, live)
            }.onSuccess {
                if (hasRequestedClose) return@onSuccess
                if (useLocal) viewModelScope.launch {
                    syncNowUseCase(SyncRequest(
                        reason = SyncTriggerReason.READER_CHECKPOINT,
                        scope = SyncScope.Books(setOf(bookUuid)),
                        urgency = SyncUrgency.URGENT,
                    ))
                }
                // Keep the prompt up while navigating so its locator callback cannot
                // turn accepting a server snapshot into a fresh local reading write.
                val restored = selected.toUiModel()
                leaveForChosenPlace(restored, recordReturn = !settle)
                restoredPositionSaveGuard.restored(restored)
                updatePublicationState { it.copy(position = restored) }
                reportDeliberateListeningJump()
                bookController.goToPosition(restored)
                audioTimeHref = restored.href
                updateState { it.copy(
                    positionConflict = null,
                    currentAudioPositionMs = selected.audioTimestampMs ?: 0L,
                ) }
                if (viewState.value.isReadAloud) {
                    audioController.setInitialAudioPosition(selected.audioTimestampMs)
                }
                // The saved-place notice owns Undo for this jump.
                if (settle) {
                    updateState { state ->
                        state.copy(positionSettleBar = state.positionSettleBar?.copy(movedToOther = !useLocal))
                    }
                }
            }.onFailure { error ->
                error.log(analytics, DiagnosticContext(screen = "reader", operation = "resolve_position_conflict", outcome = "failed"))
                if (settle) {
                    val latest = observeArrivedPositionUseCase.latestArrival(serverId, bookUuid)
                    val state = viewState.value
                    val current = state.currentPosition?.let { position ->
                        createPositionDomainModel(position, narrationSaveTime(position.href, audioTimeHref, state.currentAudioPositionMs))
                    }
                    if (!hasRequestedClose) updateState {
                        it.copy(positionSettleBar = it.positionSettleBar?.afterFailedChoice(current, latest))
                    }
                } else {
                    val refreshed = getReadingProgressWithConflictUseCase(serverId, bookUuid)
                        .getOrElse { null }?.toUiData()?.conflict
                    updateState { it.copy(
                        conflictResolutionError = error,
                        positionConflict = refreshed ?: refreshedFromCandidates(),
                    ) }
                }
            }
            updateState { it.copy(isResolvingConflict = false) }
        }
    }

    /** Keeps the same candidates visible after a failed attempt; nothing is approved. */
    private fun refreshedFromCandidates(): PositionConflictUiModel? =
        viewState.value.positionConflict?.let { conflict ->
            PositionConflictUiModel(
                localPosition = conflict.candidates.localPosition.toUiModel(),
                remotePosition = conflict.candidates.remotePosition.toUiModel(),
                candidates = conflict.candidates,
            )
        }

    private val restoredPositionSaveGuard = RestoredPositionSaveGuard { installationDeviceIdentity.getOrCreate().id }

    private suspend fun findLinkedResume(): LinkedResumeOffer? {
        return try {
            findLinkedResumeUseCase(serverId, bookUuid)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            analytics.logException(exception, DiagnosticContext(screen = "reader", operation = "check_linked_copies", outcome = "failed"))
            null
        }
    }

    /** "Continue": move to the other copy's place, and save it as this copy's own. */
    private fun continueLinkedResume() {
        if (viewState.value.isResolvingConflict) return
        val offer = viewState.value.linkedResumeOffer ?: return
        val position = offer.translated.position
        updateState { it.copy(isResolvingConflict = true, conflictResolutionError = null) }
        viewModelScope.launch {
            val result = analytics.trackUsageOperation(
                UsageOperation.LinkedResume, UsageAction.Accept, "reader",
                outcome = { if (it.isOk) ProductOutcome.Succeeded else ProductOutcome.Failed },
            ) { resolveLinkedResumeUseCase.continueFrom(offer) }
            result.onFailure { error ->
                updateState { it.linkedResumeSaveFailed(error) }
            }
            if (result.isErr) return@launch
            if (position.audioTimestampMs != null) audioTimeHref = position.locatorHref
            updateState { state ->
                state.copy(
                    isResolvingConflict = false,
                    linkedResumeOffer = null,
                    currentAudioPositionMs = position.audioTimestampMs
                        ?: state.currentAudioPositionMs,
                )
            }
            reportDeliberateListeningJump()
            leaveForChosenPlace(position.toUiModel())
            if (position.locatorHref != null) {
                bookController.goToPosition(position.toUiModel())
            } else {
                position.totalProgression?.let { progression ->
                    bookController.goToTotalProgression(progression)
                }
            }
            if (viewState.value.isReadAloud) {
                audioController.setInitialAudioPosition(position.audioTimestampMs)
            }
        }
    }

    /** Applying a position to this copy from the positions panel moves the reader there. */
    private fun observeAppliedPositions() {
        observeAppliedPositionUseCase(serverId, bookUuid, afterMillis = nowMillis())
            .onEach { position ->
                val restored = position.toUiModel()
                leaveForChosenPlace(restored) // before the publication state takes the place
                restoredPositionSaveGuard.restored(restored)
                updatePublicationState { it.copy(position = restored) }
                if (position.audioTimestampMs != null) audioTimeHref = restored.href
                updateState { state ->
                    state.copy(
                        linkedResumeOffer = null, positionConflict = null, positionSettleBar = null,
                        currentAudioPositionMs = position.audioTimestampMs ?: state.currentAudioPositionMs,
                    )
                }
                reportDeliberateListeningJump()
                if (position.locatorHref != null) {
                    bookController.goToPosition(restored)
                } else {
                    position.totalProgression?.let { progression ->
                        bookController.goToTotalProgression(progression)
                    }
                }
                if (viewState.value.isReadAloud) {
                    audioController.setInitialAudioPosition(position.audioTimestampMs)
                }
            }
            .launchIn(viewModelScope)
    }

    private fun stayLinkedResume() {
        if (viewState.value.isResolvingConflict) return
        val offer = viewState.value.linkedResumeOffer ?: return
        updateState { state -> state.copy(linkedResumeOffer = null) }
        viewModelScope.launch {
            analytics.trackUsageOperation(
                UsageOperation.LinkedResume, UsageAction.Decline, "reader", outcome = { ProductOutcome.Succeeded },
            ) { resolveLinkedResumeUseCase.stayHere(offer) }
        }
    }

    private fun updatePosition(position: PositionUiModel) {
        // Nothing is saved until the person has answered a prompt, so an unanswered prompt
        // can't make this copy look like the latest reading.
        trackFurthestPosition(position)
        if (viewState.value.blocksPositionSave) return

        updatePublicationState { it.copy(position = position) }

        val currentState = viewState.value
        val audioTimestamp = narrationSaveTime(position.href, audioTimeHref, currentState.currentAudioPositionMs)
        // A hidden reader saves only what read aloud moved (round 5, item 1), before the guard below forgets the stored place.
        if (hiddenListen && !restoredPositionSaveGuard.movedOnSinceLastWrite(position)) return
        if (!restoredPositionSaveGuard.shouldSave(position, audioTimestamp)) return
        restoredPositionSaveGuard.wrote(position)
        Logger.d(tag = "ParrotReaderPosition") { "save: page report ${position.href} ${position.progression} total=${position.totalProgression}" }
        positionSaveCoordinator.submit(positionWrite(createPositionDomainModel(position, audioTimestamp)))
    }

    private fun PositionUiModel.toBoundaryMark() = SearchBoundaryMark(href, progression, totalProgression)

    /**
     * Remembers the furthest point reached in this book, so search never hides what has
     * already been read when the reader flips back to an earlier chapter.
     */
    private fun trackFurthestPosition(position: PositionUiModel) {
        val total = position.totalProgression ?: return
        val known = furthestReadMark?.totalProgression
        if (known != null && known >= total) return
        val mark = position.toBoundaryMark()
        furthestReadMark = mark
        saveUserPreferenceUseCase(PreferencesKey.FurthestReadPosition(serverId, bookUuid), mark)
    }

    /**
     * Spoiler boundary for this book's search: the furthest point reached, falling back to
     * the current position. Finished books and the "Hide search results ahead of my page"
     * setting being off mean no boundary — nothing is hidden.
     */
    private fun spoilerBoundary(): SearchBoundaryMark? {
        if (viewState.value.currentSettings?.hideSearchResultsAhead == false) return null
        val current = viewState.value.currentPosition?.toBoundaryMark()
        return resolveSearchBoundary(furthestReadMark, current, viewState.value.bookLength)
    }

    private fun createPositionDomainModel(
        position: PositionUiModel,
        audioTimestampMs: Long?,
    ): PositionDomainModel {
        val currentState = viewState.value
        return PositionDomainModel(
            bookUuid = bookUuid,
            serverId = serverId,
            timestamp = nowMillis(),
            createdAt = position.createdAt,
            updatedAt = now().toString(),
            locatorHref = position.href,
            locatorType = position.type,
            locatorTitle = position.title,
            locatorTarget = null,
            audioTimestampMs = audioTimestampMs,
            chapterIndex = position.chapterIndex,
            progression = position.progression,
            totalChapters = position.totalChapters,
            totalDurationMs = currentState.totalDurationMs,
            totalProgression = position.totalProgression,
            position = position.position,
            cssSelector = position.cssSelector,
            textAnchor = position.textAnchor,
        )
    }

    private fun reportPositionSaveAttempt(isRetry: Boolean, entryPoint: String) {
        val mediaType = bookType.name.lowercase()
        if (isRetry) {
            analytics.logEvent(ReaderAnalyticsEvent.ReaderPositionSaveRetryAttempted(mediaType))
            positionSaveFailureCorrelationId?.let { correlationId ->
                analytics.logBreadcrumb(
                    positionSaveDiagnosticContext(
                        stage = "retry",
                        outcome = "started",
                        entryPoint = entryPoint,
                        correlationId = correlationId,
                    ),
                )
            }
        } else if (entryPoint == "reader_close" || !positionSaveAttemptReported) {
            // Position writes may occur on every page turn. Record one representative normal
            // attempt per Reader session, plus the final close checkpoint. Every failure and
            // explicit retry remains distinct.
            if (entryPoint != "reader_close") positionSaveAttemptReported = true
            analytics.logEvent(
                ReaderAnalyticsEvent.ReaderPositionSaveAttempted(
                    mediaType = mediaType,
                    entryPoint = entryPoint,
                ),
            )
            analytics.logBreadcrumb(
                positionSaveDiagnosticContext(
                    stage = "started",
                    outcome = "started",
                    entryPoint = entryPoint,
                ),
            )
        }
    }

    private fun onPositionSaveSucceeded(
        isRetry: Boolean,
        recoveredFailure: Boolean,
        entryPoint: String,
    ) {
        routineSyncScheduler.markDirty()
        if (isRetry || recoveredFailure || entryPoint == "reader_close" || !positionSaveSuccessReported) {
            if (entryPoint != "reader_close") positionSaveSuccessReported = true
            analytics.logEvent(
                ReaderAnalyticsEvent.ReaderPositionSaveSucceeded(
                    mediaType = bookType.name.lowercase(),
                    entryPoint = entryPoint,
                    isRetry = isRetry,
                ),
            )
            analytics.logBreadcrumb(
                positionSaveDiagnosticContext(
                    stage = "terminal",
                    outcome = "succeeded",
                    entryPoint = entryPoint,
                ),
            )
            positionSaveFailureCorrelationId = null
            positionSaveFailureReported = false
            updateState { it.copy(showPositionSaveFailed = false) }
        }
    }

    private fun onPositionSaveFailed(error: AppError, isRetry: Boolean, entryPoint: String) {
        val reasonCode = positionSaveFailureReasonCode(error)
        val correlationId = positionSaveFailureCorrelationId ?: createPositionSaveCorrelationId().also {
            positionSaveFailureCorrelationId = it
        }
        analytics.logEvent(
            ReaderAnalyticsEvent.ReaderPositionSaveFailed(
                mediaType = bookType.name.lowercase(),
                reasonCode = reasonCode,
                isRetry = isRetry,
                entryPoint = entryPoint,
            ),
        )
        val context = positionSaveDiagnosticContext(
            stage = if (isRetry) "retry" else "persist",
            outcome = "failed",
            reasonCode = reasonCode,
            entryPoint = entryPoint,
            correlationId = correlationId,
        )
        if (error.shouldReportException && !positionSaveFailureReported) {
            error.log(analytics, context)
            positionSaveFailureReported = true
        } else if (!error.shouldReportException || isRetry) {
            // Retries are user-initiated and bounded; retain their terminal outcome without
            // creating a second non-fatal for the same unresolved failure episode.
            analytics.logBreadcrumb(context)
        }
        updateState { it.copy(showPositionSaveFailed = true) }
    }

    private fun onPositionSaveCancelled(isRetry: Boolean, entryPoint: String) {
        if (!isRetry) return
        analytics.logEvent(ReaderAnalyticsEvent.ReaderPositionSaveRetryCancelled(bookType.name.lowercase()))
        positionSaveFailureCorrelationId?.let { correlationId ->
            analytics.logBreadcrumb(
                positionSaveDiagnosticContext(
                    stage = "terminal",
                    outcome = "cancelled",
                    entryPoint = entryPoint,
                    correlationId = correlationId,
                ),
            )
        }
        updateState { it.copy(showPositionSaveFailed = true) }
    }

    private fun positionSaveDiagnosticContext(
        stage: String,
        outcome: String,
        reasonCode: String? = null,
        entryPoint: String = if (stage == "retry") "retry" else "position_change",
        correlationId: String? = positionSaveFailureCorrelationId,
    ) = DiagnosticContext(
        screen = "reader",
        entryPoint = entryPoint,
        action = if (stage == "retry") "retry_reading_position_save" else "save_reading_position",
        operation = "reader_position_save",
        stage = stage,
        outcome = outcome,
        reasonCode = reasonCode,
        mediaType = bookType.name.lowercase(),
        correlationId = correlationId,
    )

    private fun positionSaveFailureReasonCode(error: AppError): String = when (error) {
        is AppError.DatabaseError -> "database_write_failed"
        is AppError.NetworkError -> when {
            error.isConnectivity -> "network_unavailable"
            error.isTimeout -> "network_timeout"
            else -> "network_failed"
        }
        is AppError.ApiError -> "api_failed"
        is AppError.AuthError -> "authentication_failed"
        is AppError.NotFoundError -> "repository_unavailable"
        is AppError.UnknownError -> "unexpected_failure"
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun createPositionSaveCorrelationId(): String = Uuid.random().toString()

    private fun updateSettings(settings: ReaderSettingsUiModel) {
        val oldSettings = viewState.value.publicationState?.settings
        if (oldSettings != null && settings.reflowsFrom(oldSettings)) com.retro99.saved.ui.savedPagePercentages.reflow()
        updatePublicationState { publicationState ->
            publicationState.copy(
                settings = settings.copy(
                    ttsVoiceId = publicationState.settings.ttsVoiceId,
                    ttsRate = publicationState.settings.ttsRate,
                    ttsPitch = publicationState.settings.ttsPitch,
                    ttsEnabled = publicationState.settings.ttsEnabled,
                ),
            )
        }
        launchReaderSettingsUpdate { latestSettings ->
            settings.toDomainModelKeeping(latestSettings)
        }
    }

    private fun toggleSettings() {
        val willBeVisible = !viewState.value.isSettingsVisible
        if (willBeVisible && viewState.value.isVoiceSettingsVisible) stopTtsPreview()
        updateState { it.copy(
            isSettingsVisible = willBeVisible,
            listenPanel = if (willBeVisible && it.hasTextLayer) ListenPanelState.Closed else it.listenPanel,
        ) }
    }

    private fun toggleToc() {
        openContentsSheet(ContentsTab.CHAPTERS)
    }

    private fun toggleBookmarks() {
        openContentsSheet(ContentsTab.SAVED)
    }

    /**
     * The Chapters and Bookmarks tabs share one sheet. ToggleToc closes it from either tab
     * (that is what the close button and mini-player dispatch); ToggleBookmarks always
     * brings up the Bookmarks tab, opening or switching as needed.
     */
    private fun openContentsSheet(tab: ContentsTab) {
        val state = viewState.value
        val show = if (tab == ContentsTab.CHAPTERS) {
            !state.isContentsVisible
        } else {
            !state.isContentsVisible || state.contentsTab != ContentsTab.SAVED
        }
        if (show) {
            analytics.logEvent(
                if (tab == ContentsTab.CHAPTERS) {
                    ReaderAnalyticsEvent.TocOpened(bookUuid = bookUuid)
                } else {
                    FeatureUsed(FeatureName.Bookmarks, FeatureAction.Opened, AppScreen.Reader)
                },
            )
        }
        if (viewState.value.bookSearchReadingOrder.isEmpty()) {
            updateState { it.copy(bookSearchReadingOrder = bookController.searchReadingOrder()) }
        }
        if (!show) {
            updateState { it.copy(isContentsVisible = false) }
            return
        }
        if (state.isVoiceSettingsVisible) stopTtsPreview()
        updateState {
            val current = findTocLocation(
                it.tableOfContents,
                it.currentPosition?.href,
                it.currentPosition?.progression,
                it.bookSearchReadingOrder,
                it.tocAnchorStarts,
            )
            val expanded = it.contentsExpandedGroups.toMutableSet()
            if (!contentsGroupsInitialized && it.tableOfContents.isNotEmpty()) {
                contentsGroupsInitialized = true
                expanded += defaultExpandedGroups(it.tableOfContents, current?.flatIndex)
            }
            // The part you're in is always open when Contents opens.
            current?.let { location -> expanded += tocAncestors(it.tableOfContents, location.flatIndex) }
            it.copy(
                isContentsVisible = true,
                listenPanel = if (it.hasTextLayer) ListenPanelState.Closed else it.listenPanel,
                contentsTab = tab,
                contentsExpandedGroups = expanded,
            )
        }
    }

    /** A tab switch inside the open sheet; Bookmarks shown this way counts as opening them. */
    private fun selectContentsTab(tab: ContentsTab) {
        val state = viewState.value
        if (!state.isContentsVisible || state.contentsTab == tab) return
        updateState { it.copy(contentsTab = tab) }
        if (tab == ContentsTab.SAVED) {
            analytics.logEvent(FeatureUsed(FeatureName.Bookmarks, FeatureAction.Opened, AppScreen.Reader))
        }
    }

    /** The Book panel's tab bar (R3): one panel, so the tab left closes as the tab chosen opens. */
    private fun selectBookTab(tab: BookTab) {
        val state = viewState.value
        if (state.bookTab == tab) return
        if (tab == BookTab.SEARCH) {
            if (!state.isBookSearchVisible) toggleBookSearch()
            updateState { it.copy(isContentsVisible = false) }
            return
        }
        val contents = if (tab == BookTab.MARKS) ContentsTab.SAVED else ContentsTab.CHAPTERS
        // Contents opens before Search closes, so the panel is never closed in between.
        if (viewState.value.isContentsVisible) selectContentsTab(contents) else openContentsSheet(contents)
        if (state.isBookSearchVisible) toggleBookSearch()
    }

    private fun toggleContentsGroup(flatIndex: Int) {
        updateState { state ->
            val expanded = state.contentsExpandedGroups.toMutableSet()
            if (!expanded.add(flatIndex)) expanded.remove(flatIndex)
            state.copy(contentsExpandedGroups = expanded)
        }
    }

    private fun toggleBookSearch() {
        val show = !viewState.value.isBookSearchVisible
        if (show && viewState.value.isVoiceSettingsVisible) stopTtsPreview()
        if (!show) {
            bookSearchJob?.cancel()
            bookSearchAheadJob?.cancel()
            bookSearchGeneration++
        }
        updateState { state ->
            state.copy(
                isBookSearchVisible = show,
                listenPanel = if (show && state.hasTextLayer) ListenPanelState.Closed else state.listenPanel,
                isBookSearchLoading = if (show) state.isBookSearchLoading else false,
                bookSearchAvailable = bookController.isSearchable,
                bookSearchIgnoresCaseAndAccents = bookController.searchIgnoresCaseAndAccents,
                bookSearchReadingOrder = bookController.searchReadingOrder(),
                showSearchContinuePrompt = false,
                bookSearchRecents = if (show) {
                    getUserPreferenceUseCase<List<RecentBookSearch>>(
                        PreferencesKey.RecentBookSearches(serverId, bookUuid),
                    ).orEmpty()
                } else {
                    state.bookSearchRecents
                },
            )
        }
        if (!show && viewState.value.selectedSearchIndex == null) bookController.clearSearchDecorations()
    }

    private fun searchBook(query: String, submitOnly: Boolean = false, submitted: Boolean = false) {
        pendingSearchReturn = null
        val normalizedQuery = query.trim()
        bookSearchJob?.cancel()
        bookSearchAheadJob?.cancel()
        val generation = ++bookSearchGeneration
        stopSearchMeasuring()
        bookController.clearSearchDecorations()
        val shouldSearch = normalizedQuery.length >= 2 && (!submitOnly || submitted) && bookController.isSearchable
        val boundary = if (shouldSearch) spoilerBoundary() else null
        revealAfterScan = false
        stepAfterReveal = false
        updateState {
            it.copy(
                bookSearchQuery = query,
                bookSearchSessionId = generation,
                bookSearchResults = emptyList(),
                isBookSearchLoading = shouldSearch,
                bookSearchFailed = false,
                bookSearchCount = 0,
                bookSearchCapped = false,
                bookSearchComplete = false,
                bookSearchAvailable = bookController.isSearchable,
                selectedSearchIndex = null,
                isFindBarVisible = false,
                searchOrigin = null,
                searchBoundary = boundary,
                searchAheadRevealed = false,
                searchAheadSplitIndex = null,
                isSearchAheadLoading = false,
                searchAheadComplete = false,
                showSearchContinuePrompt = false,
            )
        }
        if (!shouldSearch) return
        bookSearchJob = viewModelScope.launch {
            try {
                if (!submitted) delay(300L)
                searchStartedAt = TimeSource.Monotonic.markNow()
                val boundaries = searchBoundaries ?: bookController.searchChapterBoundaries().also { searchBoundaries = it }
                if (generation != viewState.value.bookSearchSessionId) return@launch
                updateState { it.copy(bookSearchBoundaries = boundaries) }
                bookController.search(normalizedQuery).collect { batch ->
                    if (generation != viewState.value.bookSearchSessionId) return@collect
                    // The scan stops at the spoiler boundary: nothing past it is searched,
                    // counted or kept until the reader asks for the rest of the book.
                    val split = splitAtBoundary(batch.results, boundary, viewState.value.bookSearchReadingOrder)
                    val capped = appendSearchResults(generation, split.kept)
                    if (split.passedBoundary || capped) throw SearchScanStopped()
                }
                completeSearchScan(generation)
            } catch (stopped: SearchScanStopped) {
                completeSearchScan(generation)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation == viewState.value.bookSearchSessionId) reportSearchResults(generation, ProductOutcome.Failed)
                updateState { state ->
                    if (generation == viewState.value.bookSearchSessionId) {
                        state.copy(isBookSearchLoading = false, bookSearchFailed = error !is BookNotSearchableException,
                            bookSearchAvailable = error !is BookNotSearchableException,
                            bookSearchNoTextLayer = (error as? BookNotSearchableException)?.noTextLayer == true)
                    } else {
                        state
                    }
                }
            }
        }
    }

    /** The scan up to the boundary is done: mark it complete and start any pending reveal. */
    private fun completeSearchScan(generation: Long) {
        updateState { state ->
            if (generation == viewState.value.bookSearchSessionId) {
                state.copy(isBookSearchLoading = false, bookSearchComplete = true)
            } else {
                state
            }
        }
        reportSearchResults(generation)
        if (revealAfterScan) revealSearchAhead()
    }

    private fun reportSearchResults(generation: Long, outcome: ProductOutcome = ProductOutcome.Succeeded) {
        val state = viewState.value
        if (generation != state.bookSearchSessionId || searchReportedGeneration == generation) return
        searchReportedGeneration = generation
        analytics.logEvent(ProductAnalyticsEvent.SearchResultsShown(
            scope = SearchScope.Book,
            count = state.bookSearchResults.size,
            durationMs = searchStartedAt.elapsedNow().inWholeMilliseconds,
            outcome = outcome,
            isCapped = state.bookSearchCapped,
            isRestricted = state.searchBoundary != null,
        ))
    }

    /**
     * Reveals the matches past the spoiler boundary: scans the rest of the book and shows
     * those results under "After your page". The reveal applies to the current query only.
     */
    private fun revealSearchAhead(stepNext: Boolean = false) {
        val state = viewState.value
        val boundary = state.searchBoundary ?: return
        stepAfterReveal = stepAfterReveal || stepNext
        updateState { it.copy(showSearchContinuePrompt = false) }
        if (!state.bookSearchComplete) {
            // Still scanning up to the boundary; reveal once it finishes.
            revealAfterScan = true
            return
        }
        if (state.searchAheadRevealed) {
            if (stepAfterReveal) {
                stepAfterReveal = false
                stepSearchResult(1)
            }
            return
        }
        revealAfterScan = false
        val generation = state.bookSearchSessionId
        updateState {
            it.copy(
                searchAheadRevealed = true,
                searchAheadSplitIndex = it.bookSearchResults.size,
                isSearchAheadLoading = true,
                searchAheadComplete = false,
            )
        }
        bookSearchAheadJob = viewModelScope.launch {
            try {
                bookController.search(state.bookSearchQuery.trim()).collect { batch ->
                    if (generation != viewState.value.bookSearchSessionId) return@collect
                    val rest = batch.results.filter { result ->
                        searchHitIsBefore(result, boundary, viewState.value.bookSearchReadingOrder) != true
                    }
                    val capped = appendSearchResults(generation, rest)
                    if (stepAfterReveal) {
                        stepAfterReveal = false
                        stepToFirstRevealedResult()
                    }
                    if (capped) throw SearchScanStopped()
                }
                completeSearchAheadScan(generation)
            } catch (stopped: SearchScanStopped) {
                completeSearchAheadScan(generation)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateState { state ->
                    if (generation == viewState.value.bookSearchSessionId) state.copy(isSearchAheadLoading = false) else state
                }
            }
        }
    }

    private fun completeSearchAheadScan(generation: Long) {
        updateState { state ->
            if (generation == viewState.value.bookSearchSessionId) {
                state.copy(isSearchAheadLoading = false, searchAheadComplete = true)
            } else {
                state
            }
        }
    }

    /** Appends kept matches with contiguous indices; true when the result limit was hit. */
    private fun appendSearchResults(generation: Long, results: List<ReaderSearchResult>): Boolean {
        if (results.isEmpty()) return false
        var capped = false
        updateState { state ->
            if (generation != viewState.value.bookSearchSessionId) return@updateState state
            val capacity = SEARCH_RESULT_LIMIT - state.bookSearchResults.size
            val kept = results.take(capacity)
            capped = kept.size < results.size
            val startIndex = state.bookSearchResults.size
            state.copy(
                bookSearchResults = state.bookSearchResults + kept.mapIndexed { offset, result ->
                    result.copy(index = startIndex + offset, sessionId = generation)
                },
                bookSearchCount = startIndex + kept.size,
                bookSearchCapped = state.bookSearchCapped || capped,
            )
        }
        refreshSearchDecorations()
        return capped
    }

    private fun stepToFirstRevealedResult() {
        val state = viewState.value
        val split = state.searchAheadSplitIndex ?: return
        val result = state.bookSearchResults.firstOrNull { it.index >= split } ?: return
        navigateKeepingAudio(searchResult = result, keepPendingSearchReturn = true) { goToSearchResult(result, step = true) }
    }

    private fun goToSearchResult(result: ReaderSearchResult, step: Boolean = false) {
        val state = viewState.value
        if (result.sessionId != state.bookSearchSessionId) return
        analytics.logEvent(ProductAnalyticsEvent.SearchResultSelected(SearchScope.Book, result.index))
        // Recent searches store no match counts: while hidden, a count would leak the rest.
        val recent = RecentBookSearch(state.bookSearchQuery.trim(), 0, state.bookSearchComplete)
        val recents = (listOf(recent) + state.bookSearchRecents.filterNot { it.query == recent.query }).take(8)
        saveUserPreferenceUseCase(PreferencesKey.RecentBookSearches(serverId, bookUuid), recents)
        if (state.selectedSearchIndex == null) {
            // The first result of a search: where the person was is the way back; its landing is the base.
            searchGeneration++
            searchLanding = { place -> place.href.substringBefore('#') == result.href.substringBefore('#') }
        }
        val target = normaliseTocHref(result.href)
        val startedAt = TimeSource.Monotonic.markNow()
        if (step) {
            val pending = pendingSearchReturn
            leaveReturnPoint(state.currentPosition, if (state.selectedSearchIndex == null) JumpKind.SEARCH else JumpKind.SEARCH_STEP)
            // Readium can replace the first jump before it reports a location.
            pendingSearchReturn = pending?.copy(target = target, startedAt = startedAt)
            if (pending != null) searchLanding = { normaliseTocHref(it.href) == target }
        } else {
            // A hit's text offset is not the start of the screen that will show it.
            pendingSearchReturn = state.currentPosition?.let { origin ->
                val originPage = state.chapterInfo?.currentPage.takeUnless { state.currentSettings?.scrollMode == true }
                SearchReturn(origin, originPage, target, startedAt)
            }
        }
        updateState { it.copy(isBookSearchVisible = false, selectedSearchIndex = result.index,
            isFindBarVisible = true, searchOrigin = if (it.selectedSearchIndex == null) it.currentPosition else it.searchOrigin,
            bookSearchRecents = recents) }
        bookController.goToSearchResult(result)
        refreshSearchDecorations()
    }

    private fun observeSearchReturn(landed: PositionUiModel, page: Int?) {
        val pending = pendingSearchReturn ?: return
        if (pending.startedAt.elapsedNow().inWholeMilliseconds >= READER_NAVIGATION_TIMEOUT_MS) {
            pendingSearchReturn = null
            return
        }
        if (normaliseTocHref(landed.href) != pending.target) return
        val sameScreen = if (pending.originPage != null && page != null) {
            normaliseTocHref(pending.origin.href) == pending.target && pending.originPage == page
        } else pending.origin.sameReturnLocation(landed)
        // A report of the old viewport can arrive before the requested location.
        if (!sameScreen) leaveReturnPoint(pending.origin, JumpKind.SEARCH)
    }

    private fun stepSearchResult(delta: Int) {
        val state = viewState.value
        val current = state.bookSearchResults.indexOfFirst { it.index == state.selectedSearchIndex }
        val result = state.bookSearchResults.getOrNull(current + delta)
        if (result == null) {
            // Stepping past the last read match offers to search the rest of the book.
            if (delta > 0 && state.searchBoundary != null && !state.searchAheadRevealed) {
                updateState { it.copy(showSearchContinuePrompt = true) }
            }
            return
        }
        updateState { it.copy(showSearchContinuePrompt = false) }
        navigateKeepingAudio(searchResult = result, keepPendingSearchReturn = true) { goToSearchResult(result, step = true) }
    }

    private fun refreshSearchDecorations() {
        val state = viewState.value
        val selected = state.selectedSearchIndex ?: return
        val results = state.bookSearchResults
        val sessionId = state.bookSearchSessionId
        // The hits are drawn at once, then again as the page measures where they sit: a hit on a repeated paragraph is drawn
        // on the first copy until its path is known, in the chapter shown and, once they have loaded, in the ones kept ready
        // beside it (QA-BUG-0347). A late measuring draws only while this search is the open one.
        fun draw() = bookController.decorateSearch(results.withSelectors(searchSelectors), selected, searchAccent, searchSoft, searchOnAccent, searchEink)
        draw()
        searchMeasuring.start(
            results.mapNotNull { it.asMark() }, bookController, shown = { viewState.value.currentPosition?.href }, remeasureShown = false,
            isCurrent = { searchMeasuringCurrent(viewState.value.selectedSearchIndex, viewState.value.bookSearchSessionId, sessionId, hasRequestedClose) },
        ) { draw() }
    }

    private val searchSelectors = MarkSelectors()
    private val searchMeasuring = MarkMeasuring(viewModelScope, searchSelectors)

    /** The search's decorations are gone or about to be redrawn: a measuring still running must not draw them back. */
    private fun stopSearchMeasuring() {
        searchMeasuring.cancel()
        searchSelectors.forgetNotLoaded()
    }

    private fun closeBookSearch() {
        pendingSearchReturn = null
        bookSearchJob?.cancel()
        bookSearchAheadJob?.cancel()
        bookSearchGeneration++
        stopSearchMeasuring()
        bookController.clearSearchDecorations()
        updateState { it.copy(isBookSearchVisible = false, isBookSearchLoading = false,
            selectedSearchIndex = null, isFindBarVisible = false, searchOrigin = null,
            searchAheadRevealed = false, searchAheadSplitIndex = null, showSearchContinuePrompt = false) }
    }

    /**
     * Search and jump origins are temporary: they fade after three real page changes, by whatever means (see [OriginFade]).
     * Each origin has a generation (a new one, even an equal place, starts the count again) and a test for the place the
     * jump lands on, which is where the count begins.
     */
    private var jumpFade = OriginFade()
    private var searchFade = OriginFade()
    private var jumpGeneration = 0
    private var searchGeneration = 0
    private var jumpLanding: ((PositionUiModel) -> Boolean)? = null
    private var searchLanding: ((PositionUiModel) -> Boolean)? = null
    private var fadeSettings: ReaderSettingsUiModel? = null

    /** Sets the way back for a jump; call it before the jump moves the book, so the landing is not missed. */
    private fun setJumpOrigin(origin: PositionUiModel?, landing: ((PositionUiModel) -> Boolean)?) {
        jumpGeneration++
        jumpLanding = landing
        Logger.d(tag = "SavedJump") { "setJumpOrigin ${origin?.href} generation=$jumpGeneration" }
        updateState { it.copy(jumpOrigin = origin) }
    }

    private fun originsFade(now: PositionUiModel, chapterPage: Int?, chapterPages: Int?) {
        val state = viewState.value
        val settings = state.currentSettings
        // A font, margin or layout setting repaginates the book: what follows is a new base, not page turns.
        if (settings != null && fadeSettings?.let(settings::reflowsFrom) == true) {
            jumpFade = jumpFade.rebased()
            searchFade = searchFade.rebased()
        }
        fadeSettings = settings
        jumpFade = jumpFade.next(state.jumpOrigin, jumpGeneration, now, chapterPage, chapterPages, jumpLanding?.invoke(now) ?: true)
        searchFade = searchFade.next(state.searchOrigin, searchGeneration, now, chapterPage, chapterPages, searchLanding?.invoke(now) ?: true)
        if (jumpFade.cleared || searchFade.cleared) {
            Logger.d(tag = "SavedJump") { "origin fade cleared jump=${jumpFade.cleared} search=${searchFade.cleared}" }
            updateState {
                it.copy(
                    jumpOrigin = if (jumpFade.cleared) null else it.jumpOrigin,
                    searchOrigin = if (searchFade.cleared) null else it.searchOrigin,
                )
            }
        }
    }

    private fun readingControlsLearned() {
        if (!viewState.value.showReadingControlsHint) return
        updateState { it.copy(showReadingControlsHint = false) }
        saveUserPreferenceUseCase(PreferencesKey.ReaderControlsHintSeen, true)
    }

    private var returningReadingPlace: ReaderReturnPlace? = null

    private fun clearReadingReturn() {
        Logger.d(tag = "ScrubReturn") { "chip cleared returning=${returningReadingPlace != null}" }
        returningReadingPlace = null
        updateState { it.copy(journeyReturn = null, returnedReadingPlace = null) }
    }

    private fun finishReadingReturn(destination: ReaderReturnPlace) {
        Logger.d(tag = "ScrubReturn") { "finish at ${destination.position.totalProgression}" }
        clearReadingReturn()
        updateState { it.copy(returnedReadingPlace = destination) }
        pillReturned(destination.position)
    }

    private fun returnToReadingPlace() {
        val state = viewState.value
        if (state.showsSavedPlaceUndo) return
        val destination = state.journeyReturn ?: return
        if (state.currentPosition?.let(destination::matches) == true) {
            finishReadingReturn(destination)
            return
        }
        Logger.d(tag = "ScrubReturn") {
            "return tapped target=${destination.position.href}@${destination.position.progression} total=${destination.position.totalProgression} selector=${destination.position.cssSelector} anchor=${destination.position.textAnchor} now=${state.currentPosition?.totalProgression}"
        }
        returningReadingPlace = destination
        navigateKeepingAudio(chapterHref = destination.position.href) {
            closeBookSearch()
            bookController.goToReadingPlace(destination.position)
        }
        val anchor = destination.pageAnchor() ?: return
        val resource = normaliseTocHref(destination.position.href)
        val relation = SavedPageScript.placeRelation(anchor)
        viewModelScope.launch {
            // A text locator can land one page off after reflow. Reuse the reader's bounded page correction.
            withTimeoutOrNull(3_000L) {
                bookController.currentLocator.first { normaliseTocHref(it.href) == resource }
            } ?: run { Logger.d(tag = "ScrubReturn") { "no locator for the target chapter within 3s" }; return@launch }
            Logger.d(tag = "ScrubReturn") { "landed in chapter now=${viewState.value.currentPosition?.totalProgression}" }
            delay(350L)
            fun stillReturning(): Boolean =
                returningReadingPlace === destination && viewState.value.currentPosition?.href?.let(::normaliseTocHref) == resource

            nudgeToPlace(
                relation = { SavedPageScript.parseRelation(bookController.runPageScript(relation)) },
                held = ::stillReturning,
                paginated = { viewState.value.currentSettings?.scrollMode != true },
                edge = { SavedPageScript.parseRelation(bookController.runPageScript(PAGE_EDGE_SCRIPT)) },
                move = { forward -> if (forward) bookController.goToNextPage() else bookController.goToPreviousPage() },
                lost = {
                    Logger.d(tag = "ScrubReturn") { "text search landed far off; going by position ${destination.position.cssSelector}@${destination.position.progression}" }
                    bookController.goToPosition(destination.position)
                    delay(350L)
                },
            )
            val held = stillReturning()
            val on = if (held) SavedPageScript.parseRelation(bookController.runPageScript(relation)) else null
            Logger.d(tag = "ScrubReturn") { "after nudge held=$held relation=$on now=${viewState.value.currentPosition?.totalProgression}" }
            if (held && on == "on" && stillReturning()) {
                finishReadingReturn(destination)
            }
        }
    }

    private fun seekToBookProgress(progression: Double) {
        if (!progression.isFinite()) return
        val position = viewState.value.currentPosition ?: return
        val target = progression.coerceIn(0.0, 1.0)
        if (position.totalProgression == target) return
        val at = nowMillis()
        val origin = position.takeUnless { scrubContinuesRun(lastScrubAtMs, at) }
        val place = viewState.value.rememberReadingPlace(origin, JumpKind.SCRUB)
        lastScrubAtMs = at
        syncCoordinator.forgetBookFinished()
        viewModelScope.launch {
            beginNavigation(ReaderNavigationMethod.ProgressSlider) {
                it.totalProgression?.let { progress -> kotlin.math.abs(progress - target) <= 0.05 } == true
            }
            if (bookController.goToTotalProgression(target)) {
                leaveReturnPoint(origin, JumpKind.SCRUB)
                updateState { it.copy(journeyReturn = it.journeyReturn?.takeUnless { it.position == origin } ?: place) }
            }
        }
    }

    private fun dismissPositionNotice() = updateState {
        if (it.isResolvingConflict) it else it.copy(positionSettleBar = null)
    }

    private fun pageTurned() {
        pendingLinkReadingPlace = null
        if (returningReadingPlace != null) Logger.d(tag = "ScrubReturn") { "pageTurned ends the return" }
        returningReadingPlace = null
        readingControlsLearned()
        val state = viewState.value
        if (state.listenSource == ListenSource.NARRATION && state.isPlaying) syncCoordinator.noteRecordedPageTurn()
        cancelPlaybackRestart()
        pendingSearchReturn = null
        readFromJob?.cancel() // a go-to by the reader ends the notice's pending "read from where you were"
        if (isTtsControllerCreated) ttsController.onReaderPageTurn()
        contentsPick.userNavigated()
        pausedChapterJump.forget()
        // The settle bar yields at the first page turn (spec §2). The origins fade from the location stream (originsFade).
        updateState { it.copy(positionSettleBar = null, returnedReadingPlace = null, pageTurns = it.pageTurns + 1) }
    }

    private var lastScrubAtMs = Long.MIN_VALUE

    private fun seekToChapterProgress(progression: Double) {
        val position = viewState.value.currentPosition ?: return
        val target = progression.coerceIn(0.0, 1.0)
        syncCoordinator.forgetBookFinished()
        val at = nowMillis()
        // A run of accessibility steps is one scrub: the first leaves the point, the rest only tell read aloud.
        leaveReturnPoint(position.takeUnless { scrubContinuesRun(lastScrubAtMs, at) }, JumpKind.SCRUB)
        lastScrubAtMs = at
        beginNavigation(ReaderNavigationMethod.ProgressSlider) {
            it.href.substringBefore('#') == position.href.substringBefore('#') &&
                it.progression?.let { progress -> kotlin.math.abs(progress - target) <= 0.05 } == true
        }
        bookController.goToPosition(
            position.copy(
                progression = progression.coerceIn(0.0, 1.0),
                position = null,
                totalProgression = null,
            ),
        )
    }

    private var earlyPlayExpiry: Job? = null

    // One instance: a Play pressed before the voices are listed is kept in it for markReadAloudAvailable (QA-BUG-0882).
    private fun deviceVoiceNeedsSetup(state: ReaderViewState = viewState.value): Boolean {
        val selectedVoice = state.ttsVoices.firstOrNull { voice -> voice.id == state.selectedTtsVoiceId }
            ?: return false
        if (selectedVoice.needsDownload) return true
        return selectedVoice.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC && !state.hasAcceptedSupertonicTerms
    }

    private val listeningStart: ReaderListeningStart = ReaderListeningStart(
        enableReadAloud = { setTtsEnabled(true) },
        enterListening = ::enterListening,
        requestPlayback = ::requestPlayback,
        openVoiceSettings = ::openVoiceSettings,
        earlyPlayWaitChanged = { remainingMs ->
            earlyPlayExpiry?.cancel()
            updateState { it.copy(isEarlyPlayPending = remainingMs != null) }
            earlyPlayExpiry = remainingMs?.let {
                viewModelScope.launch {
                    delay(it + 1) // The setup can still accept Play at the deadline itself.
                    listeningStart.cancelEarlyPlay()
                }
            }
        },
    )

    private fun startListening(source: ListenSource, autoPlay: Boolean) {
        val state = viewState.value
        listeningStart.start(
            source = source,
            hasNarration = state.isReadAloud,
            readAloudAvailable = state.isTtsReadAloud,
            voicesLoaded = state.ttsVoices.isNotEmpty(),
            readAloudEnabled = state.currentSettings?.ttsEnabled == true,
            isPlaying = state.isReadingOn,
            autoPlay = autoPlay,
            voiceNeedsSetup = deviceVoiceNeedsSetup(state),
        )
    }

    /**
     * Hands playback to the other audio system on a book that has both. The outgoing engine is
     * stopped first, the sync coordinator is re-pointed at the incoming one, and playback resumes
     * from the current sentence if audio was playing.
     */
    private fun switchListenSource(target: ListenSource) {
        cancelListeningStart()
        if (target == ListenSource.NARRATION) pendingListeningVoiceId = null
        val state = viewState.value
        if (!state.canSwitchListenSource || state.listenSource == target) return
        cancelPlaybackRestart()
        sentenceListeningAttempt = null
        listeningStart.cancelEarlyPlay()

        // A wait for the next sentence is still reading (D1).
        val wasPlaying = state.isReadingOn
        val recordedLocator = if (wasPlaying && state.listenSource == ListenSource.NARRATION) {
            audioController.currentAudioLocator.value?.locator
        } else null
        val voiceHref = if (state.listenSource == ListenSource.DEVICE_VOICE) ttsController.readAloudChapterHref else null
        val voiceId = ttsCurrentSentence?.elementId
        when (state.listenSource) {
            ListenSource.NARRATION -> audioController.pauseAudio()
            ListenSource.DEVICE_VOICE -> ttsController.stop()
        }
        when (target) {
            ListenSource.NARRATION -> {
                disableTtsSentencePlayback()
                activeNarrationController = audioController
                syncCoordinator.startNarration(viewModelScope, audioController)
            }

            ListenSource.DEVICE_VOICE -> {
                activeNarrationController = ttsController
                enableTtsSentencePlayback()
            }
        }
        updateState {
            it.copy(
                activeSource = target,
                isPlaying = false,
                isNarrationLoading = false,
                isNarrationStartPending = false,
            )
        }
        analytics.logEvent(ProductAnalyticsEvent.ListeningSourceChanged(
            previous = if (state.listenSource == ListenSource.DEVICE_VOICE) UsageMode.Tts else UsageMode.ReadAloud,
            current = if (target == ListenSource.DEVICE_VOICE) UsageMode.Tts else UsageMode.ReadAloud,
        ))
        refreshProductUsage()
        if (!wasPlaying) return

        val attachment = ttsSentencePlaybackJob
        val restart = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val job = checkNotNull(coroutineContext[Job])
            try {
                when (target) {
                    ListenSource.NARRATION -> {
                        val page = state.currentPosition
                        val href = voiceHref ?: page?.href
                        val clips = href?.let { readingNarrationTiming()?.resource(it)?.clips }
                        val anchor = clips?.firstOrNull { voiceId != null && it.fragmentId == voiceId }?.fragmentId
                            ?: if (page != null && href != null && normaliseTocHref(page.href) == normaliseTocHref(href)) {
                                listeningTargets(page, ListenSource.NARRATION).pageId
                            } else null
                        if (clearPlaybackRestart(job)) audioController.playFromFragment(anchor.orEmpty(), href)
                    }
                    ListenSource.DEVICE_VOICE -> {
                        attachment?.join()
                        val page = viewState.value.currentPosition
                        val recordedHref = recordedLocator?.href
                        val fragment = recordedLocator?.fragments?.firstOrNull()
                        val sentenceId = if (recordedHref != null && fragment != null &&
                            normaliseTocHref(recordedHref) == page?.href?.let(::normaliseTocHref)
                        ) {
                            val sentences = bookController.getChapterSentences()
                            fragment.takeIf { id -> sentences.any { it.elementId == id } }
                                ?: bookController.firstSentenceFromAnchor(fragment)
                        } else null
                        if (clearPlaybackRestart(job)) {
                            if (sentenceId == null) togglePlayback() else playTtsFromSentence(sentenceId, page?.href)
                        }
                    }
                }
            } finally {
                clearPlaybackRestart(job)
            }
        }
        playbackRestartJob = restart
        updateState { it.copy(isPlaybackRestartPending = true) }
        restart.start()
    }

    /** The system Back: the Listening sheet closes first when it is open, else the reader (QA-BUG-0105). */
    fun onSystemBack() {
        systemBack(viewState.value, closeListenSheet = {
            if (viewState.value.isVoiceSettingsVisible) closeVoiceSettings() else toggleListenSheet()
        }, closeBookPanel = {
            if (viewState.value.isBookSearchVisible) toggleBookSearch() else toggleToc()
        }, closeReader = { close(ReaderCloseSource.SystemBack) })
    }

    private var listeningPreviewUnderlineHref: String? = null
    private var narrationTimingLoad: kotlinx.coroutines.Deferred<ListeningNarrationTiming?>? = null

    private suspend fun readingNarrationTiming(): ListeningNarrationTiming? {
        val path = openedEbookPath ?: return null
        val load = narrationTimingLoad ?: viewModelScope.async {
            getKoin().getOrNull<ReadaloudTimingReader>()?.readTiming(path)?.get()?.let { timing ->
                ListeningNarrationTiming(timing, viewState.value.tableOfContents.map { it.href })
            }
        }.also { narrationTimingLoad = it }
        return load.await()
    }

    private data class ListeningPreviewRequest(
        val page: PositionUiModel,
        val source: ListenSource,
        val point: ListeningStartPoint,
        val isListening: Boolean,
        val isPlaying: Boolean,
        val isAwayFromVoice: Boolean,
        val recordedReturn: RecordedListeningReturn?,
    )

    private data class ListeningTargets(
        val pageId: String?,
        val chapterHref: String,
        val chapterId: String?,
        val pageNarrationPositionMs: Long? = null,
    )

    private suspend fun listeningTargets(page: PositionUiModel, source: ListenSource): ListeningTargets {
        val state = viewState.value
        val chapter = findTocLocation(
            state.tableOfContents, page.href, page.progression, state.bookSearchReadingOrder, state.tocAnchorStarts,
        )?.item?.href ?: page.href
        if (source == ListenSource.NARRATION) return narrationListeningTargets(page, chapter)
        var pageId = bookController.getVisibleSentenceId()
        if (pageId == null) {
            // Marks are first installed by read-aloud. Opening the player can precede that setup.
            bookController.getChapterSentences()
            pageId = bookController.getVisibleSentenceId()
        }
        val chapterId = tocFragment(chapter)?.let { bookController.firstSentenceFromAnchor(it) }
            ?: bookController.runPageScript(
                """document.querySelector('.parrot-sentence[id], [id*=".xhtml-sentence"]')?.id || null""",
            )?.trim()?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == "null" }
        return ListeningTargets(pageId, chapter, chapterId)
    }

    private suspend fun narrationListeningTargets(page: PositionUiModel, chapter: String): ListeningTargets {
        val timing = readingNarrationTiming() ?: return ListeningTargets(null, chapter, null)
        val resource = timing.resource(page.href) ?: return ListeningTargets(null, chapter, null)
        val chapterFragment = tocFragment(chapter)
        val chapterStart = if (chapterFragment == null) resource.clips.firstOrNull()
        else resource.clips.firstOrNull { it.fragmentId == chapterFragment }
        val sync = resource.pageSync
        val pageId = if (sync.isEmpty()) null else {
            bookController.runPageScript(VisibleSentenceDetector.getScript(sync.keys.toList()))?.let { raw ->
                val result = runCatching { Json.decodeFromString<String>(raw) }.getOrDefault(raw)
                VisibleSentenceDetector.parseResult(result, allowNext = false)
            }
        }
        val pageStart = pageId?.let { sync[it] }
        val chapterTime = if (pageStart != null && chapterStart != null) timing.chapterTimeMs(chapterStart, pageStart) else null
        return ListeningTargets(pageId, chapter, chapterStart?.fragmentId, chapterTime)
    }

    private suspend fun sentenceExcerpt(elementId: String?, href: String? = null): String? {
        if (elementId == null) return null
        val result = if (href == null) bookController.runPageScript(listeningSentenceScript(elementId))
        else bookController.runPageScriptIn(href) { listeningSentenceScript(elementId) }
        return parseListeningSentence(result)
    }

    private fun observeListeningPreview() {
        if (hiddenListen) return
        viewModelScope.launch {
            viewState.map { state ->
                state.currentPosition?.takeIf { state.listenPanel == ListenPanelState.Listen && state.hasTextLayer }?.let { page ->
                    ListeningPreviewRequest(
                        page, state.listenSource, state.listeningStartPoint,
                        state.isListening, state.isTransportOn, state.isAwayFromVoice, state.recordedListeningReturn,
                    )
                }
            }.distinctUntilChanged().collectLatest { request ->
                val previousHref = listeningPreviewUnderlineHref
                if (previousHref != null && (request == null || previousHref != request.page.href || request.isPlaying)) {
                    listeningPreviewUnderlineHref = null
                    bookController.runPageScriptIn(previousHref) { listeningStartUnderlineScript(null) }
                }
                if (request == null) {
                    updateState { it.copy(listeningPreview = ListeningPreview()) }
                    return@collectLatest
                }

                val targets = listeningTargets(request.page, request.source)
                val isNarration = request.source == ListenSource.NARRATION
                val pageExcerpt = sentenceExcerpt(targets.pageId) ?: if (isNarration) null else {
                    bookController.getVisibleTextRange()?.pieces?.firstOrNull()?.text?.let(::listeningExcerpt)
                }
                val chapterExcerpt = sentenceExcerpt(targets.chapterId)
                val voiceExcerpt = if (!request.isListening) null else when (request.source) {
                    ListenSource.NARRATION -> {
                        val locator = audioController.currentAudioLocator.value?.locator
                        val fragment = locator?.fragments?.firstOrNull()
                        if (locator == null || fragment == null) null else {
                            val marker = readingNarrationTiming()?.resource(locator.href)?.pageSync?.get(percentDecode(fragment))?.fragmentId
                            if (normaliseTocHref(locator.href) == normaliseTocHref(request.page.href)) sentenceExcerpt(marker)
                            else sentenceExcerpt(marker, locator.href)
                        }
                    }
                    ListenSource.DEVICE_VOICE -> listeningExcerpt(ttsCurrentSentence?.text)
                }
                val away = when (request.source) {
                    ListenSource.NARRATION -> request.recordedReturn != null
                    ListenSource.DEVICE_VOICE -> request.isAwayFromVoice || ttsController.readAloudChapterHref?.let {
                        normaliseTocHref(it) != normaliseTocHref(request.page.href)
                    } == true
                }
                updateState { state ->
                    state.copy(listeningPreview = ListeningPreview(
                        pageExcerpt = pageExcerpt,
                        chapterExcerpt = chapterExcerpt,
                        voiceExcerpt = voiceExcerpt,
                        hasPausedPlaceAway = request.isListening && !request.isPlaying && away,
                        canStartNarrationFromPage = isNarration && targets.pageId != null,
                        pageNarrationPositionMs = targets.pageNarrationPositionMs,
                    ))
                }
                if (!request.isPlaying) {
                    val underline = when (request.point) {
                        ListeningStartPoint.CHAPTER_START -> targets.chapterId
                        ListeningStartPoint.CURRENT_PAGE -> targets.pageId
                        ListeningStartPoint.LAST_LISTENING_PLACE -> targets.pageId.takeUnless { request.isListening }
                    }
                    listeningPreviewUnderlineHref = request.page.href.takeUnless { underline == null }
                    bookController.runPageScript(listeningStartUnderlineScript(underline))
                }
            }
        }
    }

    private var playListeningFromJob: Job? = null

    private fun playListeningFrom(point: ListeningStartPoint) {
        val state = viewState.value
        if (cancelListeningStart()) return
        if (state.isTransportOn || point == ListeningStartPoint.LAST_LISTENING_PLACE) {
            if (state.listenSource == ListenSource.NARRATION && !state.isTransportOn) resumeRecordedListeningWithoutFollowing()
            else togglePlayback()
            return
        }
        val page = state.currentPosition ?: return togglePlayback()
        if (state.listenSource == ListenSource.DEVICE_VOICE &&
            (!state.isTtsReadAloud || state.ttsVoices.any { it.id == state.selectedTtsVoiceId && it.needsDownload })
        ) return startListening(ListenSource.DEVICE_VOICE, autoPlay = true)

        if (state.listenSource == ListenSource.DEVICE_VOICE && state.currentSettings?.ttsEnabled != true) setTtsEnabled(true)
        val start = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val targets = listeningTargets(page, state.listenSource)
                if (viewState.value.currentPosition?.let { it.href != page.href || it.progression != page.progression } != false ||
                    viewState.value.listenSource != state.listenSource
                ) return@launch

                enterListening()
                if (state.listenSource == ListenSource.NARRATION) {
                    if (point == ListeningStartPoint.CHAPTER_START) {
                        syncCoordinator.clearRecordedAway()
                        val fragment = targets.chapterId.takeIf { tocFragment(targets.chapterHref) != null } ?: ""
                        audioController.playFromFragment(fragment, targets.chapterHref)
                    } else if (targets.pageId != null) {
                        syncCoordinator.clearRecordedAway()
                        audioController.playFromFragment(targets.pageId, page.href)
                    } else {
                        resumeRecordedListeningWithoutFollowing()
                    }
                } else {
                    ttsSentencePlaybackJob?.join()
                    if (point == ListeningStartPoint.CHAPTER_START) {
                        ttsController.playFromChapterStart(targets.chapterHref)
                    } else if (targets.pageId != null) {
                        playTtsFromSentence(targets.pageId, page.href)
                    } else {
                        ttsController.stop()
                        ttsController.togglePlayback()
                    }
                }
            } finally {
                if (playListeningFromJob === coroutineContext[Job]) {
                    playListeningFromJob = null
                    updateState { it.copy(isPlaybackRestartPending = false) }
                }
            }
        }
        playListeningFromJob = start
        updateState { it.copy(isPlaybackRestartPending = true) }
        start.start()
    }

    private fun resumeRecordedListeningWithoutFollowing() {
        enterListening()
        val state = viewState.value
        val href = audioController.currentAudioLocator.value?.locator?.href
        val readingHref = state.currentPosition?.href
        if (state.recordedListeningReturn != null || state.isAwayFromRecordedNarration ||
            (href != null && readingHref != null && normaliseTocHref(href) != normaliseTocHref(readingHref) &&
                bookController.hasFacingRecordedResource(href) == false)
        ) syncCoordinator.holdRecordedAway()
        requestPlayback()
    }

    private fun cancelListeningStart(): Boolean {
        val job = playListeningFromJob ?: return false
        playListeningFromJob = null
        job.cancel()
        updateState { it.copy(isPlaybackRestartPending = false) }
        return true
    }

    private fun toggleListenSheet() {
        com.retro99.reader.ui.tts.TtsTrace.log("ui.sheet.toggle", "wasVisible" to viewState.value.isListenSheetVisible, "panel" to viewState.value.listenPanel)
        if (viewState.value.isVoiceSettingsVisible) stopTtsPreview()
        // A Play pressed before the voices were listed is given up with the sheet it was pressed in (QA-BUG-0882).
        if (viewState.value.isListenSheetVisible) listeningStart.cancelEarlyPlay()
        updateState {
            it.openingListenPanel(if (it.isListenSheetVisible) it.listenPanel.close() else it.listenPanel.open())
                .copy(listeningStartPoint = if (it.isListening) ListeningStartPoint.LAST_LISTENING_PLACE else ListeningStartPoint.CURRENT_PAGE)
        }
    }

    private fun stopListening() {
        cancelListeningStart()
        if (viewState.value.listenSource == ListenSource.NARRATION) syncCoordinator.clearRecordedAway()
        cancelPlaybackRestart()
        sentenceListeningAttempt = null
        listeningStart.cancelEarlyPlay()
        dispatchStopListening(
            source = viewState.value.listenSource,
            stopNarration = { audioController.stopAudio() },
            stopDeviceVoice = { ttsController.stop() },
        )
        updateState { it.copy(isListening = false) }
    }

    private var playbackRestartJob: Job? = null

    private fun clearPlaybackRestart(restart: Job): Boolean {
        if (playbackRestartJob !== restart) return false
        playbackRestartJob = null
        updateState { it.copy(isPlaybackRestartPending = false) }
        return true
    }

    private fun cancelPlaybackRestart(): Boolean {
        val restart = playbackRestartJob ?: return false
        clearPlaybackRestart(restart)
        restart.cancel()
        return true
    }

    /**
     * Runs a user-initiated jump (chapter, bookmark, search result, position). If audio is
     * held by the reader, its audible position is kept. Transport navigation and a pending
     * start can instead restart when the reader lands.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun navigateKeepingAudio(
        searchResult: ReaderSearchResult? = null,
        chapterHref: String? = null,
        isPrevious: Boolean = false,
        keepPendingSearchReturn: Boolean = false,
        transportNavigation: Boolean = false,
        navigate: () -> Unit,
    ) {
        if (isWebPlatform()) dismissPositionNotice()
        val wasRestarting = playbackRestartJob?.isActive == true || playListeningFromJob?.isActive == true
        cancelPlaybackRestart()
        if (!keepPendingSearchReturn) pendingSearchReturn = null
        readFromJob?.cancel() // a go-to by the reader ends the notice's pending "read from where you were"
        if (isTtsControllerCreated) ttsController.onUserNavigation() // ends a reopen landing (round 4, finding 1)
        reportDeliberateListeningJump()
        val state = viewState.value
        if (preservesListeningPlace() && !transportNavigation && !wasRestarting && !state.isWaitingForFirstAudio) {
            navigate()
            return
        }
        val wasHandingOver = syncCoordinator.cancelChapterHandover(isPrevious)
        if (state.listenSource == ListenSource.NARRATION) syncCoordinator.clearRecordedAway()
        if (!jumpRestartsAudio(state, wasHandingOver || wasRestarting)) {
            navigate()
            // After navigate(): its beginNavigation forgets. Scrolled pages start where the anchor is already.
            if (!preservesListeningPlace() && state.currentSettings?.scrollMode != true) chapterHref?.let(pausedChapterJump::jumped)
            return
        }
        enterListening()
        val before = state.currentPosition
        when (state.listenSource) {
            ListenSource.NARRATION -> audioController.pauseAudio()
            ListenSource.DEVICE_VOICE ->
                if (transportNavigation) ttsController.stopForChapterSkip() else ttsController.stop()
        }
        navigate()
        // The page jump is immediate. Only the delayed playback restart can be superseded.
        val restart = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val job = checkNotNull(coroutineContext[Job])
            try {
                val target = (chapterHref ?: searchResult?.href)?.let(::normaliseTocHref)
                val sharedFileChapter = chapterHref?.takeIf {
                    tocFragment(it) != null && before?.href?.let(::normaliseTocHref) == target
                }
                val anchors = sharedFileChapter?.let { tocAnchorIdsInFile(it, state.tableOfContents) }.orEmpty()
                val fragment = sharedFileChapter?.let(::tocFragment)?.takeIf { it in anchors }
                fun moved(locator: LocatorState) = locator.href != before?.href || locator.progression != before.progression
                fun matchesFile(locator: LocatorState) = target == null || normaliseTocHref(locator.href) == target
                var sawMovement = false
                val landing = withTimeoutOrNull(JUMP_SETTLE_TIMEOUT_MS) {
                    val locators = bookController.currentLocator.onEach { sawMovement = sawMovement || moved(it) }
                    if (fragment != null && bookController.verifiesPagedTocAnchors) {
                        locators.transformLatest { locator ->
                            if (moved(locator) && matchesFile(locator) && matchesSharedFileChapter(locator, fragment, anchors)) {
                                emit(locator)
                            }
                        }.buffer(0).first()
                    } else {
                        locators.first { moved(it) && matchesFile(it) }
                    }
                }
                // Silence keeps the slow-page retry. A different landing must not drive audio back to the old target.
                if (landing == null && sawMovement) return@launch
                val sentence = searchResult?.let { result ->
                    withTimeoutOrNull(2_000L) {
                        var id = bookController.searchSentenceId(result)
                        while (id == null) { delay(100L); id = bookController.searchSentenceId(result) }
                        id
                    }
                }
                if (!clearPlaybackRestart(job)) return@launch
                if (sentence != null) {
                    if (state.listenSource == ListenSource.DEVICE_VOICE) playTtsFromSentence(sentence, searchResult?.href)
                    else audioController.playFromFragment(sentence, searchResult?.href)
                } else if (chapterHref != null && state.listenSource == ListenSource.DEVICE_VOICE) {
                    // The hand-off a finished chapter uses: read on from the chapter's first sentence.
                    ttsController.playFromChapterStart(chapterHref)
                } else togglePlayback()
            } finally {
                clearPlaybackRestart(job)
            }
        }
        playbackRestartJob = restart
        updateState { it.copy(isPlaybackRestartPending = true) }
        restart.start()
    }

    private suspend fun matchesSharedFileChapter(
        locator: LocatorState,
        fragment: String,
        anchors: List<String>,
    ): Boolean {
        if (tocFragment(locator.href) == fragment || fragment in locator.fragments.orEmpty()) return true
        val progression = locator.progression ?: return true
        val read = bookController.pagedTocAnchorStarts(locator, anchors) ?: return true
        if (!read.isCurrent) return false
        val starts = read.starts?.takeIf { it.keys.containsAll(anchors) }
        val target = starts?.get(fragment)?.takeIf { it in 0.0..1.0 } ?: return true
        // The same resource can report an ordinary turn before the requested anchor's page is there.
        return kotlin.math.abs(progression - target) <= 0.001
    }

    private fun tocAnchorIdsInFile(href: String, toc: List<TocItemUiModel>): List<String> {
        val file = normaliseTocHref(href)
        val entries = toc.filter { entry -> normaliseTocHref(entry.href) == file }
        return if (entries.size >= 2) entries.mapNotNull { entry -> tocFragment(entry.href) }.distinct() else emptyList()
    }

    private val contentsPick by lazy {
        ContentsPick(
            scope = viewModelScope,
            state = viewState,
            isHandingOverChapter = { syncCoordinator.isHandingOverChapter },
            handOverTurningPage = { syncCoordinator.isHandOverTurningPage },
            onUserNavigation = { ttsController.onUserNavigation() },
            movePage = ::goToChapter,
            jump = { href, from -> navigateKeepingAudio(chapterHref = href) { goToChapter(href, from) } },
            followVoice = {
                if (viewState.value.listenSource == ListenSource.NARRATION) {
                    viewModelScope.launch { syncCoordinator.backToRecordedNarration() }
                } else {
                    ttsController.followVoice()
                }
            },
            waitMs = PICK_WAITS_FOR_VOICE_MS,
        )
    }

    /** A Contents pick (RA-41, [ContentsPick]). */
    private fun pickChapter(href: String, currentPosition: PositionUiModel?) = contentsPick.pick(href, currentPosition)

    /** The page starts of [href]'s Contents anchors, when the file holds several entries; read once its page is laid out. */
    private suspend fun readTocAnchorStarts(href: String, toc: List<TocItemUiModel>): FileAnchorStarts? {
        val ids = tocAnchorIdsInFile(href, toc)
        if (ids.isEmpty()) return null
        repeat(ANCHOR_STARTS_TRIES) {
            delay(ANCHOR_STARTS_WAIT_MS)
            val starts = bookController.anchorPageStarts(ids)
            if (starts != null && starts.keys.containsAll(ids)) return FileAnchorStarts(href, starts)
        }
        return null
    }

    /** [asJump] false for the Next and Previous chapter buttons: stepping a chapter is reading on, not a jump to return from. */
    private fun goToChapter(href: String, currentPosition: PositionUiModel?, asJump: Boolean = true) {
        beginNavigation(ReaderNavigationMethod.Toc) { it.href.substringBefore('#') == href.substringBefore('#') }
        if (asJump) {
            setJumpOrigin(currentPosition ?: viewState.value.currentPosition) { it.href.substringBefore('#') == href.substringBefore('#') }
            leaveReturnPoint(currentPosition ?: viewState.value.currentPosition, JumpKind.CONTENTS)
        }
        // toc-fallback: a found chapter's title has no id in the file; go to its words instead.
        bookController.goToTocEntry(viewState.value.tableOfContents, href)
        updateState {
            it.copy(
                tocAnchorStarts = anchorStartsForJump(it.tocAnchorStarts, it.currentPosition?.href, href),
                isContentsVisible = !it.hasTextLayer && it.isContentsVisible && it.contentsDocked,
            )
        }
    }

    private fun goToNextChapter() {
        analytics.logEvent(ReaderAnalyticsEvent.ChapterNavigated(bookUuid = bookUuid, direction = "next"))
        val state = viewState.value
        val next = nextChapterHref(
            state.tableOfContents,
            state.currentPosition?.href,
            state.currentPosition?.progression,
            state.bookSearchReadingOrder.ifEmpty { bookController.searchReadingOrder() },
            state.tocAnchorStarts,
        ) ?: return
        navigateKeepingAudio(chapterHref = next, transportNavigation = true) { goToChapter(next, state.currentPosition, asJump = false) }
    }

    private fun goToPreviousChapter() {
        analytics.logEvent(ReaderAnalyticsEvent.ChapterNavigated(bookUuid = bookUuid, direction = "previous"))
        val state = viewState.value
        val previous = previousChapterHref(
            state.tableOfContents,
            state.currentPosition?.href,
            state.currentPosition?.progression,
            state.bookSearchReadingOrder.ifEmpty { bookController.searchReadingOrder() },
            state.tocAnchorStarts,
        ) ?: return
        navigateKeepingAudio(chapterHref = previous, isPrevious = true, transportNavigation = true) { goToChapter(previous, state.currentPosition, asJump = false) }
    }

    private fun goToChapterAndPlay(href: String, currentPosition: PositionUiModel?, asJump: Boolean = true) {
        val before = viewState.value.currentPosition
        goToChapter(href, currentPosition, asJump)
        updatePublicationState { pubState ->
            pubState.copy(
                position = pubState.position?.copy(href = href, progression = 0.0),
            )
        }
        viewModelScope.launch {
            // A chapter inside a file starts at its anchor, so the page must be there to place it.
            val fragment = narrationChapterStartFragment(href) { anchor ->
                withTimeoutOrNull(JUMP_SETTLE_TIMEOUT_MS) {
                    bookController.currentLocator.first { locator ->
                        locator.href != before?.href || locator.progression != before.progression
                    }
                }
                bookController.firstSentenceFromAnchor(anchor)
            }
            audioController.playFromFragment(fragmentId = fragment, chapterHref = href)
        }
    }

    private fun goToNextChapterAndPlay() {
        val state = viewState.value
        val next = nextChapterHref(
            state.tableOfContents,
            state.currentPosition?.href,
            state.currentPosition?.progression,
            state.bookSearchReadingOrder.ifEmpty { bookController.searchReadingOrder() },
            state.tocAnchorStarts,
        ) ?: return
        goToChapterAndPlay(next, state.currentPosition, asJump = false)
    }

    private fun goToPreviousChapterAndPlay() {
        val state = viewState.value
        val previous = previousChapterHref(
            state.tableOfContents,
            state.currentPosition?.href,
            state.currentPosition?.progression,
            state.bookSearchReadingOrder.ifEmpty { bookController.searchReadingOrder() },
            state.tocAnchorStarts,
        ) ?: return
        goToChapterAndPlay(previous, state.currentPosition, asJump = false)
    }

    /** Bookmarks, highlights and notes; see [ReaderSavedItems]. */
    private var openedEbookPath: String? = null

    /** The open copy's chapter files in reading order (a comic's pages), for a Dropbox reference to find its file. */
    private var chapterHrefs: suspend () -> List<String> = { emptyList() }

    private val savedItems: ReaderSavedItems by lazy {
        ReaderSavedItems(
            scope = viewModelScope,
            bookController = { bookController },
            state = { viewState.value.saved },
            update = { change -> updateState { state -> state.copy(saved = change(state.saved)) } },
            context = {
                val state = viewState.value
                ReaderSavedContext(
                    position = state.currentPosition,
                    bookTitle = state.bookTitle,
                    bookAuthor = state.bookAuthor.takeIf { author -> author.isNotBlank() },
                    isListening = state.isListening,
                    bookLanguage = state.bookLanguage,
                    isClosing = hasRequestedClose,
                    // The same resolver as the reader's header, so a saved item's heading is its page's chapter.
                    chapterTitleFor = { href, progression ->
                        comicController?.let { comic -> comicPageTitles.getOrNull(ComicPosition.pageIndex(href, null, null, comic.pages)) } ?:
                        findTocLocation(state.tableOfContents, href, progression, state.bookSearchReadingOrder, state.tocAnchorStarts)?.item?.title
                    },
                )
            },
            listeningSentence = ::listeningSentence,
            navigate = ::goToSaved,
            openSearch = { query ->
                if (!viewState.value.isBookSearchVisible) toggleBookSearch()
                searchBook(query, submitted = true)
            },
            observeBookItems = observeBookSavedItemsUseCase,
            saveItems = saveSavedItemsUseCase,
            deleteItem = deleteSavedItemUseCase,
            restoreItem = restoreSavedItemUseCase,
            observeSyncState = observeSavedSyncStateUseCase,
            resolveBook = resolveSavedBookUseCase,
            observeLanguageCopies = observeLinkedCopiesUseCase::invoke,
            fileSharer = fileSharer,
            pendingJump = pendingSavedJump,
            dictionary = dictionaryService,
            xray = bookXRay,
            bookFilePath = { openedEbookPath },
            handoff = com.retro99.reader.ui.reader.saved.TextHandoffActions(textHandoff, lookupSettings),
            tts = { if (comicController != null) null else ttsController },
            onError = { error, _ -> analytics.logException(error, DiagnosticContext(screen = "reader", operation = "saved_items", outcome = "failed")) },
            readFrom = ::readFromSentence,
            translator = sentenceTranslator,
            languageSettings = languageModeSettings,
            menuSettings = com.retro99.saved.ui.selection.SelectionMenuSettings(preferences),
            appLanguage = { androidx.compose.ui.text.intl.Locale.current.language },
            onThisIs = { href, before, quote -> openCastThisIs(href, before, quote) },
            resolveItem = { item -> item.withResolvedChapter(chapterHrefs) },
            onBookmarkToggled = { added ->
                analytics.logEvent(
                    FeatureUsed(
                        feature = FeatureName.Bookmarks,
                        action = if (added) FeatureAction.Added else FeatureAction.Removed,
                        screen = AppScreen.Reader,
                    ),
                )
            },
        )
    }

    /** "Read from here": where a double-tapped sentence goes, with read-aloud turned on first when it is off. */
    private fun readFromSentence(fragmentId: String, chapterHref: String) {
        enterListening()
        if (activeNarrationController is AudioController) { // narration is the source; comparing with audioController would create it
            syncCoordinator.notePlayRequested()
            viewModelScope.launch { audioController.playFromSentence(narrationSentenceFor(fragmentId, chapterHref), chapterHref) }
            return
        }
        if (viewState.value.currentSettings?.ttsEnabled != true) setTtsEnabled(true)
        viewModelScope.launch {
            ttsSentencePlaybackJob?.join() // the sentence playback setTtsEnabled starts
            playTtsFromSentence(fragmentId, chapterHref)
        }
    }

    /** "Ask this book": questions answered from the text before the place the reader is at. */
    private val readerAsk: com.retro99.reader.ui.ask.ReaderAsk by lazy {
        com.retro99.reader.ui.ask.ReaderAsk(
            scope = viewModelScope,
            settings = askSettings,
            engine = askEngine,
            xray = bookXRay,
            bookFilePath = { openedEbookPath },
            bookLanguage = { viewState.value.bookLanguage },
            place = {
                val position = viewState.value.currentPosition ?: return@ReaderAsk null
                com.retro99.reader.ui.ask.AskPlace(
                    position.href.substringBefore('#'), position.progression,
                    position.textAnchor?.after.orEmpty(), position.textAnchor?.before.orEmpty(),
                )
            },
            chapterTitleFor = { href, progression ->
                val state = viewState.value
                findTocLocation(state.tableOfContents, href, progression, state.bookSearchReadingOrder, state.tocAnchorStarts)?.item?.title
            },
            navigate = ::goToSaved,
            publish = { ask -> updateState { it.copy(ask = ask) } },
            onError = { error -> analytics.logException(error, DiagnosticContext(screen = "reader", operation = "ask_book", outcome = "failed")) },
        )
    }

    private fun handleSaved(action: SavedAction) {
        if (action == SavedAction.AskSelection) {
            val words = viewState.value.saved.selection?.text?.quote?.trim().orEmpty()
            savedItems.handle(SavedAction.DismissSelection)
            readerAsk.handle(com.retro99.reader.ui.ask.AskAction.Open(words.takeIf { it.isNotEmpty() }))
            return
        }
        if (action == SavedAction.FixPronunciation) {
            viewState.value.saved.selection?.text?.quote?.let(::pronunciationWordOf)?.let { word ->
                pronunciation?.on(PronunciationAction.OpenForm(word))
            }
            savedItems.handle(SavedAction.DismissSelection)
            return
        }
        savedItems.handle(action)
    }

    /** Fixing how a word is said; null where the app's container is not running (a host test). */
    private val pronunciation: ReaderPronunciation? by lazy {
        runCatching {
            ReaderPronunciation(
                scope = viewModelScope,
                serverId = serverId,
                bookUuid = bookUuid,
                lexicon = getKoin().get(),
                seriesKeys = getKoin().get(),
                state = { viewState.value.pronunciation },
                update = { change -> updateState { state -> state.copy(pronunciation = change(state.pronunciation)) } },
                tts = { if (comicController != null) null else ttsController },
                language = { viewState.value.bookLanguage },
            )
        }.getOrNull()
    }

    /** The sentence being read aloud, for a bookmark made while listening. */
    private fun listeningSentence(): ListeningSentence? {
        val state = viewState.value
        if (!state.isListening) return null
        return when (state.listenSource) {
            ListenSource.NARRATION -> audioController.currentAudioLocator.value?.locator?.let { locator ->
                ListeningSentence(
                    href = locator.href,
                    mediaType = locator.type,
                    elementId = locator.fragments?.firstOrNull(),
                    text = null,
                    audioMs = state.currentAudioPositionMs.takeIf { ms -> ms > 0 },
                )
            }
            ListenSource.DEVICE_VOICE -> ttsCurrentSentence?.let { sentence ->
                val position = state.currentPosition ?: return null
                ListeningSentence(
                    href = position.href,
                    mediaType = position.type,
                    elementId = sentence.elementId,
                    text = sentence.text,
                    audioMs = null,
                )
            }
        }
    }

    /**
     * Opens a saved item's place: on its own text when it is in this copy of the book,
     * otherwise at the same point of the book. Audio keeps going from there.
     */
    private fun goToSaved(result: ReaderSearchResult) {
        val inThisCopy = bookController.searchReadingOrder().any { href ->
            normaliseTocHref(href) == normaliseTocHref(result.href)
        }
        val origin = viewState.value.currentPosition
        Logger.d(tag = "SavedJump") { "goToSaved from=${origin?.href} to=${result.href} inThisCopy=$inThisCopy jumpOriginBefore=${viewState.value.jumpOrigin?.href}" }
        navigateKeepingAudio(searchResult = result.takeIf { inThisCopy }) {
            beginNavigation(ReaderNavigationMethod.Bookmark) { position ->
                normaliseTocHref(position.href) == normaliseTocHref(result.href)
            }
            leaveReturnPoint(origin, JumpKind.MARK)
            setJumpOrigin(origin, landing = if (inThisCopy) { place -> normaliseTocHref(place.href) == normaliseTocHref(result.href) } else null)
            if (inThisCopy) {
                bookController.goToSearchResult(result)
            } else {
                result.totalProgression?.let { progression ->
                    viewModelScope.launch { bookController.goToTotalProgression(progression) }
                }
            }
            updateState { it.copy(isContentsVisible = !it.hasTextLayer && it.isContentsVisible && it.contentsDocked) }
        }
    }

    fun close(closeSource: ReaderCloseSource = ReaderCloseSource.CloseButton) {
        cancelListeningStart()
        // Leaving the reader must never wait on persistence or the network. The toolbar
        // arrow is the only visible way out and blocking here made it look dead. The work
        // runs on a NonCancellable coroutine so it still completes after navigation clears
        // this ViewModel (same pattern as AudiobookPlayerViewModel.close()); the sync
        // outbox holds the reading position even if the checkpoint below never runs.
        if (hasRequestedClose) return
        cancelPlaybackRestart()
        listeningStart.cancelEarlyPlay()
        contentsPick.close()
        finishNavigation(ProductOutcome.Cancelled)
        hasRequestedClose = true
        if (!hiddenListen) com.retro99.saved.ui.savedPagePercentages.readerClosed()
        if (!hiddenListen && isTtsControllerCreated) {
            val state = viewState.value
            val reading = state.currentPosition.takeIf { state.positionConflict == null && state.linkedResumeOffer == null }
            ttsController.readerClosing(reading?.href, reading?.progression)
        }
        stopSearchMeasuring()
        viewState.value.let { state ->
            ListeningStopped.readerClosing(
                listeningEnds = listeningEndsWithReader && when (state.listenSource) {
                    ListenSource.NARRATION -> (activeNarrationController as? AudioController)?.isPlayingThisBook() != true
                    ListenSource.DEVICE_VOICE -> !isTtsControllerCreated || !ttsController.isReadingThisBook()
                },
                wasListening = state.isListening && state.isReadingOn,
                book = StoppedListening(serverId, bookUuid, bookType, state.bookTitle, state.listenSource),
            )
        }
        openTracker.complete(ProductOutcome.Cancelled, "closed_before_content")
        usageSession.finish(UsageEndReason.Closed)
        // Kept for the statistics row; endRecapSession() clears it.
        val closedRecapSessionId = recapSessionId
        val readingDurationMs = statisticsTimer.finish() ?: 0L
        val endTime = nowMillis()
        saveStatisticsSession(readingDurationMs, endTime, closedRecapSessionId)
        endRecapSession()
        completeContinueReadingOpen(
            outcome = ContinueReadingOpenOutcome.Cancelled,
            reasonCode = ContinueReadingOpenReasonCode.ClosedBeforeContent,
        )
        currentBookTargetCheckpoint?.cancel()
        reportLastBookLaunchOutcome(
            outcome = NavigationAnalyticsEvent.LastBookLaunchOutcome.Cancelled,
            stage = "terminal",
            reasonCode = "closed_before_content",
        )
        keepSleepTimerForClosedReading()

        viewModelScope.launch(NonCancellable) {
            // Persist the final in-memory locator (and audio offset when available) after any
            // in-flight page checkpoint. The close navigation itself remains non-blocking.
            val finalPosition = saveCurrentPositionForClose()
            routineSyncScheduler.close()

            // Track book closed event with reading duration and progress
            val currentState = viewState.value
            val progressPercent = progressPercentOf(currentState.currentPosition?.totalProgression)

            if (closeWrites(hiddenListen).bookClosedEvent) {
                analytics.logEvent(
                    ReaderAnalyticsEvent.BookClosed(
                        bookUuid = bookUuid,
                        readingDurationMs = readingDurationMs,
                        progressPercent = progressPercent,
                    )
                )
            }

            // The reading session ended: move the other linked copies here too (slice 4).
            finalPosition?.let { position -> propagateToLinkedCopies(position) }

            // Update currently reading book if session was long enough (≥ 1 minute)
            // A hidden Listen never reads a minute in the reader, yet it is the reading this book gets once its voice played: the
            // card, the bubble and the widgets follow the saved target, so its close saves it at once (round 5, item 5). A Listen
            // whose voice never played (cancelled, failed) is no reading: it sets no target (round 6, item 3).
            if (
                (readingDurationMs >= MINIMUM_READING_DURATION_MS || (hiddenListen && (voicePlayed || currentState.isPlaying))) &&
                currentState.bookTitle.isNotEmpty() &&
                !currentBookTargetSaveState.hasSucceeded
            ) {
                persistCurrentBookTarget(entryPoint = if (hiddenListen) "hidden_listen_close" else "reader_close")
            }

            if (syncsAtClose(hiddenListen, positionSaved = finalPosition != null || restoredPositionSaveGuard.hasWritten)) {
                syncNowUseCase(
                    SyncRequest(
                        reason = SyncTriggerReason.READER_CHECKPOINT,
                        scope = SyncScope.Books(setOf(bookUuid)),
                        urgency = SyncUrgency.URGENT,
                    ),
                )
            }
        }

        onClose(closeSource)
    }

    /** The notice's action (QA-BUG-0724): back to the page the reader was on, and read from it. */
    private fun readFromWhereYouWere() {
        val was = viewState.value.playBackNotice?.readerWas ?: return
        cancelPlaybackRestart()
        updateState { it.copy(playBackNotice = null) }
        readFromJob?.cancel()
        readFromJob = viewModelScope.launch {
            val result = readFromWhereYouWere(
                readerWas = was,
                stop = { ttsController.stop() },
                goTo = { bookController.goToLocator(it) },
                awaitPage = { target ->
                    withTimeoutOrNull(JUMP_SETTLE_TIMEOUT_MS) {
                        bookController.currentLocator.first { shown -> pageShows(shown, target) }
                    } != null
                },
                awaitTouch = { bookController.pageTouches.first() },
                play = { togglePlayback() },
            )
            // The reader stays where the go-to left them; nothing reads (recorded in the evidence notes, QA-BUG-0724).
            if (result == ReadFromResult.DidNotLand) com.retro99.reader.ui.tts.TtsTrace.log("ui.readFromWhereYouWere", "result" to "didNotLand")
            if (playBackFailedMessage(result)) updateState { it.copy(showPlayBackFailed = true) }
        }
    }

    private var readFromJob: kotlinx.coroutines.Job? = null

    /** Toggles the active ReadAloud or TTS narration implementation. */
    private fun togglePlayback() {
        // Every early return below swallows a Play or Pause tap: say which one did (QA-BUG-3036, a Pause that paused nothing).
        val shown = viewState.value
        fun swallowed(by: String) = com.retro99.reader.ui.tts.TtsTrace.log(
            "ui.toggle.swallowed", "by" to by, "isPlaying" to shown.isReadingOn, "restartPending" to shown.isPlaybackRestartPending,
        )
        com.retro99.reader.ui.tts.TtsTrace.log("ui.toggle", "isPlaying" to shown.isReadingOn, "restartPending" to shown.isPlaybackRestartPending)
        if (cancelListeningStart()) return swallowed("listeningStart")
        if (listeningStart.cancelEarlyPlay()) return swallowed("earlyPlay")
        if (cancelPlaybackRestart()) return swallowed("playbackRestart")
        if (viewState.value.listenSource == ListenSource.DEVICE_VOICE) {
            val selectedVoice = viewState.value.ttsVoices
                .firstOrNull { voice -> voice.id == viewState.value.selectedTtsVoiceId }
            if (selectedVoice?.needsDownload == true) {
                openVoiceSettings()
                return
            }
        }
        enterListening()
        val state = viewState.value
        if (state.hasTextLayer && state.listenSource == ListenSource.NARRATION && !state.isTransportOn) {
            resumeRecordedListeningWithoutFollowing()
        } else requestPlayback()
    }

    /** Play or pause; after a chapter jump made while not playing, Play starts at its entry while the page shows it (RA-50). */
    private fun requestPlayback() {
        // A second tap while Play waits on the page check: the voice stays paused, as before the first.
        if (pausedChapterJump.cancelWaitingStart()) return com.retro99.reader.ui.tts.TtsTrace.log("ui.toggle.swallowed", "by" to "chapterJumpWait")
        val state = viewState.value
        if (state.listenSource == ListenSource.DEVICE_VOICE && deviceVoiceNeedsSetup(state)) {
            openVoiceSettings()
            return
        }
        if (!pausedChapterJump.isPending || state.listenSource != ListenSource.DEVICE_VOICE || state.isReadingOn) {
            pausedChapterJump.forget()
            // The device voice is asked for on behalf of the Listen request this reader belongs to, or of the user (no owner).
            val active = activeNarrationController
            startingAs(active, hiddenListenOwner) { active?.togglePlayback() }
            return
        }
        pausedChapterJump.startWhenChecked(
            scope = viewModelScope,
            check = {
                val page = viewState.value.currentPosition
                // Cannot tell counts as not on the page: Play then reads the page shown.
                pausedChapterJump.takeFor(page?.href, page?.progression) { anchor ->
                    bookController.checkSentenceVisibility(anchor).showsOnPage
                }
            },
            stillListening = { viewState.value.let { it.listenSource == ListenSource.DEVICE_VOICE && it.isListening } },
        ) { jump ->
            // Both starts are the hidden reader's own Play too, so they are asked for under its Listen request (round 8, item 2).
            val active = activeNarrationController
            if (jump == null) return@startWhenChecked startingAs(active, hiddenListenOwner) { active?.togglePlayback() } ?: Unit
            // As a jump while reading does: the chapter's first sentence, not the page's first.
            ttsController.stop()
            startingAs(ttsController, hiddenListenOwner) { ttsController.playFromChapterStart(jump) }
        }
    }

    private val castController: CastController? by lazy { runCatching { getKoin().get<CastController>() }.getOrNull() }
    private var castWatch: Job? = null

    /** Cast follows the open book: the controller reads its file, and its status and roster feed the Listen sheet. */
    private fun attachCast(bookUuid: String, filePath: String?) {
        val cast = castController ?: return
        castWatch?.cancel()
        castWatch = viewModelScope.launch {
            launch { cast.status.collect { status -> updateState { it.copy(castStatus = status) } } }
            launch { cast.roster.collect { roster -> updateState { it.copy(castRoster = roster) } } }
        }
        cast.narratorHint = viewState.value.selectedTtsVoiceId
        cast.attach(bookUuid, filePath)
    }

    private fun toggleCast() {
        val cast = castController ?: return
        cast.narratorHint = viewState.value.selectedTtsVoiceId
        cast.setEnabled(viewState.value.castStatus is CastStatus.Off)
    }

    private fun showCastVoices() {
        val cast = castController ?: return
        if (viewState.value.isVoiceSettingsVisible) stopTtsPreview()
        if (viewState.value.isListenSheetVisible) listeningStart.cancelEarlyPlay()
        val choices = cast.voiceChoices()
        updateState { it.openingCastVoices(choices) }
    }

    private fun openCastThisIs(href: String, before: String, quote: String) {
        val cast = castController ?: return
        viewModelScope.launch {
            val hit = cast.quoteAt(href, before, quote)
            updateState { it.copy(castThisIs = if (hit == null) CastThisIs.NoQuote else CastThisIs.Pick(hit)) }
        }
    }

    private fun chooseCastSpeaker(characterId: Long?, newName: String?) {
        val pick = viewState.value.castThisIs as? CastThisIs.Pick ?: return
        updateState { it.copy(castThisIs = null) }
        viewModelScope.launch { castController?.thisIs(pick.hit, characterId, newName?.trim()?.takeIf { it.isNotEmpty() }) }
    }

    private fun toggleAudioOnlyMode() {
        val isTurningOff = viewState.value.isAudioOnlyMode
        analytics.logEvent(
            FeatureUsed(
                feature = FeatureName.AudioOnlyMode,
                action = if (isTurningOff) FeatureAction.Disabled else FeatureAction.Enabled,
                screen = AppScreen.Reader,
            ),
        )
        updateState { it.copy(isAudioOnlyMode = !it.isAudioOnlyMode) }
        if (isTurningOff) {
            audioController.currentAudioLocator.value?.locator?.let { locator ->
                bookController.goToLocator(locator)
            }
        }
    }

    private var narrationSpanHref: String? = null
    private var narrationSpanFiles: List<String> = emptyList()
    private var narrationFileLengthsCache: List<Long>? = null

    private suspend fun narrationReadingOrder(): List<String> =
        viewState.value.bookSearchReadingOrder.ifEmpty { bookController.searchReadingOrder() }

    private fun narrationLengths(order: List<String>, timing: ListeningNarrationTiming): List<Long> =
        narrationFileLengthsCache ?: narrationFileLengths(order) { href -> timing.resource(href)?.clips }
            .also { narrationFileLengthsCache = it }

    /** The narration of the Contents chapter's other files around [audioHref], for the Listening bar (QA-BUG-NEW-user-email-4). */
    private suspend fun updateNarrationChapterSpan(audioHref: String) {
        val timing = readingNarrationTiming()
        val order = narrationReadingOrder()
        val files = contentsChapterFiles(viewState.value.tableOfContents, audioHref, 0.0, order)
        val around = if (timing == null || files == null) null else narrationAround(files, audioHref, order, narrationLengths(order, timing))
        if (narrationSpanHref != audioHref) return
        narrationSpanFiles = files.orEmpty()
        updateState { it.copy(narrationChapterBeforeMs = around?.first ?: 0L, narrationChapterAfterMs = around?.second ?: 0L) }
    }

    /** A seek on the chapter bar into another file of the chapter: narration starts at the sentence at that time there. */
    private fun seekInNarrationChapter(chapterMs: Long) {
        viewModelScope.launch {
            val timing = readingNarrationTiming() ?: return@launch
            val order = narrationReadingOrder()
            val (href, fragment) = narrationSeekTarget(
                narrationSpanFiles, order, narrationLengths(order, timing), { file -> timing.resource(file)?.clips }, chapterMs,
            ) ?: return@launch
            Logger.d(tag = "ParrotReaderPosition") { "chapter seek $chapterMs -> $href#$fragment" }
            audioController.playFromFragment(fragment.orEmpty(), href)
        }
    }

    private fun seekTo(audioTimestampMs: Long) {
        audioController.seekToAudioPosition(audioTimestampMs)
        updateState { it.copy(currentAudioPositionMs = audioTimestampMs) }
    }

    private fun setPlaybackSpeed(speed: Float) {
        val isTts = viewState.value.listenSource == ListenSource.DEVICE_VOICE
        activeNarrationController?.setPlaybackSpeed(speed)
        updatePublicationState { publicationState ->
            val updatedSettings = if (isTts) {
                publicationState.settings.copy(ttsRate = speed)
            } else {
                publicationState.settings.copy(playbackSpeed = speed)
            }
            publicationState.copy(settings = updatedSettings)
        }
        launchReaderSettingsUpdate(SettingChanged(SettingScope.Reader, "playback_speed", newValue = speed.toString())) { settings ->
            if (isTts) {
                settings.copy(ttsRate = speed)
            } else {
                settings.copy(playbackSpeed = speed)
            }
        }
    }

    private fun startSleepTimer(durationMs: Long) {
        analytics.logEvent(sleepTimerStarted(sleepTimerLengthBucket(durationMs)))
        updateState { it.copy(sleepAtChapterEnd = false) }
        sleepTimer.start(durationMs)
    }

    private fun startCustomSleepTimer(minutes: Int) {
        analytics.logEvent(sleepTimerStarted(sleepTimerLengthBucket(minutes * SleepTimer.MS_PER_MINUTE)))
        updateState { it.copy(sleepAtChapterEnd = false) }
        sleepTimer.startCustom(minutes)
    }

    /** The reader's view of the app's one timer, which goes on when this reader closes. */
    private fun observeSleepTimer() {
        sleepTimer.state.onEach { timer ->
            updateState {
                it.copy(
                    sleepTimerRemainingMs = timer?.remainingMs,
                    sleepTimerChosenMs = timer?.chosenMs,
                    showSleepTimerWarningPrompt = timer?.warning == true,
                    sleepCustomMinutes = sleepTimer.lastCustomMinutes,
                )
            }
        }.launchIn(viewModelScope)
        var hadPanelTimer = false
        sleepTimer.chapterEndSession.onEach { session ->
            val thisBook = session != null && session.serverId == serverId && session.bookUuid == bookUuid
            if (thisBook || hadPanelTimer) updateState { it.copy(sleepAtChapterEnd = thisBook) }
            hadPanelTimer = thisBook
        }.launchIn(viewModelScope)
    }

    /**
     * "End of ch." (RA-39): reading pauses after the chapter's last sentence, whatever the
     * sentences' estimated length; the sheet's "Pauses in" is the time left in the chapter.
     */
    private fun sleepAtChapterEnd(isNew: Boolean = true) {
        if (isNew) {
            analytics.logEvent(sleepTimerStarted("end_of_chapter"))
        }
        sleepTimer.cancel()
        updateState { it.copy(sleepAtChapterEnd = true) }
    }

    /** Asked at a chapter's end: true, once, when "End of ch." runs. */
    private fun takeSleepAtChapterEnd(): Boolean {
        val appTimer = sleepTimer.chapterEndSession.value
            ?.takeIf { it.serverId == serverId && it.bookUuid == bookUuid }
        if (appTimer != null && sleepTimer.takeChapterEnd(appTimer)) return true
        if (!viewState.value.sleepAtChapterEnd) return false
        updateState { it.copy(sleepAtChapterEnd = false) }
        return true
    }

    /** Read aloud goes on after the reader closes (RA-11), so a waiting "End of ch." goes with it. */
    private fun keepSleepTimerForClosedReading() {
        if (!viewState.value.sleepAtChapterEnd || sleepTimer.keepChapterEnd(serverId, bookUuid)) return
        if (isTtsControllerCreated && viewState.value.listenSource == ListenSource.DEVICE_VOICE) {
            ttsController.keepSleepTimerAfterClose(KeptSleepTimer(atChapterEnd = true))
        }
    }

    private fun cancelSleepTimer() {
        if (viewState.value.sleepTimerRemainingMs != null || viewState.value.sleepAtChapterEnd) {
            analytics.logEvent(
                FeatureUsed(FeatureName.SleepTimer, FeatureAction.Cancelled, AppScreen.Reader),
            )
        }
        sleepTimer.cancel()
        updateState { it.copy(sleepAtChapterEnd = false) }
    }

    private fun setHighlightColor(colorArgb: Int) {
        analytics.logEvent(FeatureUsed(FeatureName.Highlights, FeatureAction.Changed, AppScreen.Reader))
        updatePublicationState { publicationState ->
            publicationState.copy(
                settings = publicationState.settings.copy(highlightColor = colorArgb),
            )
        }
        launchReaderSettingsUpdate { settings -> settings.copy(highlightColor = colorArgb) }
    }

    /** [changed] is sent once the update has changed and stored the settings, never on the attempt. */
    private fun launchReaderSettingsUpdate(
        changed: SettingChanged? = null,
        update: (ReaderSettingsDomainModel) -> ReaderSettingsDomainModel,
    ) {
        viewModelScope.launch {
            saveReaderSettingsUpdate(changed, update)
        }
    }

    private suspend fun saveReaderSettingsUpdate(
        changed: SettingChanged? = null,
        update: (ReaderSettingsDomainModel) -> ReaderSettingsDomainModel,
    ) {
        readerSettingsSaveMutex.withLock {
            val currentSettings = getReaderSettingsUseCase().first()
            persistReaderSettingsUpdateFromReader(
                currentSettings = currentSettings,
                update = update,
                saveSettings = { settings -> saveReaderSettingsUseCase(settings) },
                analytics = analytics,
                onStored = { changed?.let(analytics::logEvent) },
            )
        }
    }

    /** Skips forward by 10 seconds for ReadAloud or by one sentence for TTS. */
    @Suppress("UNUSED_PARAMETER")
    private fun skipForward(milliseconds: Long) {
        analytics.logEvent(ReaderAnalyticsEvent.SkipForward(bookUuid = bookUuid))
        activeNarrationController?.skipForward()
    }

    /** Skips backward by 10 seconds for ReadAloud or by one sentence for TTS. */
    @Suppress("UNUSED_PARAMETER")
    private fun skipBackward(milliseconds: Long) {
        analytics.logEvent(ReaderAnalyticsEvent.SkipBackward(bookUuid = bookUuid))
        activeNarrationController?.skipBackward()
    }

    /**
     * Updates the current audio position from the navigator.
     * Called by the View when the navigator reports position changes.
     * Position is only updated if positionMs is not null (null means position not yet known).
     * Duration is always updated if available.
     */
    private fun updateAudioPosition(positionMs: Long?, totalDurationMs: Long?) {
        if (positionMs != null) noteReadAloudProgress()
        updateState {
            it.copy(
                currentAudioPositionMs = positionMs ?: it.currentAudioPositionMs,
                totalDurationMs = totalDurationMs ?: it.totalDurationMs,
            )
        }
    }

    /**
     * Updates the playing state from the navigator.
     * Called when the audio controller reports playback state changes.
     */
    private fun updatePlayingState(isPlaying: Boolean) {
        playbackReporter.report(isPlaying)

        updateState { it.copy(isPlaying = isPlaying) }
        // Playback turns pages on its own; those turns are not pages the reader read.
        readingSpeedTracker.setListening(isPlaying)
        if (bookOpenedTimestamp > 0L) statisticsTimer.setActive(isReaderVisible || isPlaying)
        if (!isPlaying) {
            saveCurrentAudioPosition()
        }
    }

    private fun observeNarrationPlaybackState(controller: NarrationController) {
        // Both engines can be observed on a book that has narration and device voice; only the
        // active one may drive the shared playback state.
        controller.isPlaying
            .distinctUntilChanged()
            .filter { activeNarrationController === controller }
            .onEach { isPlaying -> updatePlayingState(isPlaying) }
            .launchIn(viewModelScope)

        controller.isSessionActive
            .distinctUntilChanged()
            .filter { activeNarrationController === controller }
            .onEach { running -> updateState { state -> state.copy(isSessionRunning = running) } }
            .launchIn(viewModelScope)

        controller.isLoading
            .distinctUntilChanged()
            .filter { activeNarrationController === controller }
            .onEach { isLoading ->
                updateState { state -> state.copy(isNarrationLoading = isLoading) }
            }
            .launchIn(viewModelScope)

        controller.isPlaybackStartPending
            .distinctUntilChanged()
            .filter { activeNarrationController === controller }
            .onEach { isPending ->
                updateState { state -> state.copy(isNarrationStartPending = isPending) }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Saves the current audio position to persistence.
     * This is called when playback is paused.
     */
    private fun saveCurrentAudioPosition() {
        viewModelScope.launch {
            saveCurrentAudioPositionSync()?.let { position -> propagateToLinkedCopies(position) }
        }
    }

    /**
     * Saves the current audio position to persistence synchronously.
     * This is called when the reader is closed to ensure the position is saved
     * before navigation occurs.
     */
    /** @return the position submitted for saving, or null when nothing was saved. */
    private suspend fun saveCurrentAudioPositionSync(): PositionDomainModel? {
        val currentState = viewState.value
        if (currentState.positionConflict != null || currentState.linkedResumeOffer != null) return null
        val pagePosition = currentState.currentPosition ?: return null
        if (currentState.listenSource != ListenSource.NARRATION) return null
        val currentPosition = narrationPlaceToSave(pagePosition, currentState)
        val audioPositionMs = narrationSaveTime(currentPosition.href, audioTimeHref, currentState.currentAudioPositionMs)
            ?: return null
        if (hiddenListen && !restoredPositionSaveGuard.movedOnSinceLastWrite(currentPosition)) return null
        if (!restoredPositionSaveGuard.shouldSave(currentPosition, audioPositionMs)) return null

        restoredPositionSaveGuard.wrote(currentPosition)
        val position = createPositionDomainModel(currentPosition, audioPositionMs)
        Logger.d(tag = "ParrotReaderPosition") { "save: submit ${position.locatorHref} ${position.progression} total=${position.totalProgression}" }
        positionSaveCoordinator.submit(positionWrite(position))
        return position
    }

    /**
     * Narration's own chapter when it played on past the page shown, the screen off (QA-BUG-NEW-user-email-1,
     * [narrationAheadHref]); else [page]. The text place inside that chapter is unknown, so only the chapter and its time go.
     */
    private fun narrationPlaceToSave(page: PositionUiModel, state: ReaderViewState): PositionUiModel {
        val href = narrationAheadHref(page.href, audioTimeHref, state.currentAudioPositionMs, syncCoordinator.recordedAway.value)
            ?: return page
        Logger.d(tag = "ParrotReaderPosition") { "narration ahead of page=${page.href}: saving $href at ${state.currentAudioPositionMs}" }
        return page.copy(href = href, progression = null, position = null, cssSelector = null, textAnchor = null)
    }

    /** @return the final position saved, or null when there was none. */
    private suspend fun saveCurrentPositionForClose(): PositionDomainModel? {
        val currentState = viewState.value
        if (currentState.positionConflict != null || currentState.linkedResumeOffer != null) return null
        val pagePosition = currentState.currentPosition ?: return null
        val narrating = currentState.isReadAloud && currentState.listenSource == ListenSource.NARRATION
        // Only while narration plays: a page turned back after a pause is the person's place (QA-BUG-0107).
        val currentPosition = if (narrating && currentState.isPlaying) narrationPlaceToSave(pagePosition, currentState) else pagePosition
        val audioPositionMs = narrationSaveTime(currentPosition.href, audioTimeHref, currentState.currentAudioPositionMs)
            .takeIf { narrating }
        // A hidden reader writes a place at close only when read aloud moved it from the one written or stored (round 5, item 1).
        if (hiddenListen && !restoredPositionSaveGuard.movedOnSinceLastWrite(currentPosition)) return null
        if (!restoredPositionSaveGuard.shouldSave(currentPosition, audioPositionMs)) return null
        restoredPositionSaveGuard.wrote(currentPosition)
        val position = createPositionDomainModel(currentPosition, audioPositionMs)
        Logger.d(tag = "ParrotReaderPosition") { "save: close ${position.locatorHref} ${position.progression} total=${position.totalProgression}" }
        positionSaveCoordinator.saveForClose(positionWrite(position))
        return position
    }

    /**
     * Moves the other linked copies to where reading stopped, when the translation is
     * reliable (P5). Never blocks or fails the reader.
     */
    private suspend fun propagateToLinkedCopies(position: PositionDomainModel) {
        if (viewState.value.linkedResumeOffer != null || viewState.value.positionConflict != null) {
            return
        }
        try {
            propagateToLinkedCopiesUseCase(
                serverId = serverId,
                bookUuid = bookUuid,
                position = position.copy(observedAt = Clock.System.now().toString()),
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            analytics.logException(exception, DiagnosticContext(screen = "reader", operation = "update_linked_copies", outcome = "failed"))
        }
    }

    override fun onCleared() {
        listeningStart.cancelEarlyPlay()
        // A hidden Listen cancelled while its voice was turning on: the voice goes with the reader (round 4, item 5).
        if (stopsVoiceWhenCleared(hiddenListen, hasRequestedClose, viewState.value.isListening)) {
            com.retro99.reader.ui.tts.TtsTrace.log("ui.hiddenListenCleared", "stopsVoice" to true)
            stopListening()
        }
        // A finished export nobody saved: viewModelScope is ending, so the delete is not launched there.
        (currentViewState().chapterAudioExport as? ChapterAudioExportState.Ready)
            ?.takeIf { chapterExportSaveGuard.mayDeleteWhenCleared(it.file) }
            ?.let { discardChapterAudioExport(it.file) }
        finishNavigation(ProductOutcome.Cancelled)
        openTracker.complete(ProductOutcome.Cancelled, "reader_cleared")
        usageSession.finish(UsageEndReason.Cleared)
        saveStatisticsSession(statisticsTimer.finish() ?: 0L, nowMillis(), recapSessionId)
        // Left without close(): still end the recap session.
        endRecapSession()
        currentBookTargetCheckpoint?.cancel()
        bookWordsJob?.cancel()
        routineSyncScheduler.close()
        comicController?.close()
        keepSleepTimerForClosedReading()
        if (listeningEndsWithReader && isTtsControllerCreated) ttsController.readerClosed()
        super.onCleared()
        if (hasReaderScopeHold) readerScopeLease.release(bookUuid)
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun startRecapSession(
        serverId: String,
        bookUuid: String,
        position: PositionUiModel?,
        bookLanguage: String?,
    ) {
        if (recapSessionId != null || !closeWrites(hiddenListen).recap) return
        val sessionId = Uuid.random().toString()
        recapSessionId = sessionId
        recapSessionRecorder.onSessionStarted(
            sessionId = sessionId,
            serverId = serverId,
            bookId = bookUuid,
            startPosition = position.toRecapPosition(),
            chapter = position?.let { RecapChapter(it.chapterIndex, it.title) },
            language = RecapLanguages.resolve(bookLanguage, Locale.current.language),
        )
        viewModelScope.launch {
            try {
                startRecapCapture(sessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Unreadable consent means no consent: stop capturing.
                recapCapture?.stop()
            }
        }
    }

    /** Capture runs only with consent, and stops for good if it's withdrawn. */
    private suspend fun startRecapCapture(sessionId: String) {
        if (!recapSettings.isCloudRecapsEnabled()) return
        if (recapSessionId != sessionId || recapCapture != null) return
        val capture = ReaderRecapCapture(
            sessionId = sessionId,
            recorder = recapSessionRecorder,
            scope = viewModelScope,
            readVisibleText = { bookController.getVisibleTextRange() },
        )
        recapCapture = capture
        capture.setForeground(isReaderVisible)
        viewState
            .map { state ->
                val deviceVoice = state.listenSource == ListenSource.DEVICE_VOICE
                // Extraction and synthesis gaps are still read-aloud, not reading.
                val readAloudActive = deviceVoice &&
                    (state.isNarrationLoading || state.isNarrationStartPending)
                Triple(
                    state.isPlaying || readAloudActive,
                    deviceVoice,
                    state.positionConflict != null || state.linkedResumeOffer != null,
                )
            }
            .distinctUntilChanged()
            .onEach { (playing, deviceVoice, prompted) ->
                capture.setPlayback(playing, deviceVoice)
                capture.setBlocked(prompted)
            }
            .launchIn(viewModelScope)
        viewState.value.currentPosition
            ?.toRecapPage(viewState.value.chapterInfo?.currentPage)
            ?.let { capture.onPageShown(it) }
        recapSettings.observeCloudRecapsEnabled().first { enabled -> !enabled }
        capture.stop()
    }

    private fun setReaderVisible(visible: Boolean) {
        if (isReaderVisible && !visible) usageSession.checkpoint(UsageEndReason.Background)
        isReaderVisible = visible
        refreshProductUsage()
        if (bookOpenedTimestamp > 0L) {
            statisticsTimer.setActive(visible || viewState.value.isPlaying)
        }
        recapCapture?.setForeground(visible)
        // Hidden page, app in the background: what is read so far must outlive a reload or a kill.
        if (!visible) openReadingSession.checkpoint()
    }

    private fun currentUsageMode(): UsageMode = when {
        !viewState.value.isPlaying -> UsageMode.Reading
        viewState.value.listenSource == ListenSource.DEVICE_VOICE -> UsageMode.Tts
        else -> UsageMode.ReadAloud
    }

    private fun refreshProductUsage() {
        val state = viewState.value
        val blocked = state.positionConflict != null || state.linkedResumeOffer != null || state.error != null
        val loading = state.isListening && (state.isNarrationLoading || state.isNarrationStartPending)
        val active = contentReady && !hasRequestedClose && !blocked && !loading && (isReaderVisible || state.isPlaying)
        usageSession.update(
            mode = currentUsageMode().takeIf { active },
            foreground = isReaderVisible,
            buffering = contentReady && !blocked && loading,
            listeningMode = if (state.listenSource == ListenSource.DEVICE_VOICE) UsageMode.Tts else UsageMode.ReadAloud,
        )
    }

    private fun observeProductUsage() {
        viewState.map { state ->
            listOf(state.isPlaying, state.isNarrationLoading, state.isNarrationStartPending,
                state.isListening, state.positionConflict != null, state.linkedResumeOffer != null, state.error != null,
                state.listenSource == ListenSource.DEVICE_VOICE)
        }.distinctUntilChanged().onEach { refreshProductUsage() }.launchIn(viewModelScope)
        viewModelScope.launch {
            while (true) {
                delay(30_000L)
                usageSession.checkpoint()
            }
        }
    }

    private fun startStatisticsSession() {
        if (!closeWrites(hiddenListen).statistics) return
        bookOpenedTimestamp = nowMillis()
        statisticsTimer.setActive(isReaderVisible)
        // Its own entry at once, so a hide in the first instant keeps it; then what others left.
        if (statisticsSessionId == null) statisticsSessionId = openReadingSession.open(statisticsSessionSoFar)
        viewModelScope.launch { openReadingSession.saveLeft() }
    }

    private fun statisticsSession(durationMs: Long, endTime: Long, recapId: String?): ReadingSessionDomainModel? {
        val state = viewState.value
        if (bookOpenedTimestamp <= 0L || durationMs <= 0L || state.bookTitle.isEmpty()) return null
        val comic = comicController != null
        // A comic has no words: no speed, and its pages read are its forward turns.
        val speed = sessionReadingSpeed(comic, readingSpeedTracker.establishedReadingSpeedWpm.value, state.currentSettings?.readingSpeedWpm)
        val pagesRead = if (comic) comicPagesRead else readingSpeedTracker.sessionPagesRead()
        return ReadingSessionDomainModel(
            id = 0,
            bookUuid = bookUuid,
            bookTitle = state.bookTitle,
            bookType = state.bookType,
            startTime = bookOpenedTimestamp,
            endTime = endTime,
            durationMs = durationMs,
            pagesRead = pagesRead.takeIf { pages -> pages > 0 },
            startProgression = null,
            endProgression = state.currentPosition?.totalProgression,
            readingSpeedWpm = speed,
            recapSessionId = recapId,
        )
    }

    private fun saveStatisticsSession(durationMs: Long, endTime: Long, recapId: String?) {
        val id = statisticsSessionId ?: return
        statisticsSessionId = null
        val session = statisticsSession(durationMs, endTime, recapId)
        // Undispatched: the final session is kept before this ViewModel or the process can go.
        viewModelScope.launch(NonCancellable, start = CoroutineStart.UNDISPATCHED) {
            openReadingSession.close(id, session).onFailure { error -> error.log(analytics, DiagnosticContext(screen = "reader", operation = "save_statistics", outcome = "failed")) }
        }
    }

    private fun endRecapSession() {
        val sessionId = recapSessionId ?: return
        recapSessionId = null
        val summary = recapCapture?.stop()
        recapCapture = null
        recapSessionRecorder.onSessionEnded(
            sessionId = sessionId,
            endPosition = viewState.value.currentPosition.toRecapPosition(),
            lastSentence = summary?.lastSentence,
            activeReadingMs = summary?.activeReadingMs
                ?: (nowMillis() - bookOpenedTimestamp).coerceAtLeast(0L),
        )
    }

    private fun PositionUiModel.toRecapPage(chapterPage: Int?): RecapPage? {
        if (href.isEmpty()) return null
        return RecapPage(
            href = href.substringBefore('#'),
            chapter = RecapChapter(chapterIndex, title),
            position = toRecapPosition(),
            chapterPage = chapterPage,
        )
    }

    private fun PositionUiModel?.toRecapPosition(): RecapPosition = RecapPosition(
        href = this?.href?.takeIf { it.isNotEmpty() },
        progression = this?.progression,
        totalProgression = this?.totalProgression,
    )

    private fun scheduleCurrentBookTargetCheckpoint() {
        if (hasRequestedClose || bookOpenedTimestamp <= 0L) return

        currentBookTargetCheckpoint?.cancel()
        currentBookTargetCheckpoint = CurrentBookTargetCheckpoint(
            scope = viewModelScope,
            delayMillis = MINIMUM_READING_DURATION_MS,
            onCheckpointDue = {
                if (!hasRequestedClose) {
                    persistCurrentBookTarget(entryPoint = "reading_duration_threshold")
                }
            },
        ).also(CurrentBookTargetCheckpoint::start)
    }

    private fun persistCurrentBookTarget(entryPoint: String): Boolean {
        val currentState = viewState.value
        if ((bookOpenedTimestamp <= 0L && !hiddenListen) || currentState.bookTitle.isEmpty()) return false

        val succeeded = persistCurrentBookTarget(
            analytics = analytics,
            target = CurrentlyReadingDomainModel(
                serverId = serverId,
                bookUuid = bookUuid,
                bookType = currentState.bookType,
                bookTitle = currentState.bookTitle,
                coverUrl = currentState.bookCoverUrl,
                totalProgression = currentState.currentPosition?.totalProgression,
            ),
            entryPoint = entryPoint,
            isRetry = currentBookTargetSaveState.isRetry,
            persist = setCurrentlyReadingUseCase::invoke,
        )
        currentBookTargetSaveState.recordResult(succeeded)
        return succeeded
    }

    private companion object {
        /** Delay before refreshing chapter page info to allow WebView to re-layout */
        private const val CHAPTER_PAGE_INFO_REFRESH_DELAY_MS = 300L

        /** Interval for updating the current time display (1 minute) */
        private const val TIME_UPDATE_INTERVAL_MS = 60_000L

        /** Minimum reading duration to update "currently reading" book (1 minute) */
        private const val MINIMUM_READING_DURATION_MS = 60_000L
        private const val READER_NAVIGATION_TIMEOUT_MS = 10_000L
        private const val JUMP_SETTLE_TIMEOUT_MS = 2_000L
        // Two chapter-ready waits: the hand-over's page and the voice's start.
        private const val PICK_WAITS_FOR_VOICE_MS = 2 * READ_ALOUD_CHAPTER_READY_TIMEOUT_MS + 2_000L
        private const val ANCHOR_STARTS_TRIES = 5
        private const val ANCHOR_STARTS_WAIT_MS = 400L


    }
}

/** Ends a scan early at the spoiler boundary or the result limit; not a failure. */
private class SearchScanStopped : Exception()

/**
 * Whether a jump (chapter, bookmark, search result) stops the audio and starts it again where
 * the reader lands. Nothing is audible in a slow voice's (Kokoro's) gap between sentences, nor
 * between chapters, where the session has ended and the next chapter is still loading; a
 * jump there still belongs to a listening session (Previous in that pause left it paused).
 */
internal fun jumpRestartsAudio(state: ReaderViewState, wasHandingOverChapter: Boolean): Boolean =
    state.isListening && (state.isReadingOn || wasHandingOverChapter)

/**
 * RA-41: a Contents pick while the device voice reads, or hands over to its next chapter,
 * moves only the page; the voice reads on. Narration still restarts where the reader lands.
 */
internal fun contentsPickMovesOnlyPage(state: ReaderViewState, isHandingOverChapter: Boolean): Boolean =
    state.isListening && state.listenSource == ListenSource.DEVICE_VOICE && (state.isReadingOn || isHandingOverChapter)

/**
 * In the hand-over gap the voice still needs the next chapter's page to read it, so the
 * picked page waits until the voice speaks; a page moved earlier stopped the hand-over.
 */
internal fun contentsPickWaitsForVoice(state: ReaderViewState, isHandingOverChapter: Boolean): Boolean =
    isHandingOverChapter || (state.isNarrationStartPending && !state.isPlaying)

internal fun sleepTimerStarted(lengthBucket: String) = FeatureUsed(
    feature = FeatureName.SleepTimer,
    action = FeatureAction.Started,
    screen = AppScreen.Reader,
    option = lengthBucket,
)

/** The sleep timer's length as a bounded bucket, never the exact time. */
internal fun sleepTimerLengthBucket(durationMs: Long): String {
    val minutes = durationMs / 60_000L
    return when {
        minutes <= 15 -> "up_to_15_min"
        minutes <= 30 -> "up_to_30_min"
        minutes <= 60 -> "up_to_60_min"
        else -> "over_60_min"
    }
}

/** A session's words per minute: none for a comic; else measured, the settings' speed, or the one default. */
internal fun sessionReadingSpeed(comic: Boolean, measuredWpm: Int?, settingsWpm: Int?): Int? =
    if (comic) null else measuredWpm ?: settingsWpm ?: ReaderSettingsDomainModel.DEFAULT_READING_SPEED_WPM
