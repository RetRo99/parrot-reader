package com.retro99.reader.ui.navigator

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.playback.stopForServer
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.IosReadAloudMediaSession
import com.retro99.reader.ui.tts.IosTtsSynthesizerRouter
import com.retro99.reader.ui.tts.NeuralTtsSynthesizer
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsPreviewPlayback
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsSynthesisResult
import com.retro99.reader.ui.tts.TtsSynthesisStatus
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.FileSystem
import okio.Path
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The iPhone wiring of read aloud with fakes at the edges: the shared [ReadAloudController]
 * on the shared engine, iPhone's media session and mini player, and its synthesizer router.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IosReadAloudWiringTest {

    private val directory: Path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "ios-read-aloud-${Random.nextLong()}"
    private val player = FakeTtsEnginePlayer()
    private val audioSource = FakeSentenceAudioSource(directory)
    private val miniPlayer = IosNowPlayingProvider()
    private val session = IosReadAloudMediaSession(miniPlayer = miniPlayer, nowPlaying = { null })
    private val book = FakeIosBook()
    private var engine: TtsReadAloudEngine? = null
    private var controller: ReadAloudController? = null
    private var voiceGaveWay = false
    private var voiceChanged: () -> Unit = {}
    private var chapterStartsFinished = 0
    private var inUseWhenChapterStartFinished = false

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        FileSystem.SYSTEM.createDirectories(directory)
    }

    @AfterTest
    fun tearDown() {
        controller?.close()
        engine?.close()
        Dispatchers.resetMain()
        FileSystem.SYSTEM.deleteRecursively(directory)
    }

    @Test
    fun `listen loads the chapter and plays it with the highlight following`() = runTest {
        start()

        assertEquals("c1-0", currentId())
        assertEquals("c1-0", book.highlights.last())
        assertEquals("Sentence c1-0.", audioSource.requests.first().text)

        player.finishCurrentItem()
        runCurrent()

        assertEquals("c1-1", currentId())
        assertEquals("c1-1", book.highlights.last())
        assertTrue(engine!!.isSessionRunning.value)
    }

    @Test
    fun `the chapter end goes on at the next chapter's first sentence`() = runTest {
        val controller = start()
        ReaderSyncCoordinator(book).startNarration(backgroundScope, controller)
        runCurrent()

        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }
        player.reportPlaylistItem()
        runCurrent()

        assertEquals("c2.xhtml", book.currentLocator.value.href)
        assertEquals("c2-0", currentId())
        assertEquals("c2-0", book.highlights.last())
    }

    @Test
    fun `next and previous move one sentence`() = runTest {
        val controller = start()

        controller.skipToNextSentence()
        runCurrent()
        player.reportPlaylistItem()
        runCurrent()
        assertEquals("c1-1", currentId())

        controller.skipToPreviousSentence()
        runCurrent()
        player.reportPlaylistItem()
        runCurrent()
        assertEquals("c1-0", currentId())
    }

    @Test
    fun `a new rate speaks the sentence again at that rate`() = runTest {
        val controller = start()

        controller.setRate(1.5f)
        runCurrent()

        assertEquals(1.5f, audioSource.requests.last().rate)
    }

    @Test
    fun `choosing Kokoro sends the next sentences to Kokoro`() = runTest {
        val kokoro = RecordingSynthesizer(TtsVoice(KOKORO_VOICE, "Kokoro", "en-US", isDownloaded = true))
        val controller = start(IosTtsSynthesizerRouter(FakeTtsSynthesizer(), kokoro, RecordingSynthesizer()))
        assertEquals(SYSTEM_VOICE, audioSource.requests.last().voiceId)

        controller.selectVoice(KOKORO_VOICE)
        runCurrent()

        assertEquals(KOKORO_VOICE, audioSource.requests.last().voiceId)
    }

    @Test
    fun `the router sends each voice to its engine and back`() = runTest {
        val system = RecordingSynthesizer()
        val kokoro = RecordingSynthesizer()
        val supertonic = RecordingSynthesizer()
        val router = IosTtsSynthesizerRouter(system, kokoro, supertonic)
        val file = directory / "out.wav"

        router.synthesize("One.", SYSTEM_VOICE, 1f, 1f, file, language = null)
        router.synthesize("Two.", KOKORO_VOICE, 1f, 1f, file, language = null)
        router.synthesize("Three.", SUPERTONIC_VOICE, 1f, 1f, file, language = null)
        router.synthesize("Four.", SYSTEM_VOICE, 1f, 1f, file, language = null)

        assertEquals(listOf("One.", "Four."), system.texts)
        assertEquals(listOf("Two."), kokoro.texts)
        assertEquals(listOf("Three."), supertonic.texts)
    }

    @Test
    fun `a preview or a prepare in the other voice never releases the engine that is reading`() = runTest {
        val kokoro = RecordingSynthesizer()
        val supertonic = RecordingSynthesizer()
        val router = IosTtsSynthesizerRouter(RecordingSynthesizer(), kokoro, supertonic)
        val file = directory / "out.wav"

        router.synthesize("One.", KOKORO_VOICE, 1f, 1f, file, language = null)
        assertTrue(kokoro.isReady() && !supertonic.isReady())

        // A voice preview, an automatic synthesis and a warm-up of the other voice: the guard decides, not the router.
        router.synthesize("Two.", SUPERTONIC_VOICE, 1f, 1f, file, language = null)
        router.synthesizeAutomatic("Three.", SUPERTONIC_VOICE, 1f, 1f, null, file, language = null)
        router.warmUp(SUPERTONIC_VOICE)
        router.prepareVoice(SUPERTONIC_VOICE, updateToLatest = false) {}

        assertEquals(0, kokoro.releases, "The router released the engine that is reading")
        assertTrue(kokoro.isReady())
    }

    @Test
    fun `a chapter start ends with the engine in use`() = runTest {
        start()

        assertEquals(1, chapterStartsFinished)
        assertTrue(inUseWhenChapterStartFinished, "The start ended before the engine took over")
    }

    @Test
    fun `read aloud shows in the mini player and logging out of its server stops it`() = runTest {
        start()
        miniPlayer.stopReadAloud = { engine?.stop() }

        assertEquals("storyteller", miniPlayer.nowPlayingInfo.value?.serverId)
        assertFalse(miniPlayer.stopForServer("audiobookshelf"))
        assertTrue(engine!!.isSessionRunning.value)

        assertTrue(miniPlayer.stopForServer("storyteller"))
        runCurrent()

        assertFalse(engine!!.isSessionRunning.value, "Read aloud keeps running after the logout")
        assertNull(miniPlayer.nowPlayingInfo.value)
    }

    @Test
    fun `a voice that gives way while reading is replaced at once`() = runTest {
        val controller = start(IosTtsSynthesizerRouter(FakeTtsSynthesizer(), RecordingSynthesizer(TtsVoice(KOKORO_VOICE, "Kokoro", "en-US", isDownloaded = true)), RecordingSynthesizer()))
        controller.selectVoice(KOKORO_VOICE)
        runCurrent()
        assertEquals(KOKORO_VOICE, audioSource.requests.last().voiceId)

        voiceGaveWay = true
        voiceChanged()
        runCurrent()

        assertEquals(SYSTEM_VOICE, audioSource.requests.last().voiceId)
    }

    @Test
    fun `a voice that gives way while paused is replaced on the next play`() = runTest {
        val controller = start(IosTtsSynthesizerRouter(FakeTtsSynthesizer(), RecordingSynthesizer(TtsVoice(KOKORO_VOICE, "Kokoro", "en-US", isDownloaded = true)), RecordingSynthesizer()))
        controller.selectVoice(KOKORO_VOICE)
        runCurrent()
        controller.togglePlayback()
        player.reportPlaying(false)
        runCurrent()

        voiceGaveWay = true
        voiceChanged()
        controller.togglePlayback()
        runCurrent()

        assertEquals(SYSTEM_VOICE, audioSource.requests.last().voiceId)
    }

    @Test
    fun `preparing a voice leaves the loaded engine alone`() = runTest {
        val kokoro = RecordingSynthesizer()
        val supertonic = RecordingSynthesizer()
        val router = IosTtsSynthesizerRouter(RecordingSynthesizer(), kokoro, supertonic)
        router.synthesize("One.", SUPERTONIC_VOICE, 1f, 1f, directory / "out.wav", language = null)

        router.prepareVoice(KOKORO_VOICE, updateToLatest = false) {}

        assertTrue(supertonic.isReady())
        assertEquals(0, supertonic.releases)
    }

    // ---- fixture ----

    private fun currentId(): String? = engine?.currentSentence?.value?.elementId

    private fun TestScope.start(synthesizer: TtsSynthesizer = FakeTtsSynthesizer()): ReadAloudController {
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audioSource,
            mediaSession = session,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            // Not Dispatchers.Main: on Main the engine hashes chapter keys on Dispatchers.Default (C2),
            // off this test's scheduler, and runCurrent() then returns before playback has started.
            mainContext = UnconfinedTestDispatcher(testScheduler),
        ).also { created -> engine = created }
        val controller = object : ReadAloudController(
            analytics = NoAnalytics,
            book = ReadAloudBook("book-1", "storyteller", BookType.EBOOK, title = { "A book" }, cover = { null }),
            bookController = book,
            engine = engine,
            synthesizer = synthesizer,
            voicePacks = object : VoicePackSource {
                override suspend fun refreshManifestIfStale() = Unit
            },
            platform = object : ReadAloudPlatform {
                override suspend fun ensureNotificationPermission() = true
                override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) = Unit
                override fun isPowerSaveMode() = false
            },
            preparationStateHolder = TtsVoicePreparationStateHolder(),
            previewPlayer = NoPreview,
            wordAudioSource = object : WordAudioSource {
                override suspend fun synthesize(text: String, voiceId: String, rate: Float): WordAudioClip? = null
            },
            wordPlayer = object : WordPlayer {
                override suspend fun play(clip: WordAudioClip, speed: Float) = Unit
                override fun stop() = Unit
            },
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = object : SupertonicTermsStore {
                override fun hasAcceptedCurrentTerms() = true
                override fun acceptCurrentTerms() = Unit
            },
            getReaderSettingsUseCase = GetReaderSettingsUseCase(SettingsRepository()),
        ) {
            // As IosTtsController: the system voice reads once the chosen neural voice gave way.
            override val voiceId: String? get() = if (voiceGaveWay) SYSTEM_VOICE else super.voiceId

            init {
                voiceChanged = { voiceChangedUnderneath() }
            }

            override fun chapterStartFinished() {
                chapterStartsFinished++
                inUseWhenChapterStartFinished = engine?.isInUse == true
            }
        }.also { created -> controller = created }
        runCurrent()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
        return controller
    }

    private companion object {
        const val SYSTEM_VOICE = "com.apple.voice.compact.en-US.Samantha"
        const val KOKORO_VOICE = "kokoro:3"
        const val SUPERTONIC_VOICE = "supertonic:0"
    }
}

private class FakeIosBook : BookController {
    private val chapters = mapOf("c1.xhtml" to 3, "c2.xhtml" to 2)
    val highlights = mutableListOf<String>()

    override val hasMediaOverlays = false
    override val currentLocator = MutableStateFlow(locator("c1.xhtml"))
    override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = MutableSharedFlow()

    override suspend fun getChapterSentences(): List<TtsSentence> {
        val href = currentLocator.value.href
        val id = href.substringBefore('.')
        return (0 until (chapters[href] ?: 0)).map { index ->
            TtsSentence(index = index, elementId = "$id-$index", text = "Sentence $id-$index.")
        }
    }

    override suspend fun readingOrderHrefs() = chapters.keys.toList()
    override suspend fun hasReadableContent() = true
    override fun goToChapter(href: String) {
        currentLocator.value = locator(href)
    }

    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) {
        locator.fragments?.firstOrNull()?.let(highlights::add)
    }

    override fun goToNextPage() = Unit
    override fun goToPreviousPage() = Unit
    override fun goToLocator(locator: LocatorState) = Unit
    override fun setSettings(settings: ReaderSettingsUiModel) = Unit
    override fun goToPosition(position: PositionUiModel) = Unit
    override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
    override suspend fun getChapterPageInfo(): ChapterInfo? = null
    override suspend fun getVisibleSentenceId(): String? = null
    override fun close() = Unit

    private fun locator(href: String) = LocatorState(
        href = href,
        type = "application/xhtml+xml",
        title = null,
        progression = null,
        position = null,
        totalProgression = null,
        fragments = null,
    )
}

private class RecordingSynthesizer(private vararg val voices: TtsVoice) : NeuralTtsSynthesizer {
    val texts = mutableListOf<String>()
    var releases = 0
    private var loaded = false
    override fun isReady() = loaded
    override suspend fun awaitReady(timeoutMs: Long) = true
    override fun availableVoices(): List<TtsVoice> = voices.toList()
    override fun defaultVoice(): TtsVoice? = voices.firstOrNull()
    override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?): TtsSynthesisResult {
        texts += text
        loaded = true
        return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile)
    }

    override suspend fun synthesizeIfDownloaded(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?) =
        synthesize(text, voiceId, rate, pitch, outputFile, language)

    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean = true.also { loaded = true }

    override suspend fun warmUp(voiceId: String?) = true
    override fun stop() = Unit
    override suspend fun release() {
        releases++
        loaded = false
    }
}

private object NoAnalytics : Analytics {
    @Deprecated("", level = DeprecationLevel.ERROR)
    override fun logException(throwable: Throwable, message: String?) = Unit
    override fun logEvent(event: AnalyticsEvent) = Unit
    override fun setUserId(userId: String?) = Unit
}

private object NoPreview : TtsPreviewPlayback {
    override val state = MutableStateFlow(TtsPreviewState.IDLE)
    override suspend fun play(chunks: List<String>, voiceId: String?, rate: Float, pitch: Float) = false
    override fun stop() = Unit
    override fun close() = Unit
}

private class SettingsRepository : ReaderSettingsRepository {
    override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> =
        error("not used")

    override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> =
        flowOf(ReaderSettingsDomainModel(ttsVoiceId = "com.apple.voice.compact.en-US.Samantha"))

    override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel): CompletableResult = error("not used")
    override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = flowOf(emptyList())
    override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>): CompletableResult = error("not used")
    override suspend fun isEbookCached(bookUuid: String, bookType: BookType) = false
    override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType) = false
    override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = null
    override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = flowOf(null)
    override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
    override fun clearCurrentlyReading() = Unit
}
