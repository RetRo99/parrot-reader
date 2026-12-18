package com.retro99.reader.ui.navigator

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.tts.deleteTestTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * RA-57: the chapter hand-over with the page moved away from the voice. The shared controller,
 * the real engine and the screen's [ReaderSyncCoordinator], with a fake page (c1: 3 sentences,
 * c2: 5, c3: 2).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Ra57HandOverKeepsPageTest {

    private val directory: Path = createTestDirectory("ra57-hand-over")
    private val player = FakeTtsEnginePlayer().apply { reportsPlaybackItself = true }
    private val page = Ra31Book()
    private var engine: TtsReadAloudEngine? = null
    private var controller: ReadAloudController? = null
    private val coordinator = ReaderSyncCoordinator(page)
    private var storedPlace: ReadAloudSentencePlace? = null

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        coordinator.close()
        controller?.close()
        engine?.stop()
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    @Test
    fun `case 1 - a Contents pick keeps its page through the hand-over and Back to the voice shows the next chapter`() = runTest {
        val reader = listen()
        page.goToChapter("c3.xhtml") // the pick moves only the page (RA-41)
        runCurrent()

        playOutChapter()

        assertEquals("c3.xhtml", page.currentLocator.value.href, "the hand-over took the picked page away")
        assertEquals("c2.xhtml", engine!!.chapterHref)
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId, "the voice goes on into the next chapter")

        player.finishCurrentItem()
        runCurrent()
        reader.followVoice()
        runCurrent()
        assertEquals("c2.xhtml", page.currentLocator.value.href)
        assertEquals(Ra31Highlight("c2-1", goTo = true, turn = true), page.highlights.last(), "Back to the voice shows its sentence")
    }

    @Test
    fun `case 2 - a hand turn in the voice's chapter keeps its page through the hand-over`() = runTest {
        listen()
        page.turnByHand()
        runCurrent()

        playOutChapter()

        assertEquals(page.locator("c1.xhtml").copy(progression = 0.5), page.currentLocator.value, "the turned page stays")
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
    }

    @Test
    fun `case 3 - a hand turn into another chapter keeps its page through the hand-over - RA-13`() = runTest {
        page.goToChapter("c2.xhtml")
        listen()
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
        page.visibleIds = emptySet()
        page.currentLocator.value = page.locator("c1.xhtml").copy(progression = 0.9) // swiped back into c1
        runCurrent()

        playOutChapter()

        assertEquals(page.locator("c1.xhtml").copy(progression = 0.9), page.currentLocator.value)
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId)
    }

    @Test
    fun `case 4 - a page that follows the voice turns to the next chapter at the hand-over as before`() = runTest {
        listen()

        playOutChapter()

        assertEquals("c2.xhtml", page.currentLocator.value.href)
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
    }

    @Test
    fun `case 5 - after a pick and Back to the voice the page follows into the next chapter`() = runTest {
        val reader = listen()
        page.goToChapter("c3.xhtml")
        runCurrent()
        reader.followVoice()
        runCurrent()
        assertEquals("c1.xhtml", page.currentLocator.value.href)

        playOutChapter()

        assertEquals("c2.xhtml", page.currentLocator.value.href)
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
    }

    @Test
    fun `case 8 - a next chapter the book's text cannot give goes to its page as before`() = runTest {
        listen()
        page.goToChapter("c3.xhtml")
        runCurrent()
        page.unreadable = setOf("c2.xhtml")

        playOutChapter()

        assertEquals("c2.xhtml", page.currentLocator.value.href)
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
    }

    @Test
    fun `case 8 - a Stop while the next chapter is read from the book starts nothing`() = runTest {
        val reader = listen()
        page.goToChapter("c3.xhtml")
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        page.textGate = gate

        playOutChapter()
        reader.stop()
        gate.complete(Unit)
        runCurrent()

        assertEquals("c3.xhtml", page.currentLocator.value.href)
        assertNull(engine!!.currentSentence.value, "a stopped voice started the next chapter")
    }

    @Test
    fun `case 9 - the kept place is the voice's and not the page the reader moved to`() = runTest {
        val reader = listen()
        page.goToChapter("c3.xhtml")
        runCurrent()

        playOutChapter()
        reader.pause() // a pause writes the place at once
        runCurrent()

        assertEquals("c3.xhtml", page.currentLocator.value.href)
        assertEquals("c2.xhtml", storedPlace?.href)
        assertEquals("c2-0", storedPlace?.elementId)
    }

    @Test
    fun `round 1 - a next file with no text is walked past off the page and the page stays`() = runTest {
        page.noText = setOf("c2.xhtml") // an image-only Part page between chapters
        listen()
        page.turnByHand()
        runCurrent()

        playOutChapter()

        assertEquals(page.locator("c1.xhtml").copy(progression = 0.5), page.currentLocator.value, "the turned page stays")
        assertEquals("c3.xhtml", engine!!.chapterHref)
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId, "the voice walks on to the next file with text")
    }

    @Test
    fun `round 1 - no file with text after the chapter ends the book quietly on the last page read as before`() = runTest {
        page.noText = setOf("c2.xhtml", "c3.xhtml")
        val reader = listen()
        page.turnByHand()
        runCurrent()

        playOutChapter()
        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(reader.isBookEnded, "the book ended")
        assertNull(engine!!.currentSentence.value)
        assertEquals("c1.xhtml", page.currentLocator.value.href, "on the last page read")
    }

    @Test
    fun `no page on screen - a chapter that ends goes on and the page follows the voice when it returns`() = runTest {
        listen()
        // The Reader settings sheet's sample page took the book page's place: nothing to turn.
        page.hasPage = false
        page.loadsChapters = false

        playOutChapter()
        advanceTimeBy(2 * READ_ALOUD_CHAPTER_READY_TIMEOUT_MS)
        runCurrent()

        assertEquals("c2.xhtml", engine!!.chapterHref, "the hand-over did not go on into the next chapter")
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)

        // The sheet closes: a new page, which goes to the voice with its highlight.
        page.hasPage = true
        page.loadsChapters = true
        page.pageReloads.tryEmit(Unit)
        runCurrent()

        assertEquals("c2.xhtml", page.currentLocator.value.href)
        assertEquals(Ra31Highlight("c2-0", goTo = true, turn = true), page.highlights.last())
    }

    @Test
    fun `QA-BUG-0723 - Play after the page was turned away from the paused voice takes the page back to it`() = runTest {
        val reader = listen()
        reader.pause()
        runCurrent()
        player.reportPlaying(false)
        runCurrent()
        page.turnByHand() // a tap in the page's edge zone as the controls hide: the voice's sentence is off the page
        runCurrent()
        assertFalse(reader.isFollowingVoice.first(), "the turned page still follows the voice")

        reader.togglePlayback()
        runCurrent()
        player.reportPlaying(true)
        runCurrent()

        assertTrue(reader.isFollowingVoice.first(), "Play left the page off the voice (Back to listening stays up)")
        assertEquals(Ra31Highlight("c1-0", goTo = true, turn = true), page.highlights.last(), "the page did not go to the sentence read")
    }

    // ---- fixture ----

    /** Plays the voice's chapter to its end; the coordinator then hands over. */
    private fun TestScope.playOutChapter() {
        val chapter = engine!!.chapterHref
        while (engine!!.chapterHref == chapter && engine!!.currentSentence.value != null) {
            player.finishCurrentItem()
            runCurrent()
        }
        advanceTimeBy(100)
        runCurrent()
    }

    private fun TestScope.listen(): ReadAloudController {
        val reader = open()
        backgroundScope.launch { reader.enableSentencePlayback() }
        runCurrent()
        coordinator.startNarration(backgroundScope, reader)
        reader.togglePlayback()
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
        return reader
    }

    private fun TestScope.open(): ReadAloudController {
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = FakeSentenceAudioSource(directory),
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = UnconfinedTestDispatcher(testScheduler),
        ).also { engine = it }
        val reader = object : ReadAloudController(
            analytics = Ra31NoAnalytics,
            book = ReadAloudBook(
                bookUuid = "book-1",
                serverId = "local",
                bookType = BookType.EBOOK,
                title = { "A book" },
                cover = { null },
                savedSentencePlace = { storedPlace },
                saveSentencePlace = { place -> storedPlace = place },
                otherDeviceReadAtMs = { null },
            ),
            bookController = page,
            engine = created,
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
        controller = reader
        runCurrent()
        return reader
    }
}
