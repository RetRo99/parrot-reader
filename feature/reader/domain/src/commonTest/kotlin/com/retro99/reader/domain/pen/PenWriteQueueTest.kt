package com.retro99.reader.domain.pen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PenWriteQueueTest {
    private fun stroke(id: String) = PenStroke(id, 1, 0xFF000000, 0.005f, floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f), 1)
    private fun insert(id: String) = listOf<PenOp>(PenOp.Insert(stroke(id)))

    @Test
    fun `a change is stored when flush returns and the order is kept`() = runTest {
        val stored = mutableListOf<String>()
        val queue = PenWriteQueue(backgroundScope, { ops -> ops.forEach { stored += (it as PenOp.Insert).stroke.id } })
        queue.enqueue(insert("a"))
        queue.enqueue(insert("b"))
        assertTrue(queue.flush())
        assertEquals(listOf("a", "b"), stored)
    }

    @Test
    fun `a failing write is reported and kept and stored once the store works`() = runTest {
        val errors = mutableListOf<Throwable>()
        val stored = mutableListOf<String>()
        var failing = true
        val queue = PenWriteQueue(
            backgroundScope,
            { ops ->
                if (failing) throw IllegalStateException("disk full")
                ops.forEach { stored += (it as PenOp.Insert).stroke.id }
            },
            onError = { errors += it },
        )
        queue.enqueue(insert("a"))
        assertFalse(queue.flush())
        assertTrue(errors.isNotEmpty())
        assertTrue(stored.isEmpty())
        failing = false
        assertTrue(queue.flush())
        assertEquals(listOf("a"), stored)
    }

    @Test
    fun `a failed write is retried on a timer without another change`() = runTest {
        val stored = mutableListOf<String>()
        var failing = true
        val queue = PenWriteQueue(
            backgroundScope,
            { ops ->
                if (failing) throw IllegalStateException("locked")
                ops.forEach { stored += (it as PenOp.Insert).stroke.id }
            },
            retryDelayMs = 500,
        )
        queue.enqueue(insert("a"))
        runCurrent()
        assertTrue(stored.isEmpty())
        failing = false
        advanceTimeBy(600)
        runCurrent()
        assertEquals(listOf("a"), stored)
    }

    @Test
    fun `a later change waits behind a failed earlier one`() = runTest {
        val stored = mutableListOf<String>()
        var failFirst = true
        val queue = PenWriteQueue(backgroundScope, { ops ->
            val id = (ops.single() as PenOp.Insert).stroke.id
            if (id == "a" && failFirst) {
                failFirst = false
                throw IllegalStateException("once")
            }
            stored += id
        })
        queue.enqueue(insert("a"))
        queue.enqueue(insert("b"))
        queue.flush()
        queue.flush()
        assertEquals(listOf("a", "b"), stored)
    }

    @Test
    fun `cancellation is not reported as a write error`() = runTest {
        val errors = mutableListOf<Throwable>()
        val queue = PenWriteQueue(backgroundScope, { throw CancellationException("scope gone") }, onError = { errors += it })
        queue.enqueue(insert("a"))
        runCurrent()
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `flush gives up at its timeout while the store hangs`() = runTest {
        val queue = PenWriteQueue(backgroundScope, { awaitCancellation() })
        queue.enqueue(insert("a"))
        assertFalse(queue.flush(timeoutMs = 1_000))
    }

    @Test
    fun `what was queued before close is still stored`() = runTest {
        val stored = mutableListOf<String>()
        val queue = PenWriteQueue(backgroundScope, { ops -> ops.forEach { stored += (it as PenOp.Insert).stroke.id } })
        queue.enqueue(insert("a"))
        queue.close()
        queue.flush()
        assertEquals(listOf("a"), stored)
    }

    @Test
    fun `a timeout inside a write does not end the worker`() = runTest {
        val stored = mutableListOf<String>()
        var timeOut = true
        val queue = PenWriteQueue(backgroundScope, { ops ->
            if (timeOut) {
                timeOut = false
                withTimeout(10) { awaitCancellation() }
            }
            ops.forEach { stored += (it as PenOp.Insert).stroke.id }
        })
        queue.enqueue(insert("a"))
        runCurrent()
        queue.enqueue(insert("b"))
        assertTrue(queue.flush())
        assertEquals(listOf("a", "b"), stored)
    }

    @Test
    fun `a timeout inside a write is reported`() = runTest {
        val errors = mutableListOf<Throwable>()
        var timeOut = true
        val queue = PenWriteQueue(backgroundScope, { _ ->
            if (timeOut) {
                timeOut = false
                withTimeout(10) { awaitCancellation() }
            }
        }, onError = { errors += it })
        queue.enqueue(insert("a"))
        runCurrent()
        advanceTimeBy(11)
        runCurrent()
        assertEquals(1, errors.size)
    }

    @Test
    fun `a store that keeps failing is not retried forever`() = runTest {
        var calls = 0
        val errors = mutableListOf<Throwable>()
        val queue = PenWriteQueue(backgroundScope, { calls++; throw IllegalStateException("locked") }, onError = { errors += it }, retryDelayMs = 100)
        queue.enqueue(insert("a"))
        advanceTimeBy(3_600_000)
        runCurrent()
        val settled = calls
        assertTrue(settled in 2..20, "calls=$settled")
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(settled, calls)
        assertTrue(errors.size >= settled)
    }

    @Test
    fun `after it gave up the next change tries again and keeps the old one`() = runTest {
        val stored = mutableListOf<String>()
        var failing = true
        val queue = PenWriteQueue(backgroundScope, { ops ->
            if (failing) throw IllegalStateException("locked")
            ops.forEach { stored += (it as PenOp.Insert).stroke.id }
        }, retryDelayMs = 100)
        queue.enqueue(insert("a"))
        advanceTimeBy(3_600_000)
        runCurrent()
        failing = false
        queue.enqueue(insert("b"))
        assertTrue(queue.flush())
        assertEquals(listOf("a", "b"), stored)
    }

    @Test
    fun `pending lists what is not stored yet`() = runTest {
        var failing = true
        val queue = PenWriteQueue(backgroundScope, { if (failing) throw IllegalStateException("x") })
        queue.enqueue(insert("a"))
        queue.enqueue(insert("b"))
        runCurrent()
        assertEquals(listOf("a", "b"), queue.pending().map { (it as PenOp.Insert).stroke.id })
        failing = false
        assertTrue(queue.flush())
        assertTrue(queue.pending().isEmpty())
    }
}
