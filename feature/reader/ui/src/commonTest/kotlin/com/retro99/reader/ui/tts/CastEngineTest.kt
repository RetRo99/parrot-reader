package com.retro99.reader.ui.tts

import com.retro99.reader.domain.cast.SpokenPiece
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** Cast in the read-aloud engine: a sentence the cast names is made piece by piece in each voice; the others are untouched. */
@OptIn(ExperimentalCoroutinesApi::class)
class CastEngineTest {
    private val dir = createTestDirectory("cast-engine")
    private val source = FakeSentenceAudioSource(dir)
    private val info = TtsPlaybackInfo("local", "book-1", com.retro99.books.domain.model.BookType.EBOOK, "Book", "Chapter", null, "c.xhtml")
    private val sentences = listOf(
        TtsSentence(0, "p0", "Narration one."),
        TtsSentence(1, "p1", "“Hello,” said Anne."),
        TtsSentence(2, "p2", "Narration two."),
    )

    private var created: TtsReadAloudEngine? = null

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @AfterTest fun tearDown() { created?.close(); Dispatchers.resetMain() }

    private fun TestScope.engine() = TtsReadAloudEngine(
        synthesizer = FakeTtsSynthesizer(), audioGenerator = source, mediaSession = FakeReadAloudMediaSession(),
        playerProvider = FakeTtsEnginePlayerProvider(FakeTtsEnginePlayer()), mainContext = StandardTestDispatcher(testScheduler),
    ).also { created = it }

    @Test fun `a sentence the cast names is made in each piece's voice and the others stay in the narrator's`() = runTest {
        val engine = engine()
        engine.castSource = { _, _, _ ->
            listOf(null, listOf(SpokenPiece("“Hello,”", "voice-anne"), SpokenPiece("said Anne.", "narr")), null)
        }
        engine.setPlaybackInfo(info)
        engine.setSentences(sentences)
        val job = launchPlay(engine)
        advanceUntilIdle()
        val byText = source.requests.groupBy({ it.text }, { it.voiceId })
        assertTrue("voice-anne" in byText.getValue("“Hello,”"), "the quote is made in its speaker's voice: $byText")
        assertTrue("narr" in byText.getValue("said Anne."), "the tag in the narrator's: $byText")
        assertTrue(byText.getValue("Narration one.").all { it == "narr" } && "Narration two." !in byText.filterValues { "voice-anne" in it }, "narration is unchanged: $byText")
        job.cancel()
    }

    @Test fun `with no cast source every sentence is made whole in the one voice`() = runTest {
        val engine = engine()
        engine.setPlaybackInfo(info)
        engine.setSentences(sentences)
        val job = launchPlay(engine)
        advanceUntilIdle()
        assertTrue(source.requests.map { it.text }.contains("“Hello,” said Anne."))
        assertTrue(source.requests.none { it.voiceId == "voice-anne" })
        job.cancel()
    }

    @Test fun `a plan build that was cancelled leaves nothing behind and the next call builds the real plan`() = runTest {
        val engine = engine()
        var calls = 0
        engine.castSource = { _, _, _ ->
            if (++calls == 1) CompletableDeferred<Unit>().await()
            listOf(null, listOf(SpokenPiece("“Hello,”", "voice-anne"), SpokenPiece("said Anne.", "narr")), null)
        }
        engine.setPlaybackInfo(info)
        engine.setSentences(sentences)
        val first = launchPlay(engine)
        advanceUntilIdle()
        first.cancel()
        advanceUntilIdle()
        val second = launchPlay(engine)
        advanceUntilIdle()
        assertTrue(calls == 2, "the plan was asked again: $calls")
        assertTrue(source.requests.any { it.voiceId == "voice-anne" }, "the quote is in its speaker's voice: ${source.requests}")
        second.cancel()
    }

    @Test fun `a joined cast file is reported to the cache and pinned while queued then unpinned when the queue is dropped`() = runTest {
        source.realWav = true
        val engine = engine()
        engine.castSource = { _, _, _ ->
            listOf(null, listOf(SpokenPiece("“Hello,”", "voice-anne"), SpokenPiece("said Anne.", "narr")), null)
        }
        engine.setPlaybackInfo(info)
        engine.setSentences(sentences)
        val job = launchPlay(engine)
        advanceUntilIdle()
        val joined = source.storedFiles.filter { it.name.startsWith("cast-") }
        assertTrue(joined.isNotEmpty(), "the joined file was reported to the cache: ${source.storedFiles}")
        assertTrue(source.pinnedFiles.containsAll(joined), "and pinned: ${source.pinnedFiles}")
        assertTrue(source.unpinnedFiles.isEmpty(), "still held while queued")
        job.cancel()
        engine.close()
        assertTrue(source.unpinnedFiles.containsAll(joined), "released with the queue: ${source.unpinnedFiles}")
    }

    private fun TestScope.launchPlay(engine: TtsReadAloudEngine) =
        launch { engine.playFrom(0, "narr", 1f, 1f, showPlaybackNotification = false) }
}
