package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import okio.Path.Companion.toPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TtsChapterPreparationTest {
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val other = id.copy(chapterHref = "other.xhtml")
    private val settings = PreparedVoiceSettings("system", "v1", 1f, 1f)
    private val texts = listOf("One.", "Two.", "Three.")
    private val store = FakeStore()
    private val source = FakeSource(store)
    private val events = mutableListOf<TtsChapterPreparationAnalyticsEvent>()
    private var clock = 10_000L
    private var usable = 1_000L * 1_024 * 1_024

    private fun input(chapter: PreparedChapterId = id, texts: List<String> = this.texts) =
        TtsChapterPreparationInput(chapter, settings, TtsPreparationVoiceKind.SYSTEM, texts)

    @Test fun `every sentence is prepared once and completion marks the manifest and enforces the limit`() = runTest {
        val core = core(this)
        assertEquals(TtsChapterPreparationRequest.STARTED, core.start(input()))
        advanceUntilIdle()
        assertEquals(TtsChapterPreparationState.Completed(id.chapterHref), core.state.value)
        assertEquals(texts, source.prepared)
        assertEquals(listOf(id), store.completed)
        assertEquals(listOf(id), store.enforced)
        assertEquals(texts.map { source.key(it, settings) }, store.begun[id])
    }

    @Test fun `RA-62 the chapter's keys and sentences are made in the book's language`() = runTest {
        val core = core(this)
        assertEquals(TtsChapterPreparationRequest.STARTED, core.start(input().copy(language = "fr-FR")))
        advanceUntilIdle()
        assertEquals(texts, source.prepared)
        assertEquals(listOf<String?>("fr-FR"), source.bookLanguages.distinct())
        assertEquals("fr-FR", source.keyLanguage)
    }

    @Test fun `already prepared sentences are skipped so a second press resumes the chapter`() = runTest {
        store.prepared += source.key("One.", settings)
        store.prepared += source.key("Two.", settings)
        val core = core(this)
        core.start(input())
        advanceUntilIdle()
        assertEquals(listOf("Three."), source.prepared)
        assertEquals(TtsChapterPreparationState.Completed(id.chapterHref), core.state.value)
        assertEquals(listOf(id), store.completed)
    }

    @Test fun `a second request while one runs is refused and never queued`() = runTest {
        source.block = CompletableDeferred()
        val core = core(this)
        core.start(input())
        runCurrent()
        assertEquals(TtsChapterPreparationRequest.ALREADY_PREPARING, core.start(input(other, listOf("Elsewhere."))))
        assertEquals(TtsChapterPreparationState.Running(id.chapterHref, 0, 3, voiceId = settings.voiceId, bookId = id.bookId), core.state.value)
        source.block?.complete(Unit)
        advanceUntilIdle()
        assertEquals(texts, source.prepared)
        assertFalse(store.begun.containsKey(other))
        assertEquals(1, events.count { it is TtsChapterPreparationAnalyticsEvent.Started })
    }

    @Test fun `progress counts each prepared sentence for the chapter on screen`() = runTest {
        val core = core(this)
        val seen = mutableListOf<TtsChapterPreparationState>()
        source.onPrepare = { seen += core.state.value }
        core.start(input())
        advanceUntilIdle()
        assertEquals(
            listOf<TtsChapterPreparationState>(
                TtsChapterPreparationState.Running(id.chapterHref, 0, 3, voiceId = settings.voiceId, bookId = id.bookId),
                TtsChapterPreparationState.Running(id.chapterHref, 1, 3, voiceId = settings.voiceId, bookId = id.bookId),
                TtsChapterPreparationState.Running(id.chapterHref, 2, 3, voiceId = settings.voiceId, bookId = id.bookId),
            ),
            seen,
        )
    }

    @Test fun `a failing sentence is retried once and then the job fails and keeps what it has`() = runTest {
        source.failing += "Two."
        val core = core(this)
        core.start(input())
        advanceUntilIdle()
        assertEquals(
            // done is 1: "One." was stored before "Two." failed twice, and the design's
            // copy promises that sentence is kept.
            TtsChapterPreparationState.Failed(
                chapterHref = id.chapterHref,
                bookId = id.bookId,
                reason = TtsChapterPreparationFailure.SENTENCE_FAILED,
                done = 1,
            ),
            core.state.value,
        )
        assertEquals(listOf("One.", "Two.", "Two."), source.attempted)
        assertEquals(emptyList(), store.completed)
        assertTrue(source.key("One.", settings) in store.prepared)
    }

    @Test fun `a failed preparation reports the speech server reason from its last attempt`() = runTest {
        source.failing += "Two."
        source.speechFailures.addAll(listOf(SpeechFailure.NETWORK, SpeechFailure.TIMEOUT))
        val job = core(this)

        job.start(input())
        advanceUntilIdle()

        val failure = assertIs<TtsChapterPreparationState.Failed>(job.state.value)
        assertEquals(SpeechFailure.TIMEOUT, failure.speechFailure)
        assertEquals(1, failure.done)
        assertTrue(source.key("One.", settings) in store.prepared)
    }

    @Test fun `a sentence that succeeds on its retry does not stop the chapter`() = runTest {
        source.failOnce += "Two."
        val core = core(this)
        core.start(input())
        advanceUntilIdle()
        assertEquals(TtsChapterPreparationState.Completed(id.chapterHref), core.state.value)
        assertEquals(listOf("One.", "Two.", "Two.", "Three."), source.attempted)
    }

    // Changed in the prepare-time run: this was "cancel stops after the sentence in flight"
    // and expected "One." to be finished and stored. The owner decided that cancel abandons
    // the sentence in flight instead, so that sentence is now expected to leave nothing.
    @Test fun `cancel abandons the sentence in flight and leaves a valid partial chapter`() = runTest {
        source.block = CompletableDeferred()
        val core = core(this)
        core.start(input())
        runCurrent()
        core.cancel()
        source.block?.complete(Unit)
        advanceUntilIdle()
        assertEquals(TtsChapterPreparationState.Cancelled(id.chapterHref), core.state.value)
        assertEquals(listOf("One."), source.attempted)
        assertEquals(emptyList(), source.prepared)
        assertEquals(emptyList(), store.completed)
        assertFalse(source.key("One.", settings) in store.prepared)
    }

    @Test fun `not enough free disk space fails before anything is written`() = runTest {
        usable = 1_024L
        val core = core(this)
        assertEquals(TtsChapterPreparationRequest.NOT_ENOUGH_SPACE, core.start(input()))
        advanceUntilIdle()
        assertEquals(
            // The shortfall the preflight worked out, which "Free up about <size>" says:
            // 32 MiB of headroom plus 64 kB for each of the three sentences, less the
            // 1 024 bytes this device has.
            TtsChapterPreparationState.Failed(
                chapterHref = id.chapterHref,
                bookId = id.bookId,
                reason = TtsChapterPreparationFailure.NOT_ENOUGH_SPACE,
                done = 0,
                shortfallBytes = 32L * 1_024 * 1_024 + 3 * 64L * 1_024 - 1_024L,
            ),
            core.state.value,
        )
        assertTrue(store.begun.isEmpty())
        assertEquals(emptyList(), source.attempted)
        assertEquals(emptyList(), events)
    }

    @Test fun `a chapter with no sentences is not started`() = runTest {
        val core = core(this)
        assertEquals(TtsChapterPreparationRequest.UNAVAILABLE, core.start(input(texts = emptyList())))
        advanceUntilIdle()
        assertEquals(TtsChapterPreparationState.Idle, core.state.value)
        assertTrue(store.begun.isEmpty())
    }

    @Test fun `one start and one end event carry outcome sentence count duration and voice kind`() = runTest {
        val core = core(this)
        source.onPrepare = { clock += 1_000 }
        core.start(input())
        advanceUntilIdle()
        assertEquals(
            listOf(
                TtsChapterPreparationAnalyticsEvent.Started(TtsPreparationVoiceKind.SYSTEM, 3),
                TtsChapterPreparationAnalyticsEvent.Ended(TtsPreparationVoiceKind.SYSTEM, 3, "completed", 3_000),
            ),
            events,
        )
    }

    @Test fun `a cancelled and a failed run each end with their own outcome`() = runTest {
        val cancelled = core(this)
        source.block = CompletableDeferred()
        cancelled.start(input())
        runCurrent(); cancelled.cancel(); source.block?.complete(Unit); advanceUntilIdle()
        assertEquals("cancelled", assertIs<TtsChapterPreparationAnalyticsEvent.Ended>(events.last()).outcome)
        events.clear(); source.reset(); store.reset()
        source.failing += "One."
        val failed = core(this)
        failed.start(input())
        advanceUntilIdle()
        assertEquals("failed", assertIs<TtsChapterPreparationAnalyticsEvent.Ended>(events.last()).outcome)
    }

    @Test fun `every start is followed by exactly one end whatever stops the run`() = runTest {
        // PostHog showed 96 starts and 64 ends (2026-11-15); the code leaves none unended, so the gap is a closed app.
        val stops = listOf(
            IllegalStateException("store broke") to "failed",
            okio.IOException("disk full") to "failed",
            TtsPreparedBookDeleted() to "cancelled",
        )
        stops.forEach { (error, outcome) ->
            events.clear(); source.reset(); store.reset()
            store.beginFails = error
            val core = core(this)
            core.start(input())
            advanceUntilIdle()
            assertEquals(1, events.count { it is TtsChapterPreparationAnalyticsEvent.Started }, "$error started")
            assertEquals(listOf(outcome), events.filterIsInstance<TtsChapterPreparationAnalyticsEvent.Ended>().map { it.outcome }, "$error ended")
        }
    }

    @Test fun `a finished run releases the job for the next chapter`() = runTest {
        val core = core(this)
        core.start(input())
        advanceUntilIdle()
        assertEquals(TtsChapterPreparationRequest.STARTED, core.start(input(other, listOf("Elsewhere."))))
        advanceUntilIdle()
        assertEquals(TtsChapterPreparationState.Completed(other.chapterHref), core.state.value)
    }

    private fun core(scope: kotlinx.coroutines.CoroutineScope) = TtsChapterPreparationCore(
        sentences = source,
        chapters = store,
        scope = scope,
        analytics = { event -> events += event },
        usableBytes = { usable },
        now = { clock },
    )

    private class FakeStore : TtsPreparationChapterStore {
        val begun = mutableMapOf<PreparedChapterId, List<String>>()
        val prepared = mutableSetOf<String>()
        val completed = mutableListOf<PreparedChapterId>()
        val enforced = mutableListOf<PreparedChapterId>()

        var beginFails: Throwable? = null

        override fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) {
            beginFails?.let { throw it }
            begun[id] = keys
        }

        override fun isPrepared(id: PreparedChapterId, key: String) = key in prepared
        override fun markComplete(id: PreparedChapterId) { completed += id }
        override fun enforceLimit(active: PreparedChapterId) { enforced += active }
        fun reset() { begun.clear(); prepared.clear(); completed.clear(); enforced.clear(); beginFails = null }
    }

    private class FakeSource(private val store: FakeStore) : TtsPreparationSentenceSource {
        val attempted = mutableListOf<String>()
        val prepared = mutableListOf<String>()
        val failing = mutableSetOf<String>()
        val failOnce = mutableSetOf<String>()
        val speechFailures = ArrayDeque<SpeechFailure>()
        var block: CompletableDeferred<Unit>? = null
        var onPrepare: () -> Unit = {}
        val bookLanguages = mutableListOf<String?>()
        private var language: String? = null
        val keyLanguage: String? get() = language

        override fun forBookLanguage(language: String?): TtsPreparationSentenceSource =
            also { bookLanguages += language; this.language = language }

        override fun key(text: String, settings: PreparedVoiceSettings) = "key-$text-${settings.voiceId}"

        override suspend fun prepare(
            id: PreparedChapterId,
            text: String,
            settings: PreparedVoiceSettings,
        ): PreparedAudioEncoding {
            onPrepare()
            attempted += text
            block?.await()
            if (text in failing) return PreparedAudioEncoding.Failure
            if (failOnce.remove(text)) return PreparedAudioEncoding.Failure
            prepared += text
            store.prepared += key(text, settings)
            return PreparedAudioEncoding.Success("$text.m4a".toPath(), 1_000)
        }

        override suspend fun prepareMeasured(
            id: PreparedChapterId,
            text: String,
            settings: PreparedVoiceSettings,
        ): PreparedSentenceWork {
            val encoding = prepare(id, text, settings)
            return PreparedSentenceWork(
                encoding,
                speechFailure = if (encoding is PreparedAudioEncoding.Failure) speechFailures.removeFirstOrNull() else null,
            )
        }

        fun reset() {
            attempted.clear(); prepared.clear(); failing.clear(); failOnce.clear()
            speechFailures.clear()
            block = null; onPrepare = {}
        }
    }
}
