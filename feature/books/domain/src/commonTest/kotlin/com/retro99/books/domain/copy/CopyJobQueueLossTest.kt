package com.retro99.books.domain.copy

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** R3 Q1 and Q2: a keep-alive loss always holds the copy it stops, whenever it comes. */
class CopyJobQueueLossTest {
    private val keepAlive = FakeKeepAlive()
    private val queue = CopyJobQueue(keepAlive).apply { setInFront(true) }
    private val job = CopyJob(
        jobId = "job-1",
        request = storytellerRequest(),
        state = CopyJobState.Queued,
        createdAt = "2026-10-18T00:00:00Z",
        updatedAt = "2026-10-18T00:00:00Z",
    )

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    @Test
    fun twoLossesInARowDuringTheSecondAttemptHoldTheCopy() = runTest {
        var attempts = 0
        val finish = CompletableDeferred<Unit>()
        val life = queue.launch(scope(), job) {
            attempts++
            finish.await()
        }
        runCurrent()
        queue.keepAliveLost()
        queue.setInFront(true)
        runCurrent()
        assertEquals(2, attempts)

        queue.keepAliveLost()
        queue.keepAliveLost()
        runCurrent()

        assertFalse(life.isCompleted, "the copy ended although it was only stopped")
        assertEquals(setOf("job-1"), queue.held.first(), "the copy is not held")
        queue.setInFront(true)
        runCurrent()
        assertEquals(3, attempts)
        finish.complete(Unit)
        runCurrent()
        assertTrue(life.isCompleted)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun aLossBetweenTheGateAndTheStartStopsThatCopy() = runTest {
        var attempts = 0
        keepAlive.onStart = {
            keepAlive.onStart = {}
            queue.keepAliveLost()
        }
        val life = queue.launch(scope(), job) { attempts++ }
        runCurrent()

        assertEquals(0, attempts, "the copy ran after the keep-alive was lost")
        assertEquals(setOf("job-1"), queue.held.first(), "the copy is not held")
        assertFalse(life.isCompleted)
        queue.setInFront(true)
        runCurrent()
        assertEquals(1, attempts)
        assertTrue(life.isCompleted)
    }
}
