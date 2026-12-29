package com.retro99.reader.ui.reader

import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ReaderAnalyticsEvent
import com.retro99.books.domain.model.BookType
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.usecase.ObserveAppliedPositionUseCase
import com.retro99.reader.domain.usecase.SaveReadingProgressUseCase
import com.retro99.reader.domain.usecase.SetCurrentlyReadingUseCase
import com.retro99.reader.ui.di.InitialAudioPosition
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.di.ReaderScopeLease
import com.retro99.reader.ui.model.AudioLocatorState
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.toUiModel
import com.retro99.reader.ui.navigator.AudioController
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PagedTocAnchorRead
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.TtsController
import com.retro99.reader.ui.navigator.TtsPlaybackAction
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import com.retro99.reader.ui.navigator.TtsPlaybackOperation
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.statistics.domain.OpenReadingSession
import com.retro99.sync.domain.usecase.SyncNowUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.logger.Level
import org.koin.core.scope.Scope
import org.koin.mp.KoinPlatform
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Round 5, item 5: the real ReaderViewModel's close(), built on relaxed mocks of its (some fifty) collaborators, in hidden mode
 * (Home's Listen) and as the user sees it. A hidden reader is no reading session: no statistics, no BookClosed event, a place
 * saved only when read aloud moved it (item 1), and an urgent sync only when a place was saved.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HiddenReaderCloseTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private class Rig(hidden: Boolean) {
        val analytics = mockk<Analytics>(relaxed = true)
        val saveProgress = mockk<SaveReadingProgressUseCase>(relaxed = true)
        val syncNow = mockk<SyncNowUseCase>(relaxed = true)
        val statistics = mockk<OpenReadingSession>(relaxed = true)
        val currentlyReading = mockk<SetCurrentlyReadingUseCase>(relaxed = true)
        val appliedPositions = MutableSharedFlow<PositionDomainModel>()
        val observeApplied = mockk<ObserveAppliedPositionUseCase> {
            every { this@mockk("server", "book", any()) } returns appliedPositions
        }
        val closes = mutableListOf<ReaderCloseSource>()
        val saved = mutableListOf<PositionDomainModel>()
        val prefs = InMemoryPreferences()
        var activeProfile = "reader-profile"
        val vm: ReaderViewModel

        init {
            coEvery { saveProgress(capture(saved)) } returns Ok(Unit)
            vm = ReaderViewModel(
                serverId = "server", bookUuid = "book", bookType = BookType.EBOOK, isLastBookOnLaunch = false,
                onClose = { closes += it }, onSettingsClick = {}, onManageCloudStorage = {}, readerOpenTrace = ReaderOpenTrace(null, null),
                linkedResumeResolved = false, onComparePositions = {}, onOpenCloudUploadConsent = {}, onOpenDropbox = {},
                initializeReaderUseCase = mockk(relaxed = true), serverRegistry = mockk(relaxed = true),
                saveReadingProgressUseCase = saveProgress, resolvePositionConflictUseCase = mockk(relaxed = true),
                getReadingProgressWithConflictUseCase = mockk(relaxed = true), findLinkedResumeUseCase = mockk(relaxed = true),
                resolveLinkedResumeUseCase = mockk(relaxed = true), observeAppliedPositionUseCase = observeApplied,
                observeArrivedPositionUseCase = mockk(relaxed = true), propagateToLinkedCopiesUseCase = mockk(relaxed = true),
                getReaderSettingsUseCase = mockk(relaxed = true), getCustomReaderFontsUseCase = mockk(relaxed = true),
                saveReaderSettingsUseCase = mockk(relaxed = true), openReadingSession = statistics, syncNowUseCase = syncNow,
                setCurrentlyReadingUseCase = currentlyReading, observeBookSavedItemsUseCase = mockk(relaxed = true),
                saveSavedItemsUseCase = mockk(relaxed = true), deleteSavedItemUseCase = mockk(relaxed = true),
                restoreSavedItemUseCase = mockk(relaxed = true), observeSavedSyncStateUseCase = mockk(relaxed = true),
                observeLinkedCopiesUseCase = mockk { every { this@mockk(any(), any()) } returns emptyFlow() },
                resolveSavedBookUseCase = mockk(relaxed = true), fileSharer = mockk(relaxed = true), dictionaryService = mockk(relaxed = true),
                textHandoff = mockk(relaxed = true), lookupSettings = mockk(relaxed = true), sentenceTranslator = mockk(relaxed = true),
                languageModeSettings = mockk(relaxed = true), pendingSavedJump = mockk(relaxed = true), publicationService = mockk(relaxed = true),
                analytics = analytics, sleepTimer = mockk(relaxed = true), productUsage = mockk(relaxed = true),
                supertonicTermsStore = mockk(relaxed = true), getUserPreferenceUseCase = mockk(relaxed = true),
                saveUserPreferenceUseCase = mockk(relaxed = true), preferences = prefs,
                userRegistry = mockk { every { getActiveProfileIdOrDefault() } answers { activeProfile } }, recapSessionRecorder = mockk(relaxed = true),
                recapSettings = mockk(relaxed = true), recapRepository = mockk(relaxed = true),
                installationDeviceIdentity = InstallationDeviceIdentity { SourceDeviceIdentity("reader-device") },
                epubPageListReader = mockk(relaxed = true),
                epubTextReader = mockk(relaxed = true), bookXRay = mockk(relaxed = true), askSettings = mockk(relaxed = true),
                askEngine = mockk(relaxed = true), bookLengths = mockk(relaxed = true), chapterAudioEncoder = null,
            )
            if (hidden) vm.markHiddenListen()
            openPublication()
        }

        /** The book is open: the state that holds the reader's current place exists (round 6: the report of read aloud reads it). */
        private fun openPublication() {
            val update = ReaderViewModel::class.java.superclass.getDeclaredMethod("updateState", kotlin.jvm.functions.Function1::class.java)
                .also { it.isAccessible = true }
            val change: (ReaderViewState) -> ReaderViewState = {
                it.copy(publicationState = PublicationState(publication = null, settings = mockk(relaxed = true), position = null))
            }
            update.invoke(vm, change)
        }

        private fun method(name: String, args: Int) = ReaderViewModel::class.java.declaredMethods.first { it.name == name && it.parameterCount == args }
            .also { it.isAccessible = true }

        /** The reader opened a book: the session the statistics count starts (as the open does). */
        fun startStatistics() { method("startStatisticsSession", 0).invoke(vm) }

        /** The page the reader reports ([position] as the book controller's locator would). */
        fun page(position: PositionUiModel) { method("updatePosition", 1).invoke(vm, position) }

        /** The book opened and gave its title (the state the target of "Continue reading" is made from). */
        fun bookOpened(title: String) {
            val update = ReaderViewModel::class.java.superclass.getDeclaredMethod("updateState", kotlin.jvm.functions.Function1::class.java)
                .also { it.isAccessible = true }
            val change: (ReaderViewState) -> ReaderViewState = { it.copy(bookTitle = title) }
            update.invoke(vm, change)
        }

        /** The voice is asked for and not playing yet (the start is pending). */
        fun startPending() {
            val update = ReaderViewModel::class.java.superclass.getDeclaredMethod("updateState", kotlin.jvm.functions.Function1::class.java)
                .also { it.isAccessible = true }
            val change: (ReaderViewState) -> ReaderViewState = { it.copy(isListening = true, isNarrationStartPending = true) }
            update.invoke(vm, change)
        }

        fun observeBookNavigation() { method("observeBookLocationChanges", 0).invoke(vm) }

        fun observeAppliedPositions() { method("observeAppliedPositions", 0).invoke(vm) }

        fun showChapters(chapters: List<String>, anchors: FileAnchorStarts? = null) {
            val update = ReaderViewModel::class.java.superclass.getDeclaredMethod("updateState", kotlin.jvm.functions.Function1::class.java)
                .also { it.isAccessible = true }
            val change: (ReaderViewState) -> ReaderViewState = { state ->
                state.copy(tableOfContents = chapters.map { TocItemUiModel(it, it) }, tocAnchorStarts = anchors)
            }
            update.invoke(vm, change)
        }

        fun setActiveRecordedNarration(audio: AudioController) {
            val update = ReaderViewModel::class.java.superclass.getDeclaredMethod("updateState", kotlin.jvm.functions.Function1::class.java)
                .also { it.isAccessible = true }
            val publication = mockk<EpubPublication> { every { hasMediaOverlays } returns true }
            val change: (ReaderViewState) -> ReaderViewState = { state ->
                state.copy(
                    bookType = BookType.READALOUD,
                    publicationState = state.publicationState?.copy(publication = publication),
                    activeSource = ListenSource.NARRATION,
                    isTtsReadAloud = true,
                    isListening = true,
                )
            }
            update.invoke(vm, change)
            ReaderViewModel::class.java.getDeclaredField("activeNarrationController")
                .also { it.isAccessible = true }
                .set(vm, audio)
        }

        fun observePlayingNarration(audio: AudioController) {
            setActiveRecordedNarration(audio)
            method("observeNarrationPlaybackState", 1).invoke(vm, audio)
        }

        fun reportNarrationTime(href: String, time: Long) {
            ReaderViewModel::class.java.getDeclaredField("audioTimeHref").also { it.isAccessible = true }.set(vm, href)
            val update = ReaderViewModel::class.java.superclass.getDeclaredMethod("updateState", kotlin.jvm.functions.Function1::class.java)
                .also { it.isAccessible = true }
            val change: (ReaderViewState) -> ReaderViewState = { it.copy(currentAudioPositionMs = time) }
            update.invoke(vm, change)
        }

        fun restoredNarrationPosition(position: PositionDomainModel): InitialAudioPosition {
            ReaderViewModel::class.java.getDeclaredField("openedPlace").also { it.isAccessible = true }.set(vm, position)
            val update = ReaderViewModel::class.java.superclass.getDeclaredMethod("updateState", kotlin.jvm.functions.Function1::class.java)
                .also { it.isAccessible = true }
            val change: (ReaderViewState) -> ReaderViewState = {
                it.copy(publicationState = it.publicationState?.copy(position = position.toUiModel()))
            }
            update.invoke(vm, change)
            val scope = method("getReaderScope", 0).invoke(vm) as Scope
            // This dependency is declared when the reader opens, outside Koin's static graph.
            val lookup = Scope::class.java.methods.single { it.name == "get" && it.parameterCount == 3 }
            return lookup.invoke(scope, InitialAudioPosition::class, null, null) as InitialAudioPosition
        }

        fun observeDeviceVoice(voice: TtsController) {
            // These are the playback steps the view model runs after loading a text book.
            ReaderViewModel::class.java.getDeclaredField("activeNarrationController")
                .also { it.isAccessible = true }
                .set(vm, voice)
            method("observeNarrationPlaybackState", 1).invoke(vm, voice)
            method("observeTtsPlaybackOperations", 0).invoke(vm)
            method("enableTtsSentencePlayback", 0).invoke(vm)
        }

        /** Read aloud reported a sentence, the reader being where it is now (the real view model's own report). */
        fun readAloudReports() = vm.noteReadAloudProgress()
    }

    private class DockRig(hidden: Boolean = false) {
        private val operations = MutableSharedFlow<TtsPlaybackOperation>(extraBufferCapacity = 4)
        private var attemptCount = 0
        val action = TtsPlaybackAction.SENTENCE_TAP
        private val attemptId get() = "test-sentence-$attemptCount"
        val taps = MutableSharedFlow<SentenceDoubleTapEvent>()
        val chapters = listOf("chapter-1.xhtml", "chapter-2.xhtml")
        private val locators = MutableSharedFlow<LocatorState>(replay = 1)
        val links = MutableSharedFlow<LocatorState?>()
        val pageTouches = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        var deferChapterLanding = false
        var measuredTocAnchors: Map<String, Double>? = null
        val book = mockk<BookController> {
            every { sentenceDoubleTapEvents } returns taps
            every { currentLocator } returns locators
            every { linkJumps } returns links
            every { pageTouches } returns this@DockRig.pageTouches
            every { recordedPageTurnInputs } returns emptyFlow()
            coEvery { chapterStartProgressions() } returns emptyList()
            coEvery { positionCount() } returns null
            every { verifiesPagedTocAnchors } returns true
            coEvery { pagedTocAnchorStarts(any(), any()) } answers {
                PagedTocAnchorRead(isCurrent = true, starts = measuredTocAnchors)
            }
            every { searchReadingOrder() } returns chapters
            every { goToChapter(any()) } answers {
                if (!deferChapterLanding) landAt(firstArg())
            }
            every { goToPosition(any()) } answers { landAt(firstArg<PositionUiModel>().href) }
            every { close() } returns Unit
        }
        val loading = MutableStateFlow(false)
        val running = MutableStateFlow(false)
        val audible = MutableStateFlow(false)
        val voice = mockk<TtsController>(relaxed = true) {
            coEvery { enableSentencePlayback() } returns true
            every { isPlaying } returns audible
            every { isSessionActive } returns running
            every { isLoading } returns loading
            every { isPlaybackStartPending } returns loading
            every { chapterCompleted } returns emptyFlow()
            every { voiceFallbacks } returns emptyFlow()
            every { playWentBack } returns MutableStateFlow(null)
            every { playbackOperations } returns operations
            every { playFromSentence("sentence-2", "chapter-1.xhtml", any()) } answers {
                attemptCount += 1
                loading.value = true
                thirdArg<(String) -> Unit>()(attemptId)
                check(operations.tryEmit(TtsPlaybackOperation.Attempted(attemptId, action, isRetry = false)))
            }
            every { startingFor<Unit>(any(), any()) } answers { secondArg<() -> Unit>()() }
            every { togglePlayback() } answers {
                if (loading.value) {
                    loading.value = false
                    check(operations.tryEmit(cancelled(attemptId)))
                } else {
                    running.value = !running.value
                    audible.value = running.value
                }
            }
            every { stop() } answers {
                if (loading.value) {
                    loading.value = false
                    check(operations.tryEmit(cancelled(attemptId)))
                }
                running.value = false
                audible.value = false
            }
            every { stopForChapterSkip() } answers { stop() }
            every { playFromChapterStart(any()) } answers {
                loading.value = true
            }
        }
        private val narrationPlaying = MutableStateFlow(true)
        private val narration = mockk<AudioController>(relaxed = true) {
            every { currentAudioLocator } returns MutableStateFlow<AudioLocatorState?>(null)
            every { isPlaying } returns narrationPlaying
            every { isSessionActive } returns narrationPlaying
            every { isLoading } returns emptyFlow()
            every { isPlaybackStartPending } returns emptyFlow()
            every { pauseAudio() } answers { narrationPlaying.value = false }
            every { startingFor<Unit>(any(), any()) } answers { secondArg<() -> Unit>()() }
        }
        val rig: Rig

        init {
            KoinPlatform.startKoin(emptyList(), Level.NONE)
            val koin = KoinPlatform.getKoin()
            koin.declare(ReaderScopeLease())
            koin.declare(NarrationPlaybackReports())
            koin.declare(TtsPlaybackOperationReports())
            val scope = koin.createScope<ReaderScope>("book")
            scope.declare(voice)
            scope.declare(book)
            scope.declare(narration)
            scope.declare(ReaderSyncCoordinator(book))
            scope.declare<ReadingSpeedTracker>(mockk(relaxed = true))
            rig = Rig(hidden)
            rig.observeDeviceVoice(voice)
        }

        fun playNarration(playing: Boolean = true) {
            narrationPlaying.value = playing
            rig.observePlayingNarration(narration)
        }

        fun assertContentsDidNotMoveNarration() {
            verify(exactly = 0) { narration.pauseAudio() }
            verify(exactly = 0) { narration.playFromFragment(any(), any()) }
            verify(exactly = 0) { narration.playFromChapterStart(any()) }
            verify(exactly = 0) { narration.togglePlayback() }
        }

        fun assertNarrationCanPlayAfterReverseSwitch(vm: ReaderViewModel) {
            verify(exactly = 0) { narration.playFromFragment(any(), any()) }
            verify(exactly = 0) { narration.togglePlayback() }

            vm.onIntent(ReaderIntent.TogglePlayback)
            verify(exactly = 1) { narration.togglePlayback() }
        }

        fun landAt(href: String, progression: Double = 0.0, fragments: List<String>? = null) {
            check(locators.tryEmit(LocatorState(href, "application/xhtml+xml", null, progression, null, null, fragments)))
        }

        suspend fun tap() = taps.emit(SentenceDoubleTapEvent("sentence-2", "chapter-1.xhtml"))

        suspend fun finishStart(success: Boolean) {
            loading.value = false
            val result = if (success) TtsPlaybackOperation.Succeeded(attemptId, action, isRetry = false, durationMs = 1)
            else TtsPlaybackOperation.Failed(attemptId, action, isRetry = false, durationMs = 1, reasonCode = TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE)
            operations.emit(result)
        }

        private fun cancelled(id: String) = TtsPlaybackOperation.Cancelled(
            correlationId = id,
            action = action,
            isRetry = false,
            durationMs = 1,
            reasonCode = TtsPlaybackFailureReason.OPERATION_CANCELLED,
        )

        suspend fun cancelSupersededStart() {
            operations.emit(cancelled("test-sentence-1"))
        }

        fun assertDock(expected: ListenState, showsPause: Boolean = false) {
            val state = rig.vm.currentViewState()
            assertEquals(expected, listenState(state.isListening, state.isTransportOn, state.isWaitingForFirstAudio, false, false))
            assertEquals(showsPause, state.isListening && state.isTransportOn)
        }

        fun close() {
            rig.vm.viewModelScope.cancel()
            KoinPlatform.stopKoin()
        }
    }

    @Test fun `cold Play immediately shows busy Pause and hands off to the voice once`() = runTest {
        val dock = DockRig()
        val vm = dock.rig.vm
        try {
            vm.onIntent(ReaderIntent.ToggleListenSheet)
            vm.onIntent(ReaderIntent.StartListening(ListenSource.DEVICE_VOICE, autoPlay = false))
            assertEquals(false, vm.currentViewState().isAwaitingAudio)

            vm.onIntent(ReaderIntent.StartListening(ListenSource.DEVICE_VOICE))
            vm.onIntent(ReaderIntent.StartListening(ListenSource.DEVICE_VOICE))
            val waiting = vm.currentViewState()
            assertTrue(waiting.isAwaitingAudio, "the sheet must show feedback for the accepted Play")
            assertTrue(waiting.isTransportOn, "the busy sheet control must offer Pause")
            assertEquals(false, waiting.isReadingOn, "voice setup is not an active session")
            verify(exactly = 0) { dock.voice.togglePlayback() }

            finishVoiceSetup(vm)
            finishVoiceSetup(vm)
            runCurrent()
            verify(exactly = 1) { dock.voice.togglePlayback() }
            assertTrue(vm.currentViewState().isPlaying)
            assertEquals(false, vm.currentViewState().isAwaitingAudio)
        } finally {
            dock.close()
        }
    }

    @Test fun `Pause and Close cancel queued Play before voice setup finishes`() = runTest {
        for (cancel in listOf(ReaderIntent.TogglePlayback, ReaderIntent.ToggleListenSheet)) {
            val dock = DockRig()
            val vm = dock.rig.vm
            try {
                vm.onIntent(ReaderIntent.ToggleListenSheet)
                vm.onIntent(ReaderIntent.StartListening(ListenSource.DEVICE_VOICE))
                vm.onIntent(cancel)
                assertEquals(false, vm.currentViewState().isAwaitingAudio)
                finishVoiceSetup(vm)
                runCurrent()

                verify(exactly = 0) { dock.voice.togglePlayback() }
                assertEquals(false, vm.currentViewState().isReadingOn)
            } finally {
                dock.close()
            }
        }
    }

    @Test fun `a voice setup that never finishes cannot leave the sheet busy`() = runTest {
        val dock = DockRig()
        val vm = dock.rig.vm
        try {
            vm.onIntent(ReaderIntent.StartListening(ListenSource.DEVICE_VOICE))
            assertTrue(vm.currentViewState().isAwaitingAudio)
            advanceTimeBy(EARLY_PLAY_LIMIT_MS + 2)
            runCurrent()
            assertEquals(false, vm.currentViewState().isAwaitingAudio)

            finishVoiceSetup(vm)
            runCurrent()
            verify(exactly = 0) { dock.voice.togglePlayback() }
        } finally {
            dock.close()
        }
    }

    private fun finishVoiceSetup(vm: ReaderViewModel) {
        val start = ReaderViewModel::class.java.getDeclaredField("listeningStart")
            .also { it.isAccessible = true }.get(vm) as ReaderListeningStart
        start.ready(ListenSource.DEVICE_VOICE, false, true, true, true, false)
    }

    @Test fun `sentence double tap shows Loading before the playback session becomes active`() = runTest {
        val dock = DockRig()
        try {
            runCurrent()
            dock.assertDock(ListenState.IDLE)

            dock.tap()
            runCurrent()
            verify(exactly = 1) { dock.voice.playFromSentence("sentence-2", "chapter-1.xhtml", any()) }
            dock.assertDock(ListenState.LOADING, showsPause = true)

            dock.running.value = true
            dock.audible.value = true
            dock.finishStart(success = true)
            runCurrent()
            dock.assertDock(ListenState.PLAYING, showsPause = true)

            dock.rig.vm.onIntent(ReaderIntent.TogglePlayback)
            runCurrent()
            dock.assertDock(ListenState.PAUSED)

            dock.rig.vm.onIntent(ReaderIntent.TogglePlayback)
            runCurrent()
            dock.assertDock(ListenState.PLAYING, showsPause = true)

            dock.rig.vm.onIntent(ReaderIntent.StopListening)
            runCurrent()
            dock.assertDock(ListenState.IDLE)
        } finally {
            dock.close()
        }
    }

    @Test fun `a shared voice session starting without a local tap leaves a hidden reader idle`() = runTest {
        val dock = DockRig(hidden = true)
        try {
            runCurrent()
            dock.assertDock(ListenState.IDLE)

            dock.running.value = true
            dock.audible.value = true
            runCurrent()
            dock.assertDock(ListenState.IDLE)
        } finally {
            dock.close()
        }
    }

    @Test fun `a disregarded tap or failed cold start leaves no listening session`() = runTest {
        val dock = DockRig()
        try {
            runCurrent()
            dock.taps.emit(SentenceDoubleTapEvent("", "chapter-1.xhtml"))
            runCurrent()
            dock.assertDock(ListenState.IDLE)

            dock.tap()
            runCurrent()
            dock.assertDock(ListenState.LOADING, showsPause = true)

            dock.finishStart(success = false)
            runCurrent()
            dock.assertDock(ListenState.IDLE)
            assertTrue(dock.rig.vm.currentViewState().ttsChapterUnavailable)
        } finally {
            dock.close()
        }
    }

    @Test fun `an older cancelled tap cannot remove the newer start or a previously paused session`() = runTest {
        val dock = DockRig()
        try {
            runCurrent()
            dock.tap()
            runCurrent()
            dock.tap()
            runCurrent()
            dock.cancelSupersededStart()
            runCurrent()
            dock.assertDock(ListenState.LOADING, showsPause = true)

            dock.running.value = true
            dock.audible.value = true
            dock.finishStart(success = true)
            runCurrent()
            dock.rig.vm.onIntent(ReaderIntent.TogglePlayback)
            runCurrent()
            dock.assertDock(ListenState.PAUSED)

            dock.tap()
            runCurrent()
            dock.finishStart(success = false)
            runCurrent()
            dock.assertDock(ListenState.PAUSED)
        } finally {
            dock.close()
        }
    }

    @Test fun `pressing Pause during an accepted sentence start leaves the dock paused`() = runTest {
        val dock = DockRig()
        try {
            runCurrent()
            dock.tap()
            runCurrent()
            dock.assertDock(ListenState.LOADING, showsPause = true)

            dock.rig.vm.onIntent(ReaderIntent.TogglePlayback)
            runCurrent()
            dock.assertDock(ListenState.PAUSED)
        } finally {
            dock.close()
        }
    }

    @Test fun `a chapter jump during an accepted sentence start keeps the new playback dock`() = runTest {
        val dock = DockRig()
        try {
            dock.rig.showChapters(dock.chapters)
            dock.rig.page(place.copy(href = dock.chapters.first()))
            runCurrent()
            dock.tap()
            runCurrent()
            dock.assertDock(ListenState.LOADING, showsPause = true)

            dock.rig.vm.onIntent(ReaderIntent.GoToNextChapter)
            runCurrent()
            verify(exactly = 1) { dock.voice.playFromChapterStart(dock.chapters.last()) }
            dock.assertDock(ListenState.LOADING, showsPause = true)
        } finally {
            dock.close()
        }
    }

    private suspend fun TestScope.startDeferredChapter(dock: DockRig, fromSentenceTap: Boolean = true) {
        dock.deferChapterLanding = true
        dock.rig.showChapters(dock.chapters)
        dock.rig.page(place.copy(href = dock.chapters.first()))
        runCurrent()
        if (fromSentenceTap) {
            dock.tap()
            runCurrent()
        }
        dock.rig.vm.onIntent(ReaderIntent.GoToNextChapter)
        runCurrent()
        verify(exactly = 1) { dock.book.goToChapter(dock.chapters.last()) }
        verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
    }

    @Test fun `Stop while the next chapter is landing prevents the old voice from restarting`() = runTest {
        val dock = DockRig()
        try {
            startDeferredChapter(dock)
            dock.rig.vm.onIntent(ReaderIntent.StopListening)
            runCurrent()
            dock.assertDock(ListenState.IDLE)
            dock.landAt(dock.chapters.last())
            runCurrent()
            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
        } finally {
            dock.close()
        }
    }

    @Test fun `a pending chapter restart shows Pause and cancelling it keeps the page jump`() = runTest {
        val dock = DockRig()
        try {
            startDeferredChapter(dock)
            dock.assertDock(ListenState.LOADING, showsPause = true)
            dock.rig.vm.onIntent(ReaderIntent.TogglePlayback)
            runCurrent()
            dock.assertDock(ListenState.PAUSED)
            verify(exactly = 0) { dock.voice.togglePlayback() }

            dock.landAt(dock.chapters.last())
            runCurrent()
            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
        } finally {
            dock.close()
        }
    }

    @Test fun `a link supersedes Chapter Next while its restart is still waiting`() = runTest {
        val dock = DockRig()
        try {
            dock.rig.observeBookNavigation()
            startDeferredChapter(dock)

            dock.links.emit(null)
            runCurrent()
            dock.landAt("chapter-3.xhtml")
            runCurrent()
            assertEquals("chapter-3.xhtml", dock.rig.vm.currentViewState().currentPosition?.href)
            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
        } finally {
            dock.close()
        }
    }

    @Test fun `an applied position supersedes Chapter Next while its restart is still waiting`() = runTest {
        val dock = DockRig()
        try {
            dock.rig.observeAppliedPositions()
            startDeferredChapter(dock)

            dock.rig.appliedPositions.emit(PositionDomainModel(
                bookUuid = "book", serverId = "server", timestamp = null, createdAt = null, updatedAt = null,
                locatorHref = "chapter-3.xhtml", locatorType = "application/xhtml+xml", locatorTitle = null,
                locatorTarget = null, audioTimestampMs = null, chapterIndex = 2, progression = 0.5,
                totalChapters = 3, totalDurationMs = null, totalProgression = 0.9, position = null,
            ))
            runCurrent()
            assertEquals("chapter-3.xhtml", dock.rig.vm.currentViewState().currentPosition?.href)
            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
        } finally {
            dock.close()
        }
    }

    @Test fun `Contents changes only the reading page during active recorded narration`() = runTest {
        verifyContentsKeepsRecordedPlace(playing = true)
    }

    @Test fun `Contents changes only the reading page during paused recorded narration`() = runTest {
        verifyContentsKeepsRecordedPlace(playing = false)
    }

    private fun TestScope.verifyContentsKeepsRecordedPlace(playing: Boolean) {
        val dock = DockRig()
        try {
            val vm = dock.rig.vm
            dock.rig.showChapters(dock.chapters)
            dock.rig.page(place.copy(href = dock.chapters.first()))
            dock.playNarration(playing = playing)
            runCurrent()

            vm.onIntent(ReaderIntent.GoToChapter(dock.chapters.last(), vm.currentViewState().currentPosition))
            runCurrent()

            verify(exactly = 1) { dock.book.goToChapter(dock.chapters.last()) }
            dock.assertContentsDidNotMoveNarration()
        } finally {
            dock.close()
        }
    }

    @Test fun `a Contents pick replaces the waiting chapter and reads at the new destination`() = runTest {
        val dock = DockRig()
        try {
            startDeferredChapter(dock)
            val chosen = "chapter-3.xhtml"

            dock.rig.vm.onIntent(ReaderIntent.GoToChapter(chosen, dock.rig.vm.currentViewState().currentPosition))
            runCurrent()
            verify(exactly = 1) { dock.book.goToChapter(chosen) }
            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }

            dock.landAt(chosen)
            runCurrent()
            verify(exactly = 1) { dock.voice.playFromChapterStart(chosen) }
            verify(exactly = 0) { dock.voice.playFromChapterStart(dock.chapters.last()) }
            dock.assertDock(ListenState.LOADING, showsPause = true)
        } finally {
            dock.close()
        }
    }

    private suspend fun TestScope.startSharedFileChapter(dock: DockRig, measuresKnown: Boolean): String {
        val file = "OEBPS/shared.xhtml"
        val harbor = "$file#harbor"
        val anchors = if (measuresKnown) FileAnchorStarts(file, mapOf("ember" to 0.0, "harbor" to 0.5)) else null
        dock.deferChapterLanding = true
        dock.measuredTocAnchors = anchors?.starts
        dock.rig.showChapters(listOf("$file#ember", harbor, "OEBPS/other.xhtml#river"), anchors)
        dock.rig.observeBookNavigation()
        dock.landAt(file)
        runCurrent()
        dock.tap()
        runCurrent()

        dock.rig.vm.onIntent(ReaderIntent.GoToNextChapter)
        runCurrent()
        verify(exactly = 1) { dock.book.goToChapter(harbor) }
        verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
        return harbor
    }

    @Test fun `a same file page turn short of the measured chapter does not start the old jump`() = runTest {
        val dock = DockRig()
        try {
            startSharedFileChapter(dock, measuresKnown = true)
            dock.pageTouches.emit(Unit)
            dock.landAt("OEBPS/shared.xhtml", progression = 0.25)
            runCurrent()
            advanceTimeBy(2_001)
            runCurrent()

            assertEquals(0.25, dock.rig.vm.currentViewState().currentPosition?.progression)
            assertTrue(!dock.rig.vm.currentViewState().isPlaybackRestartPending)
            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
        } finally {
            dock.close()
        }
    }

    @Test fun `the intended same file chapter page restarts even when Readium reports no fragment`() = runTest {
        val dock = DockRig()
        try {
            val target = startSharedFileChapter(dock, measuresKnown = true)
            dock.landAt("OEBPS/shared.xhtml", progression = 0.5)
            runCurrent()

            verify(exactly = 1) { dock.voice.playFromChapterStart(target) }
        } finally {
            dock.close()
        }
    }

    @Test fun `a same file landing without measurements keeps its existing restart behavior`() = runTest {
        val dock = DockRig()
        try {
            val target = startSharedFileChapter(dock, measuresKnown = false)
            dock.landAt("OEBPS/shared.xhtml", progression = 0.25)
            runCurrent()

            verify(exactly = 1) { dock.voice.playFromChapterStart(target) }
        } finally {
            dock.close()
        }
    }

    @Test fun `a newer page supersedes an older anchor check while its geometry is held`() = runTest {
        val dock = DockRig()
        val oldGeometry = CompletableDeferred<Unit>()
        try {
            startSharedFileChapter(dock, measuresKnown = true)
            var inspections = 0
            coEvery { dock.book.pagedTocAnchorStarts(any(), any()) } coAnswers {
                inspections++
                if (inspections == 1) oldGeometry.await()
                PagedTocAnchorRead(isCurrent = true, starts = dock.measuredTocAnchors)
            }
            dock.landAt("OEBPS/shared.xhtml", progression = 0.5)
            runCurrent()
            assertEquals(1, inspections)

            dock.pageTouches.emit(Unit)
            dock.landAt("OEBPS/shared.xhtml", progression = 0.25)
            runCurrent()
            val newestWasChecked = inspections == 2
            oldGeometry.complete(Unit)
            runCurrent()
            advanceTimeBy(2_001)
            runCurrent()

            assertEquals(0.25, dock.rig.vm.currentViewState().currentPosition?.progression)
            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
            assertTrue(newestWasChecked)
        } finally {
            oldGeometry.complete(Unit)
            dock.close()
        }
    }

    @Test fun `native supersession without a newer enriched locator never retries the old jump`() = runTest {
        val dock = DockRig()
        try {
            startSharedFileChapter(dock, measuresKnown = true)
            coEvery { dock.book.pagedTocAnchorStarts(any(), any()) } returns PagedTocAnchorRead(isCurrent = false)
            dock.landAt("OEBPS/shared.xhtml", progression = 0.5)
            runCurrent()
            advanceTimeBy(2_001)
            runCurrent()

            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
        } finally {
            dock.close()
        }
    }

    @Test fun `incomplete same file measurement keeps the original fallback`() = runTest {
        val dock = DockRig()
        try {
            val target = startSharedFileChapter(dock, measuresKnown = true)
            dock.measuredTocAnchors = mapOf("harbor" to 0.5)
            dock.landAt("OEBPS/shared.xhtml", progression = 0.25)
            runCurrent()

            verify(exactly = 1) { dock.voice.playFromChapterStart(target) }
        } finally {
            dock.close()
        }
    }

    @Test fun `a target anchor on the same page keeps the slow landing retry`() = runTest {
        val dock = DockRig()
        try {
            val target = startSharedFileChapter(dock, measuresKnown = true)
            dock.measuredTocAnchors = mapOf("ember" to 0.0, "harbor" to 0.0)
            dock.landAt("OEBPS/shared.xhtml", fragments = listOf("harbor"))
            runCurrent()
            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }

            advanceTimeBy(2_001)
            runCurrent()
            verify(exactly = 1) { dock.voice.playFromChapterStart(target) }
        } finally {
            dock.close()
        }
    }

    @Test fun `a matching explicit fragment can verify a moved locator independently of the measured page`() = runTest {
        val dock = DockRig()
        try {
            val target = startSharedFileChapter(dock, measuresKnown = true)
            dock.landAt("OEBPS/shared.xhtml", progression = 0.25, fragments = listOf("harbor"))
            runCurrent()

            verify(exactly = 1) { dock.voice.playFromChapterStart(target) }
        } finally {
            dock.close()
        }
    }

    @Test fun `switching the queued restart to device voice cannot start it later after Stop`() = runTest {
        val dock = DockRig()
        try {
            dock.playNarration()
            startDeferredChapter(dock, fromSentenceTap = false)
            assertTrue(dock.rig.vm.currentViewState().isPlaybackRestartPending)

            val attached = CompletableDeferred<Boolean>()
            coEvery { dock.voice.enableSentencePlayback() } coAnswers { attached.await() }
            dock.rig.vm.onIntent(ReaderIntent.SwitchListenSource(ListenSource.DEVICE_VOICE))
            runCurrent()
            assertEquals(ListenSource.DEVICE_VOICE, dock.rig.vm.currentViewState().listenSource)
            dock.rig.vm.onIntent(ReaderIntent.StopListening)

            attached.complete(true)
            runCurrent()
            verify(exactly = 0) { dock.voice.togglePlayback() }
            dock.assertDock(ListenState.IDLE)
        } finally {
            dock.close()
        }
    }

    private fun TestScope.switchPlayingNarrationToHeldDeviceVoice(dock: DockRig): CompletableDeferred<Boolean> {
        dock.playNarration()
        runCurrent()
        val vm = dock.rig.vm
        assertEquals(ListenSource.NARRATION, vm.currentViewState().listenSource)
        assertTrue(vm.currentViewState().isPlaying)
        assertTrue(!vm.currentViewState().isPlaybackRestartPending)

        val attached = CompletableDeferred<Boolean>()
        var attachmentStarted = false
        coEvery { dock.voice.enableSentencePlayback() } coAnswers {
            attachmentStarted = true
            attached.await()
        }
        vm.onIntent(ReaderIntent.SwitchListenSource(ListenSource.DEVICE_VOICE))
        runCurrent()
        assertTrue(attachmentStarted)
        assertEquals(ListenSource.DEVICE_VOICE, vm.currentViewState().listenSource)
        verify(exactly = 0) { dock.voice.togglePlayback() }
        return attached
    }

    @Test fun `switching active narration starts device voice once after attachment`() = runTest {
        val dock = DockRig()
        try {
            val attached = switchPlayingNarrationToHeldDeviceVoice(dock)
            dock.assertDock(ListenState.LOADING, showsPause = true)
            attached.complete(true)
            runCurrent()

            verify(exactly = 1) { dock.voice.togglePlayback() }
            dock.assertDock(ListenState.PLAYING, showsPause = true)
        } finally {
            dock.close()
        }
    }

    @Test fun `Stop cancels the device voice start from an active narration switch`() = runTest {
        val dock = DockRig()
        try {
            val vm = dock.rig.vm
            val attached = switchPlayingNarrationToHeldDeviceVoice(dock)
            vm.onIntent(ReaderIntent.StopListening)
            verify(exactly = 1) { dock.voice.stop() }
            attached.complete(true)
            runCurrent()

            verify(exactly = 0) { dock.voice.togglePlayback() }
            dock.assertDock(ListenState.IDLE)

            vm.onIntent(ReaderIntent.TogglePlayback)
            runCurrent()
            verify(exactly = 1) { dock.voice.togglePlayback() }
        } finally {
            dock.close()
        }
    }

    @Test fun `switching back while device voice attaches keeps narration ready for Play`() = runTest {
        val dock = DockRig()
        try {
            val attached = switchPlayingNarrationToHeldDeviceVoice(dock)
            dock.rig.vm.onIntent(ReaderIntent.SwitchListenSource(ListenSource.NARRATION))
            attached.complete(true)
            runCurrent()

            verify(exactly = 0) { dock.voice.togglePlayback() }
            val vm = dock.rig.vm
            assertEquals(ListenSource.NARRATION, vm.currentViewState().listenSource)
            dock.assertNarrationCanPlayAfterReverseSwitch(vm)
        } finally {
            dock.close()
        }
    }

    @Test fun `a different settled chapter cannot trigger playback at the prior target`() = runTest {
        val dock = DockRig()
        try {
            startDeferredChapter(dock)
            dock.landAt("chapter-3.xhtml")
            advanceTimeBy(2_100)
            runCurrent()

            verify(exactly = 0) { dock.voice.playFromChapterStart(any()) }
            dock.assertDock(ListenState.PAUSED)
        } finally {
            dock.close()
        }
    }

    @Test fun `a chapter with no locator update keeps the existing timeout retry`() = runTest {
        val dock = DockRig()
        try {
            startDeferredChapter(dock)
            advanceTimeBy(2_100)
            runCurrent()

            verify(exactly = 1) { dock.voice.playFromChapterStart(dock.chapters.last()) }
        } finally {
            dock.close()
        }
    }

    private val place = PositionUiModel(
        createdAt = null, href = "chapter-3.xhtml", type = "application/xhtml+xml", title = "Three",
        progression = 0.5, position = 30, totalProgression = 0.3, chapterIndex = 2, totalChapters = 10,
    )

    @Test fun `the exact narration file is remembered only after its saved place succeeds`() = runTest {
        val rig = Rig(hidden = false)
        val audio = mockk<AudioController>(relaxed = true) {
            every { isPlaying } returns MutableStateFlow(false)
            every { isSessionActive } returns MutableStateFlow(false)
            every { isLoading } returns emptyFlow()
            every { isPlaybackStartPending } returns emptyFlow()
            every { narrationFileAt(place.href, 2_500L) } returns "blue.m4a"
        }
        val saved = CompletableDeferred<Unit>()
        coEvery { rig.saveProgress(capture(rig.saved)) } coAnswers { saved.await(); Ok(Unit) }
        val key = PreferencesKey.NarrationAudioFile("server", "book").name
        val originatingKey = PreferencesKey.UserScoped("reader-profile", key)
        try {
            rig.setActiveRecordedNarration(audio)
            rig.reportNarrationTime(place.href, 2_500L)
            rig.page(place)
            runCurrent()
            assertNull(rig.prefs.getStringOrNull(originatingKey))
            val written = rig.saved.single()
            assertEquals(2_500L, written.audioTimestampMs)
            val observedAt = assertNotNull(written.observedAt)
            assertTrue(observedAt.endsWith("Z"), "saved reading observations must be UTC instants")
            rig.activeProfile = "other-profile"
            saved.complete(Unit)
            runCurrent()
            assertEquals(
                "blue.m4a",
                NarrationFilePlace.fileFor(rig.prefs.getStringOrNull(originatingKey), place.href, 2_500L, observedAt),
            )
            assertNull(rig.prefs.getStringOrNull(PreferencesKey.UserScoped("other-profile", key)))
        } finally {
            rig.vm.viewModelScope.cancel()
        }
    }

    @Test fun `a cold reader declares its exact saved audio file with the audio position`() {
        KoinPlatform.startKoin(emptyList(), Level.NONE)
        KoinPlatform.getKoin().declare(ReaderScopeLease())
        val rig = Rig(hidden = false)
        try {
            rig.page(place)
            val observedAt = "2026-11-21T12:42:21.129590Z"
            val savedPosition = rig.saved.single().copy(
                audioTimestampMs = 2_500L,
                observedAt = observedAt,
                sourceDeviceId = "reader-device",
            )
            val key = PreferencesKey.NarrationAudioFile("server", "book").name
            rig.prefs.putString(
                PreferencesKey.UserScoped("reader-profile", key),
                NarrationFilePlace.encode(place.href, 2_500L, "blue.m4a", observedAt),
            )
            val initial = rig.restoredNarrationPosition(savedPosition)
            assertEquals(InitialAudioPosition(2_500L, place.href, "blue.m4a"), initial)
        } finally {
            rig.vm.viewModelScope.cancel()
            KoinPlatform.stopKoin()
        }
    }

    @Test fun `the close of a hidden reader logs no closed book and records no reading session`() {
        val rig = Rig(hidden = true)
        rig.startStatistics()
        rig.vm.close(ReaderCloseSource.CloseButton)
        verify(exactly = 0) { rig.analytics.logEvent(ofType<ReaderAnalyticsEvent.BookClosed>()) }
        coVerify(exactly = 0) { rig.statistics.close(any(), any()) }
        assertEquals(listOf(ReaderCloseSource.CloseButton), rig.closes)
    }

    @Test fun `the close of a reader the user sees logs the closed book and records the session as it always did`() {
        val rig = Rig(hidden = false)
        rig.startStatistics()
        rig.vm.close(ReaderCloseSource.CloseButton)
        verify(exactly = 1) { rig.analytics.logEvent(ofType<ReaderAnalyticsEvent.BookClosed>()) }
        assertEquals(listOf(ReaderCloseSource.CloseButton), rig.closes)
    }

    @Test fun `a hidden close with nothing moved saves no place and syncs nothing`() {
        val rig = Rig(hidden = true)
        rig.page(place)
        rig.vm.close()
        assertTrue(rig.saved.isEmpty(), "saved ${rig.saved}")
        coVerify(exactly = 0) { rig.syncNow(match { it.urgency == com.retro99.sync.domain.SyncUrgency.URGENT }) }
    }

    @Test fun `a hidden close after read aloud moved the place saves it once and syncs once`() {
        val rig = Rig(hidden = true)
        rig.page(place)
        rig.readAloudReports()
        rig.page(place.copy(progression = 0.6, totalProgression = 0.32))
        rig.readAloudReports() // round 6: read aloud goes on reading on the new page, which is the place it reports
        rig.vm.close()
        assertEquals(listOf(0.32), rig.saved.map { it.totalProgression }.distinct())
        coVerify(exactly = 1) { rig.syncNow(match { it.urgency == com.retro99.sync.domain.SyncUrgency.URGENT }) }
    }

    @Test fun `a hidden close after read aloud moved back saves the earlier place`() {
        val rig = Rig(hidden = true)
        rig.readAloudReports()
        rig.page(place)
        rig.readAloudReports()
        rig.page(place.copy(progression = 0.1, totalProgression = 0.28))
        rig.readAloudReports() // round 6: read aloud reports the sentence it moved back to
        rig.vm.close()
        assertEquals(0.28, rig.saved.last().totalProgression)
    }

    @Test fun `a hidden reader that only reloaded to the chapter start saves nothing`() {
        val rig = Rig(hidden = true)
        rig.page(place.copy(progression = 0.0, totalProgression = 0.25))
        rig.vm.close()
        assertTrue(rig.saved.isEmpty(), "saved ${rig.saved}")
    }

    // Round 5, item 5 (downstream of the reading session): the Continue reading card, the bubble and the widgets show the
    // saved target; a hidden Listen is the only reading this book gets, so its close saves the target at once.
    @Test fun `the close of a hidden reader makes the book the one Continue reading shows`() {
        val rig = Rig(hidden = true)
        rig.bookOpened("The Book")
        rig.readAloudReports() // round 6, item 3: the voice played
        rig.vm.close()
        verify(exactly = 1) { rig.currentlyReading.invoke(match { it.bookUuid == "book" && it.bookTitle == "The Book" }) }
    }

    // Round 5, item 6, on the real view model: the system Back of a reader the user sees ends in its close.
    @Test fun `the system Back of a reader the user sees closes it with the Back source`() {
        val rig = Rig(hidden = false)
        rig.vm.onSystemBack()
        assertEquals(listOf(ReaderCloseSource.SystemBack), rig.closes)
    }

    // Round 6, item 2: the place saved is the one read aloud reported, not any later reset or reload.
    @Test fun `a hidden close after progress and a reset to the chapter start saves nothing`() {
        val rig = Rig(hidden = true)
        rig.page(place)
        rig.vm.noteReadAloudProgress()
        rig.page(place.copy(progression = 0.0, totalProgression = 0.25))
        rig.vm.close()
        assertTrue(rig.saved.isEmpty(), "saved ${rig.saved}")
    }

    // Round 6, item 3: the Continue reading target is set only when the voice really played.
    @Test fun `the close of a hidden reader whose voice never played does not make the book the one Continue reading shows`() {
        val rig = Rig(hidden = true)
        rig.bookOpened("The Book")
        rig.vm.close()
        verify(exactly = 0) { rig.currentlyReading.invoke(any()) }
    }
    // Round 7, item d: a Listen cancelled while its start was pending never played; "start pending" is not a voice that played.
    @Test fun `the close of a hidden reader whose start was still pending does not make the book the one Continue reading shows`() {
        val rig = Rig(hidden = true)
        rig.bookOpened("The Book")
        rig.startPending()
        rig.vm.close()
        verify(exactly = 0) { rig.currentlyReading.invoke(any()) }
    }

    // Round 7, item e, in the real order: read aloud reports the sentence first (the reader is still on the old page), and the page
    // turn it causes arrives after. The place of that turn is read aloud's and is saved at the close.
    @Test fun `a page turn that read aloud caused after its last report is saved at the close`() {
        val rig = Rig(hidden = true)
        rig.page(place)
        rig.readAloudReports() // the sentence on the next page, reported while the reader still shows the old one
        rig.page(place.copy(progression = 0.6, totalProgression = 0.32)) // the follower's page turn, after the report
        rig.vm.close()
        assertEquals(0.32, rig.saved.lastOrNull()?.totalProgression, "saved ${rig.saved}")
    }
}
