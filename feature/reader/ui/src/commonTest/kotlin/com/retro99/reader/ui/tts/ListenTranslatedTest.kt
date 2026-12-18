package com.retro99.reader.ui.tts

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Listen translated: read-aloud speaks only each sentence's translation; the highlight stays on the original. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenTranslatedTest {
    private val directory = createTestDirectory("tts-listen-translated")
    private val player = FakeTtsEnginePlayer().apply { reportsPlaybackItself = true }
    private val source = FakeSentenceAudioSource(directory)
    private val translation = FakeTranslationAudio(directory)
    private val sentences = (0..2).map { TtsSentence(it, "p$it", "Sentence $it.") }
    private lateinit var engine: TtsReadAloudEngine
    private val finished = mutableListOf<Int>()

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun tearDown() {
        if (::engine.isInitialized) engine.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    private val session = FakeReadAloudMediaSession()

    private suspend fun TestScope.start(from: Int = 0, notification: Boolean = false) {
        engine = TtsReadAloudEngine(FakeTtsSynthesizer(), source, session,
            FakeTtsEnginePlayerProvider(player), StandardTestDispatcher(testScheduler))
        engine.translationAudio = translation
        engine.translationOnly = true
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.finishedSentences.collect { finished += it.index } }
        engine.setSentences(sentences)
        // The first start waits for its clip, as it waits for synthesis: the caller is not blocked in the test.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.playFrom(from, "en-us", 1f, 1f, showPlaybackNotification = notification) }
        runCurrent()
    }

    private val TestScope.currentMedia get() = player.currentMediaId.orEmpty()

    @Test fun `only the translation clip plays and the original is never made`() = runTest {
        start()
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
        assertEquals(1, player.items.size, player.items.map { it.mediaId }.toString())
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"), currentMedia)
        assertTrue(source.requestedTexts.isEmpty(), "no original audio: ${source.requestedTexts}")
    }

    @Test fun `the highlight is on the original sentence while its translation plays`() = runTest {
        start()
        assertEquals(0, engine.currentSentence.value?.index)
        assertTrue(engine.isPlaying.value)
        player.finishCurrentItem(); runCurrent()
        assertEquals(1, engine.currentSentence.value?.index)
        assertEquals(1, engine.currentSentenceIndex)
    }

    @Test fun `a sentence is reported heard once when its translation ends`() = runTest {
        start()
        assertEquals(emptyList(), finished)
        player.finishCurrentItem(); runCurrent()
        assertEquals(listOf(0), finished)
        player.finishCurrentItem(); runCurrent()
        assertEquals(listOf(0, 1), finished)
    }

    @Test fun `while the translation is not ready nothing plays and the player shows it is busy`() = runTest {
        translation.gate = CompletableDeferred()
        start()
        assertTrue(engine.isLoading.value, "a plain waiting state, not a silent stall")
        assertTrue(engine.isSessionRunning.value, "the wait is part of the session")
        assertEquals(0, engine.currentSentence.value?.index, "the highlight is already on the sentence")
        assertTrue(player.items.isEmpty(), "no original audio meanwhile: ${player.items.map { it.mediaId }}")
        translation.gate!!.complete(Unit); runCurrent()
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
        assertFalse(engine.isLoading.value)
    }

    @Test fun `a sentence without a translation is read in its own language and reading goes on`() = runTest {
        translation.none += 0
        start()
        assertTrue(currentMedia.endsWith(":0"), "the original stands in: $currentMedia")
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"), "no translation is added after the original: $currentMedia")
    }

    @Test fun `next moves to the translation of the next sentence`() = runTest {
        start()
        engine.skipToNextSentence(); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"), currentMedia)
        assertEquals(1, engine.currentSentenceIndex)
    }

    @Test fun `previous goes to the translation of the sentence before`() = runTest {
        start()
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"))
        engine.skipToPreviousSentence(); runCurrent()
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
        assertEquals(0, engine.currentSentenceIndex)
    }

    @Test fun `pause and play keep the same translation clip`() = runTest {
        start()
        engine.pause(); runCurrent()
        assertFalse(engine.isSessionRunning.value)
        engine.resume(); runCurrent()
        assertTrue(engine.isPlaying.value)
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
    }

    @Test fun `paused while the translation is made it stays silent until play`() = runTest {
        translation.gate = CompletableDeferred()
        start()
        engine.pause(); runCurrent()
        translation.gate!!.complete(Unit); runCurrent()
        assertFalse(engine.isPlaying.value)
        engine.resume(); runCurrent()
        assertTrue(engine.isPlaying.value)
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
    }

    @Test fun `next while the translation is being made drops it`() = runTest {
        translation.gate = CompletableDeferred()
        start()
        engine.skipToNextSentence(); runCurrent()
        translation.gate!!.complete(Unit); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"), "the late clip of sentence 0 must not play: $currentMedia")
        assertEquals(1, engine.currentSentenceIndex)
    }

    @Test fun `the chapter ends after the last translation`() = runTest {
        start(from = 2)
        assertTrue(currentMedia.endsWith(":t2"), currentMedia)
        player.finishCurrentItem(); runCurrent()
        assertEquals(-1, engine.currentSentenceIndex)
        assertEquals(listOf(2), finished)
    }

    @Test fun `the coming translations are asked ahead`() = runTest {
        start()
        assertTrue(0 in translation.prefetched, translation.prefetched.toString())
        assertTrue(source.requestedTexts.isEmpty(), "the originals are not prefetched: ${source.requestedTexts}")
    }

    @Test fun `without the listen flag the original plays first as before`() = runTest {
        start()
        engine.translationOnly = false
        engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = false); runCurrent()
        assertTrue(currentMedia.endsWith(":0"), currentMedia)
    }

    // Round 2 (reviews): fallback prefetch, bounded wait, durations, late changes.

    @Test fun `a sentence whose translation failed has its original ready before it is due`() = runTest {
        translation.none += 1
        source.deferredTexts += "Sentence 1."
        start()
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
        assertTrue("Sentence 1." in source.requestedTexts, "the original is the fallback: ${source.requestedTexts}")
        assertEquals(1, player.items.size, "the original is not queued behind the clip: ${player.items.map { it.mediaId }}")
        source.completeSynthesis("Sentence 1."); runCurrent()
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), "no wait at the fallback sentence: $currentMedia")
        assertFalse(engine.isLoading.value)
    }

    @Test fun `a translator that hangs on a sentence does not stall it once its original is ready`() = runTest {
        translation.hang += 1
        start()
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
        advanceTimeBy(10_500); runCurrent()
        assertTrue(currentMedia.endsWith(":t0"), "the sentence being heard goes on: $currentMedia")
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), "the original at once, no second wait: $currentMedia")
        assertFalse(engine.isLoading.value)
    }

    @Test fun `a translator that never answers ends the wait and the original is read`() = runTest {
        translation.gate = CompletableDeferred() // never completed
        start()
        assertTrue(engine.isLoading.value)
        advanceTimeBy(5_000); runCurrent()
        assertTrue(player.items.isEmpty(), "still waiting at 5 s")
        advanceTimeBy(6_000); runCurrent()
        assertTrue(currentMedia.endsWith(":0"), "the original stands in after the bounded wait: $currentMedia")
        assertFalse(engine.isLoading.value, "no spinner left")
        translation.gate!!.complete(Unit); runCurrent()
        assertTrue(currentMedia.endsWith(":0"), "a late clip does not cut the original: $currentMedia")
    }

    @Test fun `the sentence length is the length of its translation clip`() = runTest {
        player.reportedDurationMs = 2_000L
        start()
        assertEquals(2_000L, engine.currentSentenceDurationMs.value)
    }

    @Test fun `the lock screen timeline takes the translation clip's length`() = runTest {
        player.reportedDurationMs = 2_000L
        start(notification = true)
        assertEquals(1_000L, session.lastTimeline!!.chapterPositionMs(0, 1_000L, 2_000L), "half of a 2 s sentence is 1 s")
    }

    @Test fun `the length of a read-as-it-is sentence is its own and not the last clip's`() = runTest {
        player.reportedDurationMs = 2_000L
        translation.none += 1
        source.durationMs = 3_000L
        start()
        assertEquals(2_000L, engine.currentSentenceDurationMs.value)
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), currentMedia)
        assertEquals(3_000L, engine.currentSentenceDurationMs.value)
    }

    @Test fun `seeking inside the sentence seeks in its translation clip`() = runTest {
        player.reportedDurationMs = 2_000L
        start()
        session.requestChapterPosition(1_000L); runCurrent()
        assertEquals(1_000L, player.seekedToMs)
    }

    @Test fun `seeking to another sentence starts its translation part way in`() = runTest {
        player.reportedDurationMs = 2_000L
        start(notification = true)
        val timeline = session.lastTimeline!!
        val halfwayInSentence1 = timeline.chapterPositionMs(1, 500L, 1_000L)
        assertEquals(1, timeline.locate(halfwayInSentence1).sentenceIndex)
        player.reportedDurationMs = 4_000L
        session.requestChapterPosition(halfwayInSentence1); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"), currentMedia)
        val progress = session.lastTimeline!!.locate(halfwayInSentence1).sentenceProgress
        assertEquals((4_000 * timeline.locate(halfwayInSentence1).sentenceProgress).toLong(), player.seekedToMs, "progress $progress")
    }

    @Test fun `the sleep timer's fade and pause reach the translation clip`() = runTest {
        start()
        engine.setVolume(0.3f)
        assertEquals(0.3f, player.volume)
        engine.pause(); runCurrent()
        assertFalse(engine.isPlaying.value)
        engine.resume(); runCurrent()
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
        player.finishCurrentItem(); runCurrent()
        assertEquals(0.3f, player.volume, "the next clip is as quiet")
    }

    @Test fun `the chapter's end is reported after the last translation for the sleep timer`() = runTest {
        val completed = mutableListOf<String?>()
        start(from = 2)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.chapterCompleted.collect { completed += it } }
        player.finishCurrentItem(); runCurrent()
        assertEquals(1, completed.size, completed.toString())
    }

    @Test fun `a translation that fails part way leaves the next translation to play`() = runTest {
        start()
        translation.none += 1
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), currentMedia)
        translation.none.clear()
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t2"), currentMedia)
    }

    @Test fun `the voice or model going away while a clip plays does not lose the sentence`() = runTest {
        start()
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"), currentMedia)
        engine.translationAudio = null
        engine.translationOnly = false
        player.finishCurrentItem(); runCurrent()
        assertEquals(listOf(0, 1), finished, "the sentence whose clip ended is heard")
        assertTrue(currentMedia.endsWith(":2"), "reading goes on with the original: $currentMedia")
    }
}
