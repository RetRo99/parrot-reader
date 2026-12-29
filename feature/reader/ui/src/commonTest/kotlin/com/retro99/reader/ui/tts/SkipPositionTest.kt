package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineExceptionHandler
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

/** skip-position (QA-BUG-3030, QA-BUG-3037): the position shown while another sentence is made, and what Next does to the playing one. */
@OptIn(ExperimentalCoroutinesApi::class)
class SkipPositionTest {
    private val directory: Path = createTestDirectory("tts-skip-position")
    private val player = FakeTtsEnginePlayer()
    private val audioSource = FakeSentenceAudioSource(directory)
    private val mediaSession = FakeReadAloudMediaSession()
    private val uncaught = mutableListOf<Throwable>()
    private var engine: TtsReadAloudEngine? = null
    private val finished = mutableListOf<Int>()
    private val info = TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml", isLastChapter = true)
    private val parts = TtsSentenceChunker.parts(LONG)
    private val sentences = listOf(TtsSentence(0, "p0", "Short one."), TtsSentence(1, "p1", LONG), TtsSentence(2, "p2", "Short three."))

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @AfterTest fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    private fun TestScope.start(): TtsReadAloudEngine {
        audioSource.workPerSpeech = 0.6 // a slow voice: long sentences are made in parts
        sentences.forEach { audioSource.durationsByText[it.text] = it.text.length * 60L }
        parts.forEach { audioSource.durationsByText[it] = it.length * 60L }
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(), audioGenerator = audioSource, mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> uncaught += error },
        ).also { engine = it }
        created.clockMs = { testScheduler.currentTime }
        created.setPlaybackInfo(info)
        created.setSentences(sentences)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { created.finishedSentences.collect { finished += it.index } }
        launch { created.playFrom(0, NEURAL, 1f, 1f, completeChapterOnEnd = true, showPlaybackNotification = true) }
        return created
    }

    private fun startedPlaying() {
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
    }

    @Test
    fun `the position while the player is on another sentence is the start of the timeline's sentence`() {
        val timeline = TtsChapterTimeline.fromDurations(listOf(10_000L, 8_000L, 6_000L))
        val start = timeline.chapterPositionMs(1, 0L, 1_000L)
        // The old item (sentence 0) is 9.5 s in; the timeline is already on sentence 1.
        assertEquals(start, timeline.chapterPositionMs(1, 9_500L, 10_000L, itemSentenceIndex = 0), "whole item")
        assertEquals(start, timeline.chapterPositionMs(1, 9_500L, 10_000L, partStartMs = 3_000L, itemSentenceIndex = 0), "a part")
        assertEquals(start, timeline.chapterPositionMs(1, 0L, 0L, itemSentenceIndex = -1), "no item")
        assertEquals(start + 4_000L, timeline.chapterPositionMs(1, 4_000L, 8_000L, itemSentenceIndex = 1), "its own item")
    }

    @Test
    fun `an item whose id names no sentence index such as translated listening keeps moving inside its sentence`() {
        val timeline = TtsChapterTimeline.fromDurations(listOf(10_000L, 8_000L, 6_000L))
        val start = timeline.chapterPositionMs(1, 0L, 1_000L)
        // Translated listening names its items "tts:book:t1": not a sentence index the timeline can compare.
        assertEquals(start + 4_000L, timeline.chapterPositionMs(1, 4_000L, 8_000L, itemSentenceIndex = ttsItemSentenceIndex("tts:book-1:t1")))
    }

    @Test
    fun `Next stops the old sentence at once while the next one is made`() = runTest {
        audioSource.deferredTexts += parts[0]
        val engine = start()
        advanceUntilIdle()
        startedPlaying()
        assertEquals("tts:book-1:0", player.currentMediaId)
        engine.skipToNextSentence()
        advanceUntilIdle()
        assertNotEquals("tts:book-1:0", player.currentMediaId, "the old sentence is still the player's item: ${player.commands.takeLast(5)}")
        assertEquals(emptyList(), finished, "a skipped sentence was reported heard")
        audioSource.completeSynthesis(parts[0])
        advanceUntilIdle()
        assertEquals("tts:book-1:1", player.currentMediaId)
    }

    @Test
    fun `Next onto a sentence made in parts starts at part 0 and queues each part once in order`() = runTest {
        val engine = start()
        advanceUntilIdle()
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()
        startedPlaying()
        val ours = player.items.filter { it.mediaId == "tts:book-1:1" }
        assertEquals("tts:book-1:1", player.currentMediaId)
        val starts = ours.map { it.partStartMs ?: 0L }
        assertEquals(parts.size, ours.size, "parts queued: $starts")
        assertEquals(0L, starts.first(), "the first item is not part 0: $starts")
        assertEquals(starts.sorted().distinct(), starts, "the parts are not in order, once each: $starts")
    }

    @Test
    fun `Next onto a sentence whose first part is made and later parts are not plays part 0 while the rest is made`() = runTest {
        audioSource.deferredTexts += parts.drop(1)
        val engine = start()
        advanceUntilIdle()
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()
        assertEquals("tts:book-1:1", player.currentMediaId)
        val ours = player.items.filter { it.mediaId == "tts:book-1:1" }
        assertEquals(1, ours.size, "only part 0 is queued while the rest is made: ${player.commands.takeLast(6)}")
        assertTrue((ours.single().partStartMs ?: 0L) == 0L, "the first item is not part 0: ${ours.single().partStartMs}")
        audioSource.deferredTexts.toList().forEach { audioSource.completeSynthesis(it) }
        advanceUntilIdle()
        assertEquals(parts.size, player.items.count { it.mediaId == "tts:book-1:1" }, "each part once")
    }

    @Test
    fun `the old sentence running out while the next one is held leaves its queue to the new sentence's parts only`() = runTest {
        audioSource.deferredTexts += parts.drop(1)
        val engine = start()
        advanceUntilIdle()
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()
        if (player.currentMediaId == "tts:book-1:0") player.finishCurrentItem() // the old sentence plays to its end, if it is still there
        advanceUntilIdle()
        audioSource.deferredTexts.toList().forEach { audioSource.completeSynthesis(it) }
        advanceUntilIdle()
        assertEquals("tts:book-1:1", player.items.firstOrNull()?.mediaId, "the queue starts with the old sentence: ${player.commands.takeLast(8)}")
        assertEquals(0L, player.items.first().partStartMs ?: 0L, "the queue does not start at part 0")
        assertEquals(parts.size, player.items.count { it.mediaId == "tts:book-1:1" }, "each part once: ${player.commands.takeLast(8)}")
    }

    private companion object {
        const val NEURAL = "kokoro:af_heart"
        const val LONG = "The old keeper walked slowly along the cliff, past the lamp and the rope, and down to the harbour where the boats lay, tied by the stern; he counted them twice, then once more, and still found one gone."
    }
}
