package com.retro99.reader.ui.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The shared queue's keep-alive: started for work asked for by hand, told progress, stopped when nothing is left. */
@OptIn(ExperimentalCoroutinesApi::class)
class PreparationKeepAliveTest {
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val settings = PreparedVoiceSettings("system", "v1", 1f, 1f)
    private val chapters = PreparationTestChapters()
    private val source = PreparationTestSource(chapters)
    private val hasQueuedWork = MutableStateFlow(true)
    private val keepAlive = RecordingKeepAlive()

    private fun TestScope.core() = TtsChapterPreparationCore(
        sentences = source,
        chapters = chapters,
        scope = this,
        analytics = {},
        usableBytes = { Long.MAX_VALUE },
        now = { 0L },
    )

    private fun TestScope.watch(core: TtsChapterPreparationCore) = PreparationKeepAliveWatch(
        keepAlive,
        core.state,
        hasQueuedWork,
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
    )

    private fun input() = TtsChapterPreparationInput(
        id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("One.", "Two.", "Three."),
    )

    @Test
    fun `a queue left by hand starts the keep-alive at app start`() = runTest {
        val core = core()
        watch(core).startIfQueued()
        runCurrent()
        assertEquals("start", keepAlive.events.first())

        hasQueuedWork.value = false
        runCurrent()
        assertTrue(keepAlive.events.last().startsWith("stop"))
    }

    @Test
    fun `an empty or automatic-only queue leaves the keep-alive alone at app start`() = runTest {
        hasQueuedWork.value = false
        watch(core()).startIfQueued()
        runCurrent()
        assertTrue(keepAlive.events.isEmpty())
    }

    @Test
    fun `the keep-alive sees start then progress then stop in that order`() = runTest {
        val core = core()
        watch(core).start()
        core.start(input())
        advanceUntilIdle()
        hasQueuedWork.value = false
        runCurrent()

        assertEquals("start", keepAlive.events.first())
        val progress = keepAlive.events.filter { it.startsWith("update Running") }
        assertEquals((0..3).map { done -> "update Running $done/3" }, progress.distinct())
        val stopAt = keepAlive.events.indexOf("stop Completed")
        assertEquals(keepAlive.events.lastIndex, stopAt, "stop is the last thing the keep-alive hears")
        assertTrue(keepAlive.events.indexOf("update Running 3/3") < stopAt)
    }

    @Test
    fun `a cancelled chapter stops the keep-alive once the queue is empty`() = runTest {
        val gate = CompletableDeferred<Unit>()
        source.onPrepare = { gate.await() }
        val core = core()
        watch(core).start()
        core.start(input())
        runCurrent()
        assertEquals("update Running 0/3", keepAlive.events.last())

        core.cancel()
        advanceUntilIdle()
        // The runner takes a cancelled job off the queue.
        hasQueuedWork.value = false
        runCurrent()

        assertIs<TtsChapterPreparationState.Cancelled>(keepAlive.lastState)
        assertTrue(keepAlive.events.last().startsWith("stop Cancelled"), keepAlive.events.toString())
        assertEquals(1, keepAlive.events.count { it.startsWith("stop") })
    }

    @Test
    fun `a second start while watching starts the platform again but follows once`() = runTest {
        val core = core()
        val watch = watch(core)
        watch.start()
        watch.start()
        hasQueuedWork.value = false
        runCurrent()

        assertEquals(2, keepAlive.events.count { it == "start" })
        assertEquals(1, keepAlive.events.count { it.startsWith("stop") })
    }

    @Test
    fun `a keep-alive that cannot start is not followed and gives back what it took`() = runTest {
        keepAlive.refuseStart = true
        val core = core()
        watch(core).start()
        hasQueuedWork.value = false
        runCurrent()

        // Review b: the wake lock is released on this path too.
        assertEquals(listOf("stop Idle"), keepAlive.events)
    }

    @Test
    fun `a start that fails while a watch runs leaves that watch's keep-alive alone`() = runTest {
        val core = core()
        val watch = watch(core)
        watch.start()
        keepAlive.refuseStart = true
        watch.start()
        runCurrent()

        assertEquals(0, keepAlive.events.count { it.startsWith("stop") })
    }

    @Test
    fun `a watch cancelled with its scope stops the keep-alive`() = runTest {
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job() + UnconfinedTestDispatcher(testScheduler))
        val watch = PreparationKeepAliveWatch(keepAlive, core().state, hasQueuedWork, scope)
        watch.start()
        runCurrent()

        scope.cancel()
        runCurrent()

        // Review b: a cancelled follow() no longer skips stop(), so the wake lock goes.
        assertTrue(keepAlive.events.last().startsWith("stop"), keepAlive.events.toString())
    }

    private class RecordingKeepAlive : PreparationKeepAlive {
        val events = mutableListOf<String>()
        var lastState: TtsChapterPreparationState? = null
        var refuseStart = false

        override fun start() {
            if (refuseStart) throw IllegalStateException("not allowed from the background")
            events += "start"
        }

        override fun update(state: TtsChapterPreparationState) {
            lastState = state
            events += "update ${describe(state)}"
        }

        override fun stop(state: TtsChapterPreparationState) {
            lastState = state
            events += "stop ${describe(state)}"
        }

        private fun describe(state: TtsChapterPreparationState) = when (state) {
            is TtsChapterPreparationState.Running -> "Running ${state.done}/${state.total}"
            else -> state::class.simpleName.orEmpty()
        }
    }
}
