package com.retro99.reader.ui.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class TtsSynthesisPriorityGateTest {
    @Test fun `live preempts the in flight preparation, which runs again after queued preparation`() = runTest {
        val gate = TtsSynthesisPriorityGate()
        val finish = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        launch { gate.run(true) { order += "in flight"; finish.await(); order += "finished" } }
        runCurrent()
        launch { gate.run(true) { order += "queued preparation" } }
        launch { gate.run(false) { order += "live" } }
        runCurrent()
        assertEquals(listOf("in flight", "live", "queued preparation", "in flight"), order)
        finish.complete(Unit); runCurrent()
        assertEquals(listOf("in flight", "live", "queued preparation", "in flight", "finished"), order)
    }

    @Test fun `many queued preparation sentences never starve a live request`() = runTest {
        val gate = TtsSynthesisPriorityGate()
        val finish = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        launch { gate.run(true) { finish.await() } }; runCurrent()
        repeat(20) { launch { gate.run(true) { order += "preparation $it" } } }
        launch { gate.run(false) { order += "live" } }; runCurrent()
        finish.complete(Unit); runCurrent()
        assertEquals("live", order.first())
        assertEquals(21, order.size)
    }

    @Test fun `without live requests preparation runs continuously in queue order`() = runTest {
        val gate = TtsSynthesisPriorityGate()
        val order = mutableListOf<Int>()
        repeat(3) { launch { gate.run(true) { order += it } } }
        runCurrent()
        assertEquals(listOf(0, 1, 2), order)
    }

    @Test fun `cancelled queued and in flight requests do not leak the sole permit`() = runTest {
        val gate = TtsSynthesisPriorityGate()
        val finish = CompletableDeferred<Unit>()
        val running = launch { gate.run(true) { finish.await() } }; runCurrent()
        val queued = launch { gate.run(false) {} }; runCurrent()
        queued.cancel(); running.cancel(); runCurrent()
        var served = 0
        gate.run(false) { served++ }
        gate.run(true) { served++ }
        assertEquals(2, served)
    }

    @Test fun `live preempts a running preparation sentence and no preparation starts while live runs`() = runTest {
        val gate = TtsSynthesisPriorityGate()
        var preparationStarts = 0
        var preparationsFinished = 0
        // An 8 s preparation sentence, as on the Fold 3; delay stands in for a run that can be terminated.
        launch { gate.run(true) { preparationStarts++; delay(8_000); preparationsFinished++ } }
        runCurrent()

        val liveFinish = CompletableDeferred<Unit>()
        val requestedAt = currentTime
        var liveStartedAt = -1L
        launch { gate.run(false) { liveStartedAt = currentTime; liveFinish.await() } }
        advanceTimeBy(100); runCurrent()

        assertEquals(0L, liveStartedAt - requestedAt, "live start wait behind preparation, ms (-1: still waiting)")
        advanceTimeBy(20_000); runCurrent()
        assertEquals(1, preparationStarts, "preparation must not start a sentence while live synthesis runs")
        assertEquals(0, preparationsFinished)

        liveFinish.complete(Unit); advanceUntilIdle()
        assertEquals(2, preparationStarts, "the abandoned sentence runs again afterwards")
        assertEquals(1, preparationsFinished)
    }
}
