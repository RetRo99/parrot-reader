package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path

/** RA-34: live reading makes the next chapter's first sentences ahead, and drops them on a move elsewhere. */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsReadAloudEngineNextChapterAheadTest {

    private val directory: Path = createTestDirectory("tts-next-chapter")
    private val player = FakeTtsEnginePlayer()
    private val audio = FakeSentenceAudioSource(directory)
    private var engine: TtsReadAloudEngine? = null
    private val asked = mutableListOf<String>()

    private val chapter = listOf(
        TtsSentence(index = 0, elementId = "p0", text = "Last chapter's one."),
        TtsSentence(index = 1, elementId = "p1", text = "Last chapter's two."),
    )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    @Test
    fun `RA-34 - near a chapter's end the next chapter's first sentences are made ahead`() = runTest {
        start()

        assertEquals(listOf("c1.xhtml"), asked)
        assertTrue("Next one." in audio.requestedTexts, "made ahead: ${audio.requestedTexts}")
        assertTrue("Next two." in audio.requestedTexts)
        assertFalse("Next three." in audio.requestedTexts, "only the opening")
    }

    @Test
    fun `RA-34 - another chapter picked drops the next chapter's synthesis`() = runTest {
        audio.deferredTexts += "Next one."
        start()
        assertTrue(audio.isAwaitingCompletion("Next one."))

        engine!!.setSentences(listOf(TtsSentence(index = 0, elementId = "q0", text = "Elsewhere.")))
        advanceUntilIdle()

        assertFalse(audio.isAwaitingCompletion("Next one."), "the work ahead was dropped")
    }

    @Test
    fun `RA-34 review - a stop in the hand-over gap drops the next chapter's synthesis`() = runTest {
        audio.deferredTexts += "Next one."
        start()
        endChapter()
        assertTrue(engine!!.isHandingOver)
        assertTrue(audio.isAwaitingCompletion("Next one."))

        engine!!.stop()
        advanceUntilIdle()

        assertFalse(audio.isAwaitingCompletion("Next one."), "the work ahead was dropped")
    }

    @Test
    fun `RA-34 review - another chapter picked in the hand-over gap drops the next chapter's synthesis`() = runTest {
        audio.deferredTexts += "Next one."
        start()
        endChapter()
        assertTrue(engine!!.isHandingOver)

        engine!!.setSentences(listOf(TtsSentence(index = 0, elementId = "q0", text = "Elsewhere.")))
        advanceUntilIdle()

        assertFalse(audio.isAwaitingCompletion("Next one."), "the work ahead was dropped")
    }

    @Test
    fun `RA-34 review - a jump within the chapter drops the next chapter's synthesis`() = runTest {
        audio.deferredTexts += "Next one."
        start()
        assertTrue(audio.isAwaitingCompletion("Next one."))

        launch { engine!!.playFrom(0, null, 1f, 1f, completeChapterOnEnd = true, showPlaybackNotification = false) }
        advanceUntilIdle()

        // Dropped, it is asked for again from the new place; kept, it would compete with the sentence jumped to.
        assertEquals(2, audio.requestedTexts.count { text -> text == "Next one." }, "${audio.requestedTexts}")
    }

    @Test
    fun `the next chapter starts when its first sentence is ready even while the second is generating`() = runTest {
        audio.deferredTexts += setOf("Next one.", "Next two.")
        start()
        endChapter()
        val playsBeforeHandover = player.commands.count { it == "play" }
        val engine = enterNextChapter()
        assertTrue(audio.isAwaitingCompletion("Next one."), "the hand-over's own chapter keeps it")

        launch { engine.playFrom(0, null, 1f, 1f, completeChapterOnEnd = true, showPlaybackNotification = false, handOver = true) }
        advanceUntilIdle()
        audio.completeSynthesis("Next one.")
        advanceUntilIdle()

        assertTrue(audio.isAwaitingCompletion("Next two."))
        assertEquals(playsBeforeHandover + 1, player.commands.count { it == "play" })
        assertEquals(1, audio.requestedTexts.count { text -> text == "Next one." }, "made once: ${audio.requestedTexts}")
        assertEquals("Next one.", engine.currentSentence.value?.text)
        audio.completeSynthesis("Next two.")
        advanceUntilIdle()
        assertEquals(1, audio.requestedTexts.count { text -> text == "Next two." }, "prefetch reused the opening's second clip")
    }

    @Test
    fun `stop cancels the hand-over and its pending opening audio`() = runTest {
        audio.deferredTexts += "Next one."
        start()
        endChapter()
        val engine = enterNextChapter()
        val opening = launch {
            engine.playFrom(0, null, 1f, 1f, completeChapterOnEnd = true, showPlaybackNotification = false, handOver = true)
        }
        advanceUntilIdle()
        assertTrue(audio.isAwaitingCompletion("Next one."))

        engine.stop()
        advanceUntilIdle()

        assertTrue(opening.isCancelled)
        assertFalse(audio.isAwaitingCompletion("Next one."))
        assertEquals(1, audio.requestedTexts.count { it == "Next one." })
    }

    private fun enterNextChapter(): TtsReadAloudEngine = engine!!.also { engine ->
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c2.xhtml"))
        engine.setSentences(
            listOf("Next one.", "Next two.", "Next three.").mapIndexed { index, text -> TtsSentence(index, "n$index", text) },
        )
    }

    /** The chapter's sentences play out: the engine is in the hand-over gap. */
    private fun TestScope.endChapter() {
        repeat(chapter.size + 1) {
            if (engine!!.isHandingOver) return
            player.finishCurrentItem()
            advanceUntilIdle()
        }
    }

    private fun TestScope.start() {
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audio,
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler),
        ).also { created -> engine = created }
        engine.nextChapterOpening = { _, href ->
            asked += href
            listOf("Next one.", "Next two.", "Next three.")
        }
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c1.xhtml"))
        engine.setSentences(chapter)
        launch {
            engine.playFrom(0, null, 1f, 1f, completeChapterOnEnd = true, showPlaybackNotification = false)
        }
        advanceUntilIdle()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        advanceUntilIdle()
    }
}
