package com.retro99.reader.ui.navigator

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.TtsPlaybackInfo
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.tts.deleteTestTree
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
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

/** RA-2: one highlight per sentence, with that sentence's own length. */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsSentenceHighlightTest {

    private val directory: Path = createTestDirectory("tts-highlight")
    private val player = FakeTtsEnginePlayer()
    private val audio = FakeSentenceAudioSource(directory).apply {
        durationsByText["Sentence zero."] = 2_000L
        durationsByText["Sentence one."] = 5_000L
        durationsByText["Sentence two."] = 3_000L
    }
    private var engine: TtsReadAloudEngine? = null

    private val sentences = listOf(
        TtsSentence(index = 0, elementId = "p0", text = "Sentence zero."),
        TtsSentence(index = 1, elementId = "p1", text = "Sentence one."),
        TtsSentence(index = 2, elementId = "p2", text = "Sentence two."),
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
    fun `RA-2 - the next sentence is highlighted once with its own length when the player does not know it yet`() = runTest {
        // ExoPlayer's duration right after an automatic move to the next item: C.TIME_UNSET.
        player.reportedDurationMs = Long.MIN_VALUE + 1
        val highlights = readTwoSentences()

        assertEquals(listOf(0 to 2_000L, 1 to 5_000L), highlights)
    }

    @Test
    fun `RA-2 - the next sentence is highlighted once although the player still reports the last item's length`() = runTest {
        player.reportedDurationMs = 2_000L
        val highlights = readTwoSentences()

        assertEquals(listOf(0 to 2_000L, 1 to 5_000L), highlights)
    }

    @Test
    fun `RA-2 - a player length a few ms off the file's does not highlight the sentence again`() = runTest {
        player.reportedDurationMs = 2_004L
        val highlights = readTwoSentences()

        assertEquals(listOf(0, 1), highlights.map { (index, _) -> index })
    }

    private fun TestScope.readTwoSentences(): List<Pair<Int, Long>> {
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audio,
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler),
        ).also { created -> engine = created }
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        engine.setSentences(sentences)
        val highlights = mutableListOf<Pair<Int, Long>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            followSentenceHighlight(engine) { sentence, durationMs -> highlights += sentence.index to durationMs }
        }
        launch { engine.playFrom(0, null, 1f, 1f, showPlaybackNotification = false) }
        advanceUntilIdle()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        advanceUntilIdle()
        player.finishCurrentItem()
        advanceUntilIdle()
        return highlights
    }
}
