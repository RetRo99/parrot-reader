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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

internal class FakeTranslationAudio(private val directory: okio.Path) : TranslationAudio {
    val prefetched = mutableListOf<Int>()
    val none = mutableSetOf<Int>()
    val asked = mutableListOf<Int>()
    var gate: CompletableDeferred<Unit>? = null
    /** Sentences whose translation never answers (a hanging translator or voice). */
    val hang = mutableSetOf<Int>()
    var cleared = 0
    override fun prefetch(sentences: List<TtsSentence>, from: Int, rate: Float, pitch: Float) { prefetched += from }
    override suspend fun clipFor(sentence: TtsSentence, rate: Float, pitch: Float): TranslationClip? {
        asked += sentence.index
        if (sentence.index in hang) kotlinx.coroutines.awaitCancellation()
        gate?.await()
        if (sentence.index in none) return null
        val file = directory / "tr-${sentence.index}.wav"
        file.writeBytes(ByteArray(64))
        return TranslationClip(file, "de-a")
    }
    override fun clear() { cleared++ }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BilingualReadAloudTest {
    private val directory = createTestDirectory("tts-bilingual")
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

    private suspend fun TestScope.start(bilingual: Boolean = true) {
        engine = TtsReadAloudEngine(FakeTtsSynthesizer(), source, FakeReadAloudMediaSession(),
            FakeTtsEnginePlayerProvider(player), StandardTestDispatcher(testScheduler))
        if (bilingual) engine.translationAudio = translation
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.finishedSentences.collect { finished += it.index } }
        engine.setSentences(sentences)
        engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = false)
        runCurrent()
    }

    private val TestScope.currentMedia get() = player.currentMediaId.orEmpty()

    @Test fun `each sentence is followed by its translation`() = runTest {
        start()
        assertTrue(currentMedia.endsWith(":0"), currentMedia)
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t0"), "the translation of sentence 0 plays next: $currentMedia")
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), "then sentence 1: $currentMedia")
        assertEquals(1, engine.currentSentenceIndex)
    }

    @Test fun `the highlight stays on the original while its translation plays`() = runTest {
        start()
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t0"))
        assertEquals(0, engine.currentSentenceIndex)
        assertEquals(0, engine.currentSentence.value?.index)
        assertTrue(engine.isPlaying.value)
        assertTrue(engine.isSessionRunning.value)
    }

    @Test fun `a sentence without a translation clip goes straight on`() = runTest {
        translation.none += 0
        start()
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), currentMedia)
        assertEquals(1, engine.currentSentenceIndex)
    }

    @Test fun `next during the translation moves to the next original sentence`() = runTest {
        start()
        player.finishCurrentItem(); runCurrent()
        engine.skipToNextSentence(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), currentMedia)
        assertEquals(1, engine.currentSentenceIndex)
    }

    @Test fun `previous during the translation plays that sentence again`() = runTest {
        start()
        player.finishCurrentItem(); runCurrent()
        player.finishCurrentItem(); runCurrent()
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"), currentMedia)
        engine.skipToPreviousSentence(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), "restarts sentence 1: $currentMedia")
        assertEquals(1, engine.currentSentenceIndex)
    }

    @Test fun `pause and play work on the translation`() = runTest {
        start()
        player.finishCurrentItem(); runCurrent()
        engine.pause(); runCurrent()
        assertFalse(engine.isSessionRunning.value)
        assertFalse(engine.isPlaying.value)
        engine.resume(); runCurrent()
        assertTrue(engine.isPlaying.value)
        assertTrue(currentMedia.endsWith(":t0"), "still the same clip: $currentMedia")
    }

    @Test fun `paused while the translation is made it stays silent until play`() = runTest {
        translation.gate = CompletableDeferred()
        start()
        player.finishCurrentItem(); runCurrent()
        assertTrue(engine.isSessionRunning.value, "the wait for the clip is part of the session")
        engine.pause(); runCurrent()
        translation.gate!!.complete(Unit); runCurrent()
        assertFalse(engine.isPlaying.value, "paused: nothing audible")
        engine.resume(); runCurrent()
        assertTrue(engine.isPlaying.value)
        assertTrue(currentMedia.endsWith(":t0"), currentMedia)
    }

    @Test fun `next while the translation is being made drops it`() = runTest {
        translation.gate = CompletableDeferred()
        start()
        player.finishCurrentItem(); runCurrent()
        engine.skipToNextSentence(); runCurrent()
        translation.gate!!.complete(Unit); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), "the late clip of sentence 0 must not play: $currentMedia")
        assertEquals(1, engine.currentSentenceIndex)
    }

    @Test fun `the last translation plays before the chapter ends`() = runTest {
        start()
        repeat(2) { player.finishCurrentItem(); runCurrent(); player.finishCurrentItem(); runCurrent() }
        assertTrue(currentMedia.endsWith(":2"), currentMedia)
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t2"), currentMedia)
        assertEquals(2, engine.currentSentenceIndex)
        player.finishCurrentItem(); runCurrent()
        assertEquals(-1, engine.currentSentenceIndex, "after the translation the chapter is done")
    }

    @Test fun `a sentence is reported heard once not again when its translation ends`() = runTest {
        start()
        player.finishCurrentItem(); runCurrent()
        player.finishCurrentItem(); runCurrent()
        assertEquals(listOf(0), finished)
    }

    @Test fun `the translations of the coming sentences are asked ahead`() = runTest {
        start()
        assertTrue(0 in translation.prefetched, "from the sentence being read: ${translation.prefetched}")
    }

    @Test fun `without translation audio the playlist is the usual gapless one`() = runTest {
        start(bilingual = false)
        assertEquals(3, player.items.size)
        assertTrue(player.items.none { it.mediaId.contains(":t") })
    }

    @Test fun `a rate change forgets the translation clips made at the old rate`() = runTest {
        start()
        val before = translation.cleared
        engine.playFrom(0, "en-us", 1.5f, 1f, showPlaybackNotification = false); runCurrent()
        assertTrue(translation.cleared > before, "clips made at 1x must not be played at 1.5x")
    }

    @Test fun `play while the translation is still being made continues with the translation`() = runTest {
        translation.gate = CompletableDeferred()
        start()
        player.finishCurrentItem(); runCurrent()
        engine.pause(); runCurrent()
        player.reportPlaying(true) // a callback posted before the pause arrives late
        engine.resume(); runCurrent()
        translation.gate!!.complete(Unit); runCurrent()
        assertTrue(currentMedia.endsWith(":t0"), "the original must not be read again: $currentMedia")
        assertEquals(0, engine.currentSentenceIndex)
        assertTrue(engine.isPlaying.value)
    }

    @Test fun `the length of the translation clip does not replace the sentence length`() = runTest {
        source.durationMs = null
        start()
        player.reportReady(); runCurrent()
        val original = engine.currentSentenceDurationMs.value
        assertTrue(original > 0L)
        player.finishCurrentItem(); runCurrent()
        player.reportedDurationMs = 7_777L
        player.reportReady(); runCurrent()
        assertEquals(original, engine.currentSentenceDurationMs.value)
    }

    @Test fun `turning the mode on mid-playlist takes effect at the next sentence boundary`() = runTest {
        start(bilingual = false)
        engine.translationAudio = translation
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":1"), currentMedia)
        assertEquals(1, player.items.size, "the queued gapless sentences are replaced: ${player.items.map { it.mediaId }}")
        player.finishCurrentItem(); runCurrent()
        assertTrue(currentMedia.endsWith(":t1"), "sentence 1 is followed by its translation: $currentMedia")
    }
}
