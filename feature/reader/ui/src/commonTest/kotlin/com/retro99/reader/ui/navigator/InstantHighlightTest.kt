package com.retro99.reader.ui.navigator

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.ReadAloudChunk
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.createTestDirectory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Instant highlight: a double-tapped sentence is lit at once, while the voice loads, on the shared
 * [ReadAloudController] (Android and iPhone) with a real engine and fakes at the edges.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InstantHighlightTest {

    private val player = FakeTtsEnginePlayer()
    private val mediaSession = FakeReadAloudMediaSession()
    private val audioSource = FakeSentenceAudioSource(createTestDirectory("instant-highlight"))
    private val book = LitBook()
    private var engine: TtsReadAloudEngine? = null
    private var controller: ReadAloudController? = null
    private var loaded: () -> Pair<String?, List<TtsSentence>> = { null to emptyList() }
    private val leftLibrary = MutableSharedFlow<Unit>()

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
    fun `a visible facing resource reads its own text without replacing the primary page`() = runTest {
        book.facingResource = "c2.xhtml"
        val controller = start()

        controller.playFromSentence("s4", "c2.xhtml")
        runCurrent()
        startedPlaying()
        runCurrent()

        assertEquals(emptyList(), book.facingNavigationRequests)
        assertEquals("Facing text.", engine!!.currentSentence.value?.text)
        assertEquals("c2.xhtml", book.litHref)
    }

    @Test
    fun `the first facing tap resolves its authored ID to the generated sentence on that resource`() = runTest {
        book.facingResource = "c2.xhtml"
        book.facingExtraction = CompletableDeferred(listOf(TtsSentence(0, "parrot-sentence-3", "Facing text.")))
        book.facingAnchor = "parrot-sentence-3"
        val controller = start()
        controller.playFromSentence("s4", "c2.xhtml")
        runCurrent()
        startedPlaying()
        runCurrent()

        assertEquals("Facing text.", engine!!.currentSentence.value?.text)
        assertEquals("c2.xhtml", book.litHref)
    }

    @Test
    fun `ordinary Play on a fixed spread reads its primary resource`() = runTest {
        book.facingResource = "c2.xhtml"
        val controller = start()

        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        runCurrent()

        assertEquals("Primary text.", engine!!.currentSentence.value?.text)
        assertEquals("c1.xhtml", book.litHref)
    }

    @Test
    fun `a facing page that departed during extraction cannot start or light its sentence`() = runTest {
        book.facingResource = "c2.xhtml"
        val controller = start()
        val extraction = CompletableDeferred<List<TtsSentence>>()
        book.facingExtraction = extraction

        controller.playFromSentence("s4", "c2.xhtml")
        runCurrent()
        book.facingResource = null
        extraction.complete(listOf(TtsSentence(0, "s4", "Retired page.")))
        runCurrent()

        assertEquals(null, engine!!.currentSentence.value)
        assertEquals(null, book.litHref)
    }

    @Test
    fun `a facing start that fails at the last check leaves the loaded sentences as they were`() = runTest {
        book.facingResource = "c2.xhtml"
        val controller = start()
        controller.playFromSentence("s4", "c1.xhtml")
        runCurrent()
        startedPlaying()
        runCurrent()
        val before = loaded()
        assertEquals("c1.xhtml", before.first, "precondition: the primary page is loaded")

        book.visibleChecksLeft = 4 // the facing tap's checks pass until the one just before the voice starts
        controller.playFromSentence("s4", "c2.xhtml")
        runCurrent()

        assertEquals(before, loaded(), "a failed facing start left its sentences loaded")
    }

    @Test
    fun `a double-tapped sentence is lit before any audio plays`() = runTest {
        audioSource.deferredTexts += "Sentence c1-1." // a voice whose model is still loading
        val controller = start()

        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()

        assertEquals(false, engine!!.isPlaying.value, "precondition: no audio yet")
        assertEquals("c1-1", book.lit, "nothing lit while the voice loads: ${book.log}")
    }

    @Test
    fun `the tapped sentence stays lit when the voice starts on it`() = runTest {
        audioSource.deferredTexts += "Sentence c1-1."
        val controller = start()

        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()
        assertEquals("c1-1", book.lit, "precondition: lit while loading: ${book.log}")
        audioSource.completeSynthesis("Sentence c1-1.")
        runCurrent()
        startedPlaying()

        assertEquals("c1-1", engine!!.currentSentence.value?.elementId)
        assertEquals("c1-1", book.lit, "the light left the sentence read: ${book.log}")
    }

    @Test
    fun `a second double tap while loading moves the light and reads from there`() = runTest {
        audioSource.deferredTexts += listOf("Sentence c1-1.", "Sentence c1-2.")
        val controller = start()
        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()

        controller.playFromSentence("c1-2", "c1.xhtml")
        runCurrent()
        assertEquals("c1-2", book.lit, "the light stayed on the first sentence: ${book.log}")
        audioSource.completeSynthesis("Sentence c1-2.")
        runCurrent()
        startedPlaying()

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "reading did not start at the second tap")
        assertEquals("c1-2", book.lit)
    }

    @Test
    fun `a start that fails while loading takes the light off`() = runTest {
        audioSource.deferredTexts += "Sentence c1-1."
        audioSource.failingTexts += "Sentence c1-1."
        val controller = start()

        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()
        assertEquals("c1-1", book.lit, "precondition: lit while loading: ${book.log}")
        audioSource.completeSynthesis("Sentence c1-1.") // the voice cannot make it
        runCurrent()

        assertTrue(book.log.any { it == "light c1-1" }, "the sentence was never lit: ${book.log}")
        assertNull(book.lit, "the light stayed after the start failed: ${book.log}")
    }

    @Test
    fun `a pause while loading takes the light off`() = runTest {
        audioSource.deferredTexts += "Sentence c1-1."
        val controller = start()
        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()
        assertEquals("c1-1", book.lit, "precondition: lit while loading: ${book.log}")

        controller.togglePlayback()
        runCurrent()

        assertNull(book.lit, "the light stayed after the start was cancelled: ${book.log}")
    }

    @Test
    fun `a pause while loading another sentence gives back the sentence the voice holds`() = runTest {
        audioSource.deferredTexts += "Sentence c1-2."
        val controller = start()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        assertEquals("c1-0", book.lit, "precondition: the playing sentence is lit: ${book.log}")

        controller.playFromSentence("c1-2", "c1.xhtml")
        runCurrent()
        assertEquals("c1-2", book.lit, "precondition: the tapped sentence is lit: ${book.log}")
        controller.togglePlayback()
        runCurrent()

        assertEquals("c1-0", book.lit, "the light did not return to the sentence the voice holds (engine holds ${engine!!.currentSentence.value?.elementId}): ${book.log}")
    }

    @Test
    fun `a page turned to while loading takes the early light off`() = runTest {
        audioSource.deferredTexts += "Sentence c1-1."
        val controller = start()
        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()
        assertEquals("c1-1", book.lit, "precondition: lit while loading: ${book.log}")

        book.turnPage()
        runCurrent()

        assertNull(book.lit, "the early light stayed on a page the reader left: ${book.log}")
    }

    @Test
    fun `a page that still holds the tapped sentence keeps the early light when it is reported again`() = runTest {
        audioSource.deferredTexts += "Sentence c1-1."
        val controller = start()
        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()

        book.pages.currentLocator.value = book.pages.currentLocator.value.copy(progression = 0.1)
        runCurrent()

        assertEquals("c1-1", book.lit, "the light went with a report of the same page: ${book.log}")
    }

    @Test
    fun `a chapter turned to while loading takes the early light off`() = runTest {
        audioSource.deferredTexts += "Sentence c1-1."
        val controller = start()
        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()

        book.pages.goToChapter("c2.xhtml")
        runCurrent()

        assertNull(book.lit, "the early light stayed on a chapter the reader left: ${book.log}")
    }

    @Test
    fun `a cancel after moving to another chapter does not bring back the light of the first chapter`() = runTest {
        audioSource.deferredTexts += "Sentence c1-2."
        val controller = start()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        assertEquals("c1-0", book.lit, "precondition: the playing sentence is lit: ${book.log}")
        controller.playFromSentence("c1-2", "c1.xhtml")
        runCurrent()
        book.pages.goToChapter("c2.xhtml")
        runCurrent()
        val before = book.log.size

        controller.togglePlayback() // the user cancels the start
        runCurrent()

        assertNull(book.lit, "a light came back on chapter two: ${book.log.drop(before)}")
    }

    @Test
    fun `the early light is the part of a long sentence the voice reads`() = runTest {
        book.splitElement = "c1-1"
        audioSource.deferredTexts += "First part of c1-1."
        val controller = start()

        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()
        val whileLoading = book.litChunk
        audioSource.completeSynthesis("First part of c1-1.")
        runCurrent()
        startedPlaying()

        assertEquals("c1-1", book.lit)
        assertTrue(book.litChunk != null, "the voice reads a part, but the page lights it whole: ${book.log}")
        assertEquals(book.litChunk, whileLoading, "the light changed when the voice started: ${book.log}")
    }

    @Test
    fun `a page drawn again while a tapped sentence loads is drawn with the tapped sentence`() = runTest {
        audioSource.deferredTexts += "Sentence c1-2."
        val controller = start()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        controller.playFromSentence("c1-2", "c1.xhtml")
        runCurrent()

        book.marks = SentenceMarks.MISSING // the page was built again, as a rotation does
        book.pageReloads.emit(Unit)
        book.pageReloads.emit(Unit)
        runCurrent()

        assertEquals("c1-2", book.lit, "the rotation drew the sentence the voice left: ${book.log}")
    }

    /** The cleanup of a tap runs in launched coroutines: here they wait in a queue, so a test can order them. */
    private fun TestScope.queueLaunches() = Dispatchers.setMain(StandardTestDispatcher(testScheduler))

    @Test
    fun `a tap then a page move then a cancel all queued leave nothing lit`() = runTest {
        queueLaunches()
        audioSource.deferredTexts += "Sentence c1-2."
        val controller = start()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        runCurrent()
        assertEquals("c1-0", book.lit, "precondition: the playing sentence is lit: ${book.log}")

        controller.playFromSentence("c1-2", "c1.xhtml")
        book.pages.goToChapter("c2.xhtml")
        controller.togglePlayback()
        runCurrent()

        assertNull(book.lit, "a light stayed on chapter two: ${book.log}")
    }

    @Test
    fun `a page move that comes before the tap is handled still ends with no early light on the new chapter`() = runTest {
        queueLaunches()
        audioSource.deferredTexts += "Sentence c1-1."
        val controller = start()

        book.pages.goToChapter("c2.xhtml")
        controller.playFromSentence("c1-1", "c1.xhtml") // read as a tap on chapter one: the page report has not been handled yet
        runCurrent()

        assertNull(book.lit, "the early light of chapter one stayed on chapter two: ${book.log}")
    }

    @Test
    fun `a tap then a page move then the voice starting lights nothing in between`() = runTest {
        queueLaunches()
        audioSource.deferredTexts += "Sentence c1-1."
        val controller = start()
        controller.playFromSentence("c1-1", "c1.xhtml")
        book.pages.goToChapter("c2.xhtml")
        runCurrent()
        assertNull(book.lit, "precondition: the page move took the early light off: ${book.log}")
        val before = book.log.size

        audioSource.completeSynthesis("Sentence c1-1.")
        runCurrent()
        startedPlaying()
        runCurrent()

        assertEquals("c1-1", engine!!.currentSentence.value?.elementId, "the start was lost")
        assertTrue(book.log.drop(before).none { it == "light c1-2" }, "a sentence nobody tapped was lit: ${book.log.drop(before)}")
    }

    @Test
    fun `the voice starting before the tap is handled ends with the voice's sentence lit and its real duration kept`() = runTest {
        queueLaunches()
        val controller = start()

        controller.playFromSentence("c1-1", "c1.xhtml") // the tap's own launch is still queued
        startedPlaying() // audio starts first
        runCurrent()
        assertEquals("c1-1", engine!!.currentSentence.value?.elementId, "precondition: the voice reads the tapped sentence")
        book.durations.clear()
        book.marks = SentenceMarks.MISSING // the page is built again, as a rotation does
        book.pageReloads.emit(Unit)
        book.pageReloads.emit(Unit)
        runCurrent()

        assertEquals("c1-1", book.lit, "the voice's sentence is not lit: ${book.log}")
        assertTrue(book.durations.isNotEmpty() && book.durations.all { it > 0 }, "the page was drawn again from a zero duration: ${book.durations}")
        controller.togglePlayback()
        runCurrent()
        assertEquals("c1-1", book.lit, "a stuck loading state gave back an old light on pause: ${book.log}")
    }

    @Test
    fun `the tap handled before the voice starts ends with the voice's sentence lit and its real duration kept`() = runTest {
        audioSource.deferredTexts += "Sentence c1-1."
        val controller = start()

        controller.playFromSentence("c1-1", "c1.xhtml")
        runCurrent()
        assertEquals("c1-1", book.lit, "precondition: lit while loading: ${book.log}")
        audioSource.completeSynthesis("Sentence c1-1.")
        runCurrent()
        startedPlaying()
        runCurrent()
        book.durations.clear()
        book.marks = SentenceMarks.MISSING
        book.pageReloads.emit(Unit)
        book.pageReloads.emit(Unit)
        runCurrent()

        assertEquals("c1-1", book.lit, "the voice's sentence is not lit: ${book.log}")
        assertTrue(book.durations.isNotEmpty() && book.durations.all { it > 0 }, "the page was drawn again from a zero duration: ${book.durations}")
        controller.togglePlayback()
        runCurrent()
        assertEquals("c1-1", book.lit, "a stuck loading state gave back an old light on pause: ${book.log}")
    }

    private fun startedPlaying() {
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
    }

    private fun TestScope.start(): ReadAloudController {
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audioSource,
            mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = UnconfinedTestDispatcher(testScheduler),
        ).also { created -> engine = created }
        val controller = object : ReadAloudController(
            analytics = ControlsNoAnalytics,
            book = ReadAloudBook("book-1", "server", BookType.EBOOK, title = { "A book" }, cover = { null }, leftLibrary = leftLibrary),
            bookController = book,
            engine = engine,
            synthesizer = FakeTtsSynthesizer(),
            voicePacks = object : VoicePackSource {
                override suspend fun refreshManifestIfStale() = Unit
            },
            platform = object : ReadAloudPlatform {
                override suspend fun ensureNotificationPermission(): Boolean = true
                override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) = Unit
                override fun cancelVoicePreparation(voicePackage: NeuralVoicePackage) = Unit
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
            getReaderSettingsUseCase = GetReaderSettingsUseCase(InstantSettingsRepository()),
        ) {
            init { loaded = { sentencesChapterHref to sentences } }
        }.also { created -> controller = created }
        runCurrent()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        return controller
    }
}

/** A page that remembers which sentence it lights, with every change in order. */
private class LitBook(val pages: TwoChapterBook = TwoChapterBook()) : BookController by pages {
    var litHref: String? = null
        private set
    var lit: String? = null
        private set
    var litChunk: ReadAloudChunk? = null
        private set
    val log = mutableListOf<String>()

    /** The duration of every highlight asked for: what a page turn is timed from. */
    val durations = mutableListOf<Long>()

    /** What the page answers when asked whether a sentence is on it: false after a page turn. */
    var sentencesOnPage = true

    /** When set, chapter one reads this element in two parts (indexes 1 and 2), as a long sentence is. */
    var splitElement: String? = null
    var marks = SentenceMarks.PRESENT
    var facingResource: String? = null
    var facingExtraction: CompletableDeferred<List<TtsSentence>>? = null
    var facingAnchor: String? = null

    override suspend fun runPageScriptIn(href: String, script: () -> String): String? =
        facingAnchor.takeIf { href == facingResource }
    val facingNavigationRequests = mutableListOf<String>()

    /** When set, the page keeps answering true this many more times, then the spread is gone. */
    var visibleChecksLeft: Int? = null

    override fun isVisibleFixedResource(href: String): Boolean =
        stillVisible() &&
        facingResource != null && (href == facingResource || href == pages.currentLocator.value.href)

    private fun stillVisible(): Boolean {
        val left = visibleChecksLeft ?: return true
        visibleChecksLeft = left - 1
        return left > 0
    }

    override suspend fun getVisibleFixedChapterSentences(href: String): List<TtsSentence> =
        if (href == facingResource) facingExtraction?.await() ?: listOf(TtsSentence(0, "s4", "Facing text."))
        else listOf(TtsSentence(0, "s4", "Primary text."))

    override fun goToChapter(href: String) {
        if (href == facingResource) {
            facingNavigationRequests += href
            return // Readium keeps reporting the first resource of a fixed spread.
        }
        pages.goToChapter(href)
    }
    override val pageReloads = MutableSharedFlow<Unit>(replay = 2)

    private fun light(locator: LocatorState) {
        litHref = locator.href
        lit = locator.fragments?.firstOrNull()
        litChunk = locator.readAloudChunk
        log += "light $lit" + (locator.readAloudChunk?.let { " chunk ${it.start}-${it.end}" } ?: "")
    }

    /** A page turn inside the chapter: the page shows other text. */
    fun turnPage() {
        sentencesOnPage = false
        pages.currentLocator.value = pages.currentLocator.value.copy(progression = 0.5)
    }

    override suspend fun getChapterSentences(): List<TtsSentence> {
        val split = splitElement
        if (split == null || pages.currentLocator.value.href != "c1.xhtml") return pages.getChapterSentences()
        return listOf(
            TtsSentence(0, "c1-0", "Sentence c1-0."),
            TtsSentence(1, split, "First part of $split.", rawText = "First part of $split."),
            TtsSentence(2, split, "Second part of $split.", rawText = "Second part of $split."),
            TtsSentence(3, "c1-2", "Sentence c1-2."),
        )
    }

    override suspend fun sentenceMarks(): SentenceMarks = marks

    override suspend fun checkSentenceVisibility(elementId: String) =
        if (sentencesOnPage) SentenceVisibilityResult.FULLY_VISIBLE else SentenceVisibilityResult(visibleFraction = 0.0, needsPageTurn = false)

    override suspend fun highlightSentence(locator: LocatorState, sentenceDurationMs: Long, goToSentence: Boolean, turnWithVoice: Boolean) {
        durations += sentenceDurationMs
        light(locator)
    }

    override suspend fun drawSentenceHighlight(locator: LocatorState) = light(locator)

    override suspend fun followSentence(
        locator: LocatorState,
        sentenceDurationMs: Long,
        goToSentence: Boolean,
        turnWithVoice: Boolean,
        drawn: Boolean,
    ) {
        durations += sentenceDurationMs
        if (!drawn) light(locator)
    }

    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = light(locator)

    override suspend fun clearSentenceHighlight() {
        litHref = null
        lit = null
        litChunk = null
        log += "clear"
    }
}

private class InstantSettingsRepository : ReaderSettingsRepository {
    override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> =
        error("not used")

    override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = flowOf(ReaderSettingsDomainModel())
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
