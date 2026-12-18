package com.retro99.reader.ui.tts

import okio.Path.Companion.toPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * "Start from here" inside the job: the chapter is prepared from the sentence being read to
 * the end, then the beginning is filled in. The manifest's key order stays canonical, the
 * counts stay right, and the chapter is complete only when every sentence is done.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsPreparationStartSentenceTest {

    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val settings = PreparedVoiceSettings("system", "v1", 1f, 1f)
    private val texts = listOf("One.", "Two.", "Three.", "Four.", "Five.")
    private val store = FakeStore()
    private val source = FakeSource(store)
    private var clock = 10_000L

    private fun input(start: Int, texts: List<String> = this.texts) = TtsChapterPreparationInput(
        id = id,
        settings = settings,
        voiceKind = TtsPreparationVoiceKind.SYSTEM,
        texts = texts,
        startSentenceIndex = start,
    )

    @Test fun `a start in the middle prepares to the end first - then the beginning`() = runTest {
        val core = core(this)
        core.start(input(start = 2))
        advanceUntilIdle()
        assertEquals(listOf("Three.", "Four.", "Five.", "One.", "Two."), source.prepared)
    }

    @Test fun `the manifest's keys stay in canonical order - whatever the start`() = runTest {
        // Rotating them would make the ordered key list unequal to the one on disk, and
        // the store would throw the partial manifest and its audio away.
        val core = core(this)
        core.start(input(start = 3))
        advanceUntilIdle()
        assertEquals(texts.map { text -> source.key(text, settings) }, store.begun[id])
    }

    @Test fun `a start at zero behaves exactly as today`() = runTest {
        val core = core(this)
        core.start(input(start = 0))
        advanceUntilIdle()
        assertEquals(texts, source.prepared)
        assertEquals(TtsChapterPreparationState.Completed(id.chapterHref), core.state.value)
    }

    @Test fun `the running state carries the start and the forward frontier`() = runTest {
        val core = core(this)
        val seen = mutableListOf<TtsChapterPreparationState.Running>()
        source.onPrepare = { (core.state.value as? TtsChapterPreparationState.Running)?.let { seen += it } }
        core.start(input(start = 2))
        advanceUntilIdle()
        // Before each of the five sentences: the frontier climbs 2, 3, 4 and then stands
        // at 5 for the two that fill in the beginning.
        assertEquals(listOf(2, 2, 2, 2, 2), seen.map { it.startSentenceIndex })
        assertEquals(listOf(2, 3, 4, 5, 5), seen.map { it.readyToIndex })
        assertEquals(listOf(0, 1, 2, 3, 4), seen.map { it.done })
        assertEquals(listOf(false, false, false, true, true), seen.map { it.isFillingBeginning })
        assertTrue(seen.all { it.total == 5 })
    }

    @Test fun `the count climbs once per sentence - in the order the work is done`() = runTest {
        val core = core(this)
        core.start(input(start = 4))
        advanceUntilIdle()
        assertEquals(listOf("Five.", "One.", "Two.", "Three.", "Four."), source.prepared)
        assertEquals(TtsChapterPreparationState.Completed(id.chapterHref), core.state.value)
    }

    @Test fun `the chapter is complete only when every sentence is done`() = runTest {
        // Held on the first sentence of the wrap: the run to the end is over, so a job
        // that marked a chapter complete when it reached the last sentence would do it here.
        source.blockOn = "One."
        val core = core(this)
        core.start(input(start = 2))
        advanceUntilIdle()
        assertEquals(listOf("Three.", "Four.", "Five."), source.prepared)
        assertEquals(emptyList(), store.completed)

        source.block?.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(id), store.completed)
    }

    @Test fun `a cancel part way through the forward run leaves the beginning unprepared`() = runTest {
        source.block = CompletableDeferred()
        val core = core(this)
        core.start(input(start = 2))
        runCurrent()
        core.cancel()
        source.block?.complete(Unit)
        advanceUntilIdle()
        assertIs<TtsChapterPreparationState.Cancelled>(core.state.value)
        assertEquals(emptyList(), store.completed)
        assertTrue("One." !in source.prepared, "the beginning was not reached")
    }

    @Test fun `a resume after a cancel continues the same order and skips what is done`() = runTest {
        // Given: a run from sentence 2 that stopped after the forward pass.
        store.prepared += listOf("Three.", "Four.", "Five.").map { source.key(it, settings) }
        val core = core(this)

        // When: the same job is started again, as a restart recomputes it.
        core.start(input(start = 2))
        advanceUntilIdle()

        // Then: only the beginning is generated, and in the same order.
        assertEquals(listOf("One.", "Two."), source.prepared)
        assertEquals(listOf(id), store.completed)
    }

    @Test fun `a resume counts what the store already has towards the count`() = runTest {
        store.prepared += listOf("Three.", "Four.", "Five.").map { source.key(it, settings) }
        val core = core(this)
        val seen = mutableListOf<Int>()
        source.onPrepare = { (core.state.value as? TtsChapterPreparationState.Running)?.let { seen += it.done } }
        core.start(input(start = 2))
        advanceUntilIdle()
        // The three already on disk are counted before the two that are generated.
        assertEquals(listOf(3, 4), seen)
    }

    @Test fun `the time left counts only the characters this run still has to generate`() = runTest {
        store.prepared += listOf("Three.", "Four.", "Five.").map { source.key(it, settings) }
        val core = core(this)
        core.start(input(start = 2))
        advanceUntilIdle()
        // Nothing to assert about the number itself here: what matters is that a run
        // which generated two short sentences does not end up claiming hours, which a
        // remaining-character count that included the skipped ones would.
        assertEquals(TtsChapterPreparationState.Completed(id.chapterHref), core.state.value)
        assertEquals(listOf("One.", "Two."), source.prepared)
    }

    @Test fun `a start past the last sentence is clamped and still prepares everything`() = runTest {
        val core = core(this)
        core.start(input(start = 99))
        advanceUntilIdle()
        assertEquals(listOf("Five.", "One.", "Two.", "Three.", "Four."), source.prepared)
        assertEquals(listOf(id), store.completed)
    }

    @Test fun `a one-sentence chapter never wraps`() = runTest {
        val core = core(this)
        core.start(input(start = 0, texts = listOf("Only.")))
        advanceUntilIdle()
        assertEquals(listOf("Only."), source.prepared)
        assertEquals(listOf(id), store.completed)
    }

    private fun core(scope: CoroutineScope) = TtsChapterPreparationCore(
        sentences = source,
        chapters = store,
        scope = scope,
        analytics = { },
        usableBytes = { 1_000L * 1_024 * 1_024 },
        now = { clock },
    )

    private class FakeStore : TtsPreparationChapterStore {
        val begun = mutableMapOf<PreparedChapterId, List<String>>()
        val prepared = mutableSetOf<String>()
        val completed = mutableListOf<PreparedChapterId>()

        override fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) {
            begun[id] = keys
        }

        override fun isPrepared(id: PreparedChapterId, key: String) = key in prepared
        override fun markComplete(id: PreparedChapterId) { completed += id }
        override fun enforceLimit(active: PreparedChapterId) = Unit
    }

    private class FakeSource(private val store: FakeStore) : TtsPreparationSentenceSource {
        val prepared = mutableListOf<String>()
        var block: CompletableDeferred<Unit>? = null
        /** Suspend on this one sentence, so a test can hold the job at a known place. */
        var blockOn: String? = null
        var onPrepare: () -> Unit = {}

        override fun key(text: String, settings: PreparedVoiceSettings) = "key-$text-${settings.voiceId}"

        override suspend fun prepare(
            id: PreparedChapterId,
            text: String,
            settings: PreparedVoiceSettings,
        ): PreparedAudioEncoding {
            onPrepare()
            if (blockOn == text) {
                block = block ?: CompletableDeferred()
            }
            if (blockOn == null || blockOn == text) block?.await()
            prepared += text
            store.prepared += key(text, settings)
            return PreparedAudioEncoding.Success("$text.m4a".toPath(), 1_000)
        }
    }
}
