package com.retro99.reader.ui.navigator

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.KOKORO_VOICES
import com.retro99.reader.ui.tts.NeuralMemoryGuard
import com.retro99.reader.ui.tts.NeuralMemoryProbe
import com.retro99.reader.ui.tts.NeuralVoiceMemoryPolicy
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.SUPERTONIC_VOICES
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesisResult
import com.retro99.reader.ui.tts.TtsSynthesisStatus
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.tts.neuralVoicePackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Round 5, item A: switching neural voice while reading or paused, on the real [ReadAloudController],
 * [TtsPlaybackAttempts] and [NeuralMemoryGuard], with fake engines that ask the guard as iPhone's do.
 * The controller's guard wiring is iPhone's ([IosTtsController]), copied here as the iPhone wiring test does.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NeuralVoiceSwitchTest {

    private val mb = 1024L * 1024
    private val kokoro = KOKORO_VOICES.first().id
    private val supertonic = SUPERTONIC_VOICES.first().id
    private val player = FakeTtsEnginePlayer()
    private val audioSource = FakeSentenceAudioSource(createTestDirectory("neural-voice-switch"))
    private var engine: TtsReadAloudEngine? = null
    private var controller: ReadAloudController? = null
    private val guard = NeuralMemoryGuard(
        probe = object : NeuralMemoryProbe {
            override fun availableBytes(): Long = available
            override fun footprintBytes(): Long = 300 * mb
        },
        isReading = { engine?.isInUse == true },
        isPreparing = { preparing },
        policy = NeuralVoiceMemoryPolicy(200 * mb),
        isPlaying = { engine?.isPlayingOrStarting == true },
    )
    private var preparing = false
    private var voiceChanged: () -> Unit = {}
    private var available = 4_000L * 1024 * 1024
    private val engines = GuardedNeuralEngines(guard)
    private val outcomes = mutableListOf<TtsPlaybackOperation>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        controller?.close()
        engine?.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `switching from Kokoro to Supertonic mid-reading loads Supertonic as the reader and reads on in it`() = runTest {
        val controller = readingInKokoro()

        controller.selectVoice(supertonic)
        runCurrent()
        startedPlaying()

        assertSwitchedToSupertonic()
        // The Voices sheet prepares the voice it just selected, alongside: that is the reader too.
        assertTrue(controller.prepareVoice(supertonic) {}, "The sheet's prepare of the chosen voice was refused")
        assertNull(guard.fallenBack.value[NeuralVoicePackage.SUPERTONIC])
    }

    @Test
    fun `switching from Kokoro to Supertonic while paused reads in Supertonic on the next Play`() = runTest {
        val controller = readingInKokoro()
        controller.togglePlayback()
        player.reportPlaying(false)
        runCurrent()
        assertTrue(engine!!.isInUse, "Paused is in use")

        controller.selectVoice(supertonic)
        runCurrent()
        // As ReaderViewModel.selectTtsVoice: the sheet prepares the chosen downloaded voice.
        assertTrue(controller.prepareVoice(supertonic) {}, "The sheet's prepare of the chosen voice was refused")
        controller.togglePlayback()
        runCurrent()
        startedPlaying()

        assertSwitchedToSupertonic()
    }

    @Test
    fun `a prepare of a voice that is not the chosen one never cuts the voice that reads and is not low memory`() = runTest {
        val controller = readingInKokoro()

        assertFalse(controller.prepareVoice(supertonic) {})

        assertTrue(NeuralVoicePackage.KOKORO in engines.loaded, "A prepare in the other voice cut the voice that reads")
        assertEquals(TtsVoiceFallback.OTHER_VOICE_IN_USE, guard.loadRefusal(NeuralVoicePackage.SUPERTONIC))
        assertFalse(guard.hasFallenBack(supertonic))
    }

    // ---- Round 6 ----

    /** (a) Paused and backgrounded: the model goes; the next Play loads it again and reads on in it. */
    @Test
    fun `a paused session backgrounded lets its model go and the next Play reloads it`() = runTest {
        val controller = readingInKokoro()
        controller.togglePlayback()
        player.reportPlaying(false)
        runCurrent()

        guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED)
        assertEquals(emptySet(), engines.loaded, "A paused session kept its model in the background")

        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        assertEquals(setOf(NeuralVoicePackage.KOKORO), engines.loaded, "Play did not load the model again")
        assertTrue(outcomes.none { it is TtsPlaybackOperation.Failed }, "A start failed: $outcomes")
        assertTrue(engine!!.isSessionRunning.value)
    }

    /** (e) The switch is refused only because a chapter preparation holds the other voice: reading goes on, then comes back to the choice. */
    @Test
    fun `a switch refused only because the other voice prepares reads on in the system voice and returns when it is free`() = runTest {
        val controller = readingInKokoro()
        preparing = true

        controller.selectVoice(supertonic)
        runCurrent()
        startedPlaying()

        assertTrue(outcomes.none { it is TtsPlaybackOperation.Failed }, "The start failed instead of reading on: $outcomes")
        assertNull(audioSource.requests.last().voiceId, "Not reading in the system voice (no voice id) meanwhile")
        assertEquals(TtsVoiceFallback.OTHER_VOICE_IN_USE, guard.fallenBack.value[NeuralVoicePackage.SUPERTONIC])
        assertFalse(guard.hasFallenBack(supertonic))

        preparing = false
        // As IosTtsController when its chapter preparation ends.
        if (guard.otherVoiceFreed(supertonic)) voiceChanged()
        runCurrent()
        startedPlaying()

        assertSwitchedToSupertonic()
    }

    // ---- Round 7 ----

    /**
     * (1) Memory held low: the voice falls back mid-reading, the reader restarts in the system voice, and several more restarts
     * (speed changes) never warm the neural voice again. Exactly one fallback, no refuse/restart/retry loop. The next chapter start
     * may ask once more.
     */
    @Test
    fun `memory held low across several restarts gives one fallback and no re-warm loop`() = runTest {
        val controller = readingInKokoro()
        val fallbacks = mutableListOf<com.retro99.reader.ui.tts.NeuralFallback>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { guard.fallbacksFor { kokoro }.collect { fallbacks += it } }
        available = 100L * 1024 * 1024
        // The model went (a memory warning while idle a moment) and the engine's next sentence could not load it again.
        engines.loaded.clear()
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 100L * 1024 * 1024))
        runCurrent()
        startedPlaying()
        val warmUpsAfterFallback = engines.warmUps.size

        repeat(3) { step ->
            controller.setRate(if (step % 2 == 0) 1.2f else 1f)
            runCurrent()
            startedPlaying()
        }

        assertEquals(warmUpsAfterFallback, engines.warmUps.size, "A restart warmed the neural voice again: ${engines.warmUps}")
        assertEquals(1, fallbacks.size, "Fallbacks: $fallbacks")
        assertNull(audioSource.requests.last().voiceId, "Not reading in the system voice")
        assertTrue(outcomes.none { it is TtsPlaybackOperation.Failed }, "A start failed: $outcomes")
    }

    // ---- Round 8, B ----

    /** A fallback while paused: the fallback's restart never runs, so the next Play is a real start and asks memory again. */
    @Test
    fun `a fallback while paused is asked again on the next Play`() = runTest {
        val controller = readingInKokoro()
        controller.togglePlayback()
        player.reportPlaying(false)
        runCurrent()
        available = 100L * 1024 * 1024
        engines.loaded.clear()
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 100L * 1024 * 1024)) // the look-ahead could not load it again: the fallback
        runCurrent()
        available = 4_000L * 1024 * 1024

        controller.togglePlayback()
        runCurrent()
        startedPlaying()

        assertEquals(kokoro, audioSource.requests.last().voiceId, "The Play after a paused fallback kept the system voice")
        assertTrue(NeuralVoicePackage.KOKORO in engines.loaded)
    }

    /** A fallback with no session (the sheet's prepare refused): the first Play comes before any restart and asks memory again. */
    @Test
    fun `a fallback with no session is asked again on the first Play`() = runTest {
        val controller = start(savedVoiceId = kokoro)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { controller.playbackOperations.collect { outcomes += it } }
        controller.selectVoice(kokoro)
        available = 100L * 1024 * 1024
        assertFalse(controller.prepareVoice(kokoro) {})
        runCurrent()
        available = 4_000L * 1024 * 1024

        controller.togglePlayback()
        runCurrent()
        startedPlaying()

        assertEquals(kokoro, audioSource.requests.last().voiceId, "The first Play after the fallback kept the system voice")
        assertTrue(outcomes.none { it is TtsPlaybackOperation.Failed }, "A start failed: $outcomes")
    }

    /** The fallback's own restart keeps the system voice, even when memory has come back by then (no refuse-restart-retry loop). */
    @Test
    fun `the fallback's own restart keeps the system voice`() = runTest {
        readingInKokoro()
        available = 100L * 1024 * 1024
        engines.loaded.clear()
        val warmUps = engines.warmUps.size
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 100L * 1024 * 1024))
        available = 4_000L * 1024 * 1024
        runCurrent()
        startedPlaying()

        assertNull(audioSource.requests.last().voiceId, "The fallback's restart did not read in the system voice")
        assertEquals(warmUps, engines.warmUps.size, "The fallback's restart warmed the neural voice again")
    }

    private fun assertSwitchedToSupertonic() {
        assertEquals(setOf(NeuralVoicePackage.SUPERTONIC), engines.loaded, "Kokoro is still loaded, or Supertonic is not")
        assertTrue(guard.fallenBack.value.isEmpty(), "The switch was refused: ${guard.fallenBack.value}")
        assertEquals(supertonic, audioSource.requests.last().voiceId, "The reader is not reading in Supertonic")
        assertTrue(outcomes.none { it is TtsPlaybackOperation.Failed }, "A start failed: $outcomes")
        assertTrue(engine!!.isSessionRunning.value)
    }

    private fun TestScope.readingInKokoro(): ReadAloudController {
        val controller = start(savedVoiceId = kokoro)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { controller.playbackOperations.collect { outcomes += it } }
        controller.selectVoice(kokoro)
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        assertEquals(setOf(NeuralVoicePackage.KOKORO), engines.loaded)
        assertEquals(kokoro, audioSource.requests.last().voiceId)
        assertTrue(engine!!.isSessionRunning.value)
        return controller
    }

    private fun startedPlaying() {
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
    }

    private fun TestScope.start(savedVoiceId: String?): ReadAloudController {
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audioSource,
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = UnconfinedTestDispatcher(testScheduler),
        ).also { created -> engine = created }
        val controller = object : ReadAloudController(
            analytics = ControlsNoAnalytics,
            book = ReadAloudBook("book-1", "server", BookType.EBOOK, title = { "A book" }, cover = { null }),
            bookController = TwoChapterBook(),
            engine = engine,
            synthesizer = engines,
            voicePacks = object : VoicePackSource {
                override suspend fun refreshManifestIfStale() = Unit
            },
            platform = object : ReadAloudPlatform {
                override suspend fun ensureNotificationPermission() = true
                override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) = Unit
                override fun isPowerSaveMode() = false
            },
            preparationStateHolder = TtsVoicePreparationStateHolder(),
            previewPlayer = ControlsNoPreview,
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
            getReaderSettingsUseCase = GetReaderSettingsUseCase(SavedVoiceSettings(savedVoiceId)),
        ) {
            // As IosTtsController.
            override val voiceId: String? get() = super.voiceId.takeUnless { guard.readsSystemVoice(it) }

            override val readsOnAfterRefusedWarmUp: Boolean get() = true

            override fun selectVoice(voiceId: String?) {
                voiceId.neuralVoicePackage()?.let(guard::clearFallback)
                guard.readerChose(voiceId)
                super.selectVoice(voiceId)
            }

            override suspend fun <T> asReader(block: suspend () -> T): T {
                guard.readerChose(super.voiceId)
                return guard.forReader(block)
            }

            override suspend fun <T> asReaderStart(action: TtsPlaybackAction, block: suspend () -> T): T =
                guard.readerStart(super.voiceId, isUserStart = action.isUserStart(), block = block)

            override suspend fun beforeChapterPlays(chapterHref: String?) {
                guard.readerChose(super.voiceId)
            }

            init {
                voiceChanged = { voiceChangedUnderneath() }
                controllerScope.launch { guard.restartsFor { super.voiceId }.collect { voiceChangedUnderneath() } }
            }

            override fun chapterStartBegins() = guard.chapterStarting()

            override fun chapterStartFinished() = guard.chapterStarted()
        }.also { created -> controller = created }
        runCurrent()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        return controller
    }
}

/** Kokoro and Supertonic as iPhone's engines use the guard: every load asks [NeuralMemoryGuard.admitLoad] first. */
private class GuardedNeuralEngines(private val guard: NeuralMemoryGuard) : TtsSynthesizer {
    val loaded = mutableSetOf<NeuralVoicePackage>()
    private val system = TtsVoice(id = "en-us", name = "System", locale = "en-US")

    init {
        NeuralVoicePackage.entries.forEach { voicePackage ->
            guard.register(voicePackage, isLoaded = { voicePackage in loaded }) { loaded -= voicePackage }
        }
    }

    override fun isReady() = true
    override suspend fun awaitReady(timeoutMs: Long) = true
    override fun availableVoices() = listOf(system, KOKORO_VOICES.first().copy(isDownloaded = true), SUPERTONIC_VOICES.first().copy(isDownloaded = true))
    override fun defaultVoice() = system

    override suspend fun prepareVoice(voiceId: String?, updateToLatest: Boolean, onProgress: (TtsPreparationProgress) -> Unit) = warmUp(voiceId)

    /** Every neural warm-up asked for (a loop would show as many). */
    val warmUps = mutableListOf<NeuralVoicePackage>()

    override suspend fun warmUp(voiceId: String?): Boolean {
        val voicePackage = voiceId.neuralVoicePackage() ?: return true
        warmUps += voicePackage
        if (!guard.admitLoad(voicePackage, 100L * 1024 * 1024)) return false
        if (voicePackage in loaded) return true
        loaded += voicePackage
        return guard.loadFinished(voicePackage)
    }

    override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?) =
        TtsSynthesisResult(TtsSynthesisStatus.ERROR)

    override fun stop() = Unit
    override suspend fun release() = Unit
}

private class SavedVoiceSettings(private val voiceId: String?) : ReaderSettingsRepository {
    override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> = error("not used")
    override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = flowOf(ReaderSettingsDomainModel(ttsVoiceId = voiceId))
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
