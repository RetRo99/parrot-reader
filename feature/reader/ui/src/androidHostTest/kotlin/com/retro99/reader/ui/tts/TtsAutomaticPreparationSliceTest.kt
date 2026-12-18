package com.retro99.reader.ui.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TtsAutomaticPreparationSliceTest {
    @Test
    fun `slice ends at its deadline and resumes without redoing finished sentences`() = runTest {
        val chapters = PreparationTestChapters()
        val source = PreparationTestSource(chapters).apply {
            onPrepare = { text -> delay(if (text == "One.") 20L else 90L) }
        }
        val core = core(chapters, source) { testScheduler.currentTime }
        val texts = listOf("One.", "Two.", "Three.")

        assertEquals(TtsAutomaticSliceResult.OUT_OF_TIME, core.runAutomaticSlice(input(texts), deadlineMillis = 100L))
        assertEquals(listOf("One.", "Two."), source.prepared)
        assertFalse(chapters.completed.isNotEmpty())

        assertEquals(TtsAutomaticSliceResult.COMPLETE, core.runAutomaticSlice(input(texts), deadlineMillis = 400L))
        assertEquals(listOf("One.", "Two.", "Three."), source.attempted)
        assertEquals(1, chapters.completed.size)
    }

    @Test
    fun `the sentence in flight at the deadline is finished and kept, not made again`() = runTest {
        val chapters = PreparationTestChapters()
        val source = PreparationTestSource(chapters).apply { onPrepare = { delay(90L) } }
        val core = core(chapters, source) { testScheduler.currentTime }
        val texts = listOf("One.", "Two.")

        // "Two." starts at 90, before the deadline, and ends at 180, after it.
        assertEquals(TtsAutomaticSliceResult.COMPLETE, core.runAutomaticSlice(input(texts), deadlineMillis = 100L))
        assertEquals(listOf("One.", "Two."), source.attempted)
        assertEquals(listOf("One.", "Two."), source.prepared)
    }

    @Test
    fun `a voice that hangs past the deadline still ends the slice, after the grace`() = runTest {
        val chapters = PreparationTestChapters()
        val source = PreparationTestSource(chapters).apply {
            onPrepare = { text -> if (text == "Two.") CompletableDeferred<Unit>().await() else delay(20L) }
        }
        val core = core(chapters, source) { testScheduler.currentTime }

        assertEquals(
            TtsAutomaticSliceResult.OUT_OF_TIME,
            core.runAutomaticSlice(input(listOf("One.", "Two.")), deadlineMillis = 100L),
        )
        assertEquals(listOf("One."), source.prepared)
        assertTrue(testScheduler.currentTime >= 60_000L)
        assertEquals(TtsChapterPreparationState.Idle, core.state.value)
    }

    @Test
    fun `cancelling the worker-owned slice leaves no detached work behind`() = runTest {
        val chapters = PreparationTestChapters()
        val entered = CompletableDeferred<Unit>()
        val source = PreparationTestSource(chapters).apply {
            onPrepare = { entered.complete(Unit); CompletableDeferred<Unit>().await() }
        }
        val core = core(chapters, source) { testScheduler.currentTime }
        val worker = launch { core.runAutomaticSlice(input(listOf("One.", "Two.")), deadlineMillis = 100L) }
        runCurrent()
        entered.await()
        worker.cancelAndJoin()
        runCurrent()

        assertFalse(worker.isActive)
        assertTrue(chapters.completed.isEmpty())
        assertEquals(listOf("One."), source.attempted)
    }

    @Test
    fun `automatic slice passes its spine distance into automatic storage metadata`() = runTest {
        val fakes = PreparationTestChapters()
        var storedDistance = -1
        val chapters = object : TtsPreparationChapterStore {
            override fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) = Unit
            override fun beginAutomatic(
                id: PreparedChapterId,
                settings: PreparedVoiceSettings,
                keys: List<String>,
                distanceFromCheckpoint: Int,
            ) {
                storedDistance = distanceFromCheckpoint
            }
            override fun isPrepared(id: PreparedChapterId, key: String) = false
            override fun markComplete(id: PreparedChapterId) = Unit
            override fun enforceLimit(active: PreparedChapterId) = Unit
        }
        val source = PreparationTestSource(fakes)
        val core = TtsChapterPreparationCore(
            sentences = source,
            chapters = chapters,
            scope = CoroutineScope(Job()),
            analytics = TtsChapterPreparationAnalytics { },
            usableBytes = { Long.MAX_VALUE },
            now = { 0L },
        )

        core.runAutomaticSlice(input(listOf("One." )).copy(distanceFromCheckpoint = 7), deadlineMillis = 100L)

        assertEquals(7, storedDistance)
    }

    @Test
    fun `automatic budget refusal yields and leaves the job resumable`() = runTest {
        val chapters = PreparationTestChapters()
        val source = object : TtsPreparationSentenceSource {
            override fun key(text: String, settings: PreparedVoiceSettings) = "key-$text"
            override suspend fun prepare(
                id: PreparedChapterId,
                text: String,
                settings: PreparedVoiceSettings,
            ) = PreparedAudioEncoding.Failure
            override suspend fun prepareAutomaticMeasured(
                id: PreparedChapterId,
                text: String,
                settings: PreparedVoiceSettings,
                checkpointHref: String,
                systemVoiceIdentity: TtsSystemVoiceIdentity?,
            ): PreparedSentenceWork = throw TtsAutomaticStorageBudgetReached()
        }
        val core = TtsChapterPreparationCore(
            sentences = source,
            chapters = chapters,
            scope = CoroutineScope(Job()),
            analytics = TtsChapterPreparationAnalytics { },
            usableBytes = { Long.MAX_VALUE },
            now = { 0L },
        )

        assertEquals(
            TtsAutomaticSliceResult.YIELDED,
            core.runAutomaticSlice(input(listOf("One.")), deadlineMillis = 100L),
        )
        assertTrue(chapters.completed.isEmpty())
    }

    @Test
    fun `the next slice of a chapter shows the count the last one reached, never 0 again`() = runTest {
        val chapters = PreparationTestChapters()
        val source = PreparationTestSource(chapters).apply {
            onPrepare = { text -> delay(if (text == "Three.") 90L else 20L) }
        }
        val core = core(chapters, source) { testScheduler.currentTime }
        val texts = listOf("One.", "Two.", "Three.")
        // "Two." ends at 40, past the deadline at 30; "Three." is not started.
        assertEquals(TtsAutomaticSliceResult.OUT_OF_TIME, core.runAutomaticSlice(input(texts), deadlineMillis = 30L))
        val shown = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            core.state.collect { state -> (state as? TtsChapterPreparationState.Running)?.let { shown += it.done } }
        }

        assertEquals(TtsAutomaticSliceResult.COMPLETE, core.runAutomaticSlice(input(texts), deadlineMillis = 300L))

        assertEquals(listOf(2, 3), shown.distinct())
    }

    @Test
    fun `a slice reads what is already prepared once, and its walk stops when the Worker is cancelled`() = runTest {
        val fakes = PreparationTestChapters()
        var lookups = 0
        var worker: Job? = null
        val chapters = object : TtsPreparationChapterStore by fakes {
            override fun isPrepared(id: PreparedChapterId, key: String): Boolean {
                lookups++
                return fakes.isPrepared(id, key)
            }
            override fun preparedKeys(id: PreparedChapterId, keys: List<String>): Set<String> {
                worker?.cancel() // unplugged while the slice is still getting ready
                return fakes.prepared
            }
        }
        val source = PreparationTestSource(fakes)
        val core = TtsChapterPreparationCore(
            sentences = source,
            chapters = chapters,
            scope = CoroutineScope(Job()),
            analytics = TtsChapterPreparationAnalytics { },
            usableBytes = { Long.MAX_VALUE },
            now = { 0L },
        )
        val texts = listOf("One.", "Two.", "Three.")

        assertEquals(TtsAutomaticSliceResult.COMPLETE, core.runAutomaticSlice(input(texts), deadlineMillis = 100L))
        assertEquals(0, lookups)

        fakes.prepared.remove(source.key("Three.", input(texts).settings))
        source.attempted.clear()
        worker = launch { core.runAutomaticSlice(input(texts), deadlineMillis = 100L) }
        runCurrent()

        assertTrue(checkNotNull(worker).isCancelled)
        assertEquals(emptyList(), source.attempted)
    }

    @Test
    fun `a cache directory that vanished under an automatic slice is a quiet yield, never a failed chapter`() = runTest {
        val chapters = PreparationTestChapters()
        val source = PreparationTestSource(chapters).apply {
            onPrepare = { throw java.io.IOException("No such file or directory") }
        }
        val core = core(chapters, source) { 0L }

        assertEquals(
            TtsAutomaticSliceResult.YIELDED,
            core.runAutomaticSlice(input(listOf("One.")), deadlineMillis = 100L),
        )
        assertEquals(TtsChapterPreparationState.Idle, core.state.value)
        assertTrue(chapters.completed.isEmpty())
    }

    private fun core(
        chapters: PreparationTestChapters,
        source: PreparationTestSource,
        now: () -> Long,
    ) = TtsChapterPreparationCore(
        sentences = source,
        chapters = chapters,
        scope = CoroutineScope(Job()),
        analytics = TtsChapterPreparationAnalytics { },
        usableBytes = { Long.MAX_VALUE },
        now = now,
    )

    private fun input(texts: List<String>) = TtsChapterPreparationInput(
        id = PreparedChapterId("book", null, "chapter.xhtml"),
        settings = PreparedVoiceSettings("system:default", null, 1f, 1f),
        voiceKind = TtsPreparationVoiceKind.SYSTEM,
        texts = texts,
    )
}
