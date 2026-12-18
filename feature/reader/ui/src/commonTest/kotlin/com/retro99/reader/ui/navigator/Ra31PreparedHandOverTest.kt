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
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.PreparedSentenceAudioSource
import com.retro99.reader.ui.tts.PreparedVoiceSettings
import com.retro99.reader.ui.tts.TtsSentenceAudioSource
import com.retro99.reader.ui.tts.TtsPreviewPlayback
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.tts.deleteTestTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
import kotlin.test.assertTrue

/**
 * The shared read aloud controller (Android, iPhone; web has its own) with fakes at the edges:
 * the page following the voice (RA-13), the kept sentence place (RA-9, RA-12) and reading on
 * after the reader closed (RA-11).
 */
/** RA-31 research: a hand-over into a chapter played from prepared audio, the player reporting itself. */
@OptIn(ExperimentalCoroutinesApi::class)
class Ra31PreparedHandOverTest {

    private val directory: Path = createTestDirectory("read-aloud-place")
    private val player = FakeTtsEnginePlayer()
    private val audioSource = FakeSentenceAudioSource(directory)
    private val page = Ra31Book()
    private var engine: TtsReadAloudEngine? = null
    private val controllers = mutableListOf<ReadAloudController>()

    /** The preferences store, which outlives every reader. */
    private var storedPlace: ReadAloudSentencePlace? = null
    private var otherDeviceReadAt: Long? = null

    /** Holds the place read back until completed (a slow preferences file). */
    private var placeReadGate: CompletableDeferred<Unit>? = null
    private var engineSource: TtsSentenceAudioSource = audioSource

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        controllers.forEach { it.close() }
        engine?.stop()
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    private fun TestScope.handOverAndCheck(settings: PreparedVoiceSettings) {
        val prepared = PreparedSentenceAudioSource(directory)
        val texts = page.sentencesOf("c2.xhtml").map { it.text }
        prepared.install("book-1", "local", "c2.xhtml", texts, settings, texts.map { 1_000L })
        engineSource = prepared
        player.reportsPlaybackItself = true
        val controller = open()
        listen(controller)
        // c1 plays out; then what ReaderSyncCoordinator does: the page first, then the voice.
        while (engine!!.currentSentence.value != null) {
            player.finishCurrentItem()
            runCurrent()
        }
        page.goToChapter("c2.xhtml")
        runCurrent()
        controller.playFromChapterStart("c2.xhtml")
        runCurrent()

        val seen = mutableListOf<String>()
        while (true) {
            val sentence = engine!!.currentSentence.value ?: break
            val counter = controller.sentenceNumber(sentence)
            val lit = page.highlights.lastOrNull()?.id
            seen += "${sentence.elementId}/n$counter/lit=$lit"
            player.finishCurrentItem()
            runCurrent()
        }
        val expected = (0 until 5).map { "c2-$it/n${it + 1}/lit=c2-$it" }
        assertEquals(expected, seen.take(5), "items queued=${player.queuedItems.map { it.mediaId }}")
        stopReading()
    }

    @Test
    fun `exact prepared audio`() = runTest { handOverAndCheck(PreparedVoiceSettings("en-us", "v1", 1f, 1f)) }

    @Test
    fun `prepared with another voice`() = runTest { handOverAndCheck(PreparedVoiceSettings("af_heart", "k1", 1f, 1f)) }

    @Test
    fun `prepared at another rate`() = runTest { handOverAndCheck(PreparedVoiceSettings("en-us", "v1", 1.5f, 1f)) }

    // ---- fixture ----

    private fun TestScope.stopReading() {
        engine?.stop()
        advanceTimeBy(2_000) // a keeper ends after its grace
        runCurrent()
    }

    private fun TestScope.engine(): TtsReadAloudEngine = engine ?: TtsReadAloudEngine(
        synthesizer = FakeTtsSynthesizer(),
        audioGenerator = engineSource,
        mediaSession = FakeReadAloudMediaSession(),
        playerProvider = FakeTtsEnginePlayerProvider(player),
        mainContext = UnconfinedTestDispatcher(testScheduler),
    ).also { created -> engine = created }

    private fun TestScope.open(): ReadAloudController {
        val controller = object : ReadAloudController(
            analytics = Ra31NoAnalytics,
            book = ReadAloudBook(
                bookUuid = "book-1",
                serverId = "local",
                bookType = BookType.EBOOK,
                title = { "A book" },
                cover = { null },
                savedSentencePlace = {
                    placeReadGate?.await()
                    storedPlace
                },
                saveSentencePlace = { place -> storedPlace = place },
                otherDeviceReadAtMs = { otherDeviceReadAt },
            ),
            bookController = page,
            engine = engine(),
            synthesizer = FakeTtsSynthesizer(),
            voicePacks = object : VoicePackSource {
                override suspend fun refreshManifestIfStale() = Unit
            },
            platform = object : ReadAloudPlatform {
                override suspend fun ensureNotificationPermission() = true
                override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) = Unit
                override fun isPowerSaveMode() = false
            },
            preparationStateHolder = TtsVoicePreparationStateHolder(),
            previewPlayer = Ra31NoPreview,
            wordAudioSource = object : WordAudioSource {
                override suspend fun synthesize(text: String, voiceId: String, rate: Float): WordAudioClip? = null
            },
            wordPlayer = object : WordPlayer {
                override suspend fun play(clip: WordAudioClip, speed: Float) = Unit
                override fun stop() = Unit
            },
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = object : com.retro99.reader.ui.tts.SupertonicTermsStore {
                override fun hasAcceptedCurrentTerms() = true
                override fun acceptCurrentTerms() = Unit
            },
            getReaderSettingsUseCase = GetReaderSettingsUseCase(Ra31Settings()),
        ) {
            override fun closedReaderChapterText(): ChapterTextSource = page.text
        }
        controllers += controller
        runCurrent()
        return controller
    }

    private fun TestScope.listen(controller: ReadAloudController) {
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        reportStarted()
    }

    private fun TestScope.reportStarted() {
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
    }
}

internal data class Ra31Highlight(val id: String, val goTo: Boolean, val turn: Boolean)

internal class Ra31Book : BookController {
    private val chapters = mapOf("c1.xhtml" to 3, "c2.xhtml" to 5, "c3.xhtml" to 2)
    val highlights = mutableListOf<Ra31Highlight>()
    val wentTo = mutableListOf<LocatorState>()
    var turns = 0
    var loadsChapters = true

    /** The sentences on the page shown; null: every one. */
    var visibleIds: Set<String>? = null

    override val hasMediaOverlays = false
    override val currentLocator = MutableStateFlow(locator("c1.xhtml"))
    override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = MutableSharedFlow()

    /** No page on screen (the Reader settings sheet's sample page took its place): [goToChapter] moves nothing. */
    override var hasPage = true

    /** As Android's: the first navigator emits one too, which a reader opened later gets replayed. */
    override val pageReloads = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1).apply { tryEmit(Unit) }

    /** Files with no text, as an image-only "Part" page. */
    var noText: Set<String> = emptySet()

    fun sentencesOf(href: String): List<TtsSentence> {
        if (href in noText) return emptyList()
        val id = href.substringBefore('.')
        return (0 until (chapters[href] ?: 0)).map { index ->
            TtsSentence(index = index, elementId = "$id-$index", text = "Sentence $id-$index.")
        }
    }

    /** The reader turns a page: none of the voice's sentences is on it. */
    fun turnByHand() {
        visibleIds = emptySet()
        currentLocator.value = currentLocator.value.copy(progression = 0.5)
    }

    val text = object : ChapterTextSource {
        override fun chapterHrefs() = chapters.keys.toList()
        override suspend fun chapterSource(chapterHref: String): String? = null
        override suspend fun sentenceTexts(chapterHref: String) = sentencesOf(chapterHref).map { it.text }
        override suspend fun readAloudSentences(chapterHref: String): List<TtsSentence>? {
            textGate?.await()
            return sentencesOf(chapterHref).takeUnless { chapterHref in unreadable }
        }
    }

    /** Holds a closed reader's chapter text read until completed. */
    var textGate: CompletableDeferred<Unit>? = null

    /** Chapters the book's text cannot give (read only from their page). */
    var unreadable: Set<String> = emptySet()

    override suspend fun getChapterSentences(): List<TtsSentence> = sentencesOf(currentLocator.value.href)
    override suspend fun readingOrderHrefs() = chapters.keys.toList()
    override suspend fun hasReadableContent() = true
    override fun goToChapter(href: String) {
        if (loadsChapters) currentLocator.value = locator(href)
    }

    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit

    override suspend fun highlightSentence(locator: LocatorState, sentenceDurationMs: Long, goToSentence: Boolean, turnWithVoice: Boolean) {
        highlights += Ra31Highlight(locator.fragments?.firstOrNull().orEmpty(), goToSentence, turnWithVoice)
        if (goToSentence) visibleIds = null
    }

    override fun goToNextPage() {
        turns++
    }

    override fun goToPreviousPage() = Unit
    override fun goToLocator(locator: LocatorState) {
        wentTo += locator
    }

    override fun setSettings(settings: ReaderSettingsUiModel) = Unit
    override fun goToPosition(position: PositionUiModel) = Unit
    override suspend fun checkSentenceVisibility(elementId: String) =
        if (visibleIds?.contains(elementId) != false) {
            SentenceVisibilityResult.FULLY_VISIBLE
        } else {
            SentenceVisibilityResult(visibleFraction = 0.0, needsPageTurn = false)
        }

    override suspend fun getChapterPageInfo(): ChapterInfo? = null
    override suspend fun getVisibleSentenceId(): String? = visibleIds?.firstOrNull()
    override fun close() = Unit

    fun locator(href: String) = LocatorState(
        href = href,
        type = "application/xhtml+xml",
        title = null,
        progression = null,
        position = null,
        totalProgression = null,
        fragments = null,
    )
}

internal object Ra31NoAnalytics : Analytics {
    @Deprecated("", level = DeprecationLevel.ERROR)
    override fun logException(throwable: Throwable, message: String?) = Unit
    override fun logEvent(event: AnalyticsEvent) = Unit
    override fun setUserId(userId: String?) = Unit
}

internal object Ra31NoPreview : TtsPreviewPlayback {
    override val state = MutableStateFlow(TtsPreviewState.IDLE)
    override suspend fun play(chunks: List<String>, voiceId: String?, rate: Float, pitch: Float) = false
    override fun stop() = Unit
    override fun close() = Unit
}

internal class Ra31Settings : ReaderSettingsRepository {
    override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> =
        error("not used")

    override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = flowOf(ReaderSettingsDomainModel(ttsVoiceId = "en-us"))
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
