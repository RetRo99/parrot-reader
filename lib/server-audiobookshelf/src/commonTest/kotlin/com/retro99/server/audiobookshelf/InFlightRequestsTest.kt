package com.retro99.server.audiobookshelf

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class InFlightRequestsTest {
    @Test
    fun `callers of one key share one request and different keys do not`() = runTest {
        val flights = InFlightRequests()
        var calls = 0
        val answers = listOf(
            async { flights.share("a") { calls++; delay(20); "x" } },
            async { flights.share("a") { calls++; delay(20); "x" } },
            async { flights.share("b") { calls++; delay(20); "y" } },
        ).awaitAll()
        assertEquals(listOf("x", "x", "y"), answers)
        assertEquals(2, calls)
    }

    @Test
    fun `a failed shared request fails every waiter and the next call asks again`() = runTest {
        val flights = InFlightRequests()
        var calls = 0
        val waiters = List(2) { async { runCatching { flights.share("a") { calls++; delay(20); error("boom") } } } }
        waiters.awaitAll().forEach { assertEquals("boom", it.exceptionOrNull()?.message) }
        assertEquals("ok", flights.share("a") { calls++; "ok" })
        assertEquals(2, calls)
    }

    @Test
    fun `one waiter cancelled while the others still get the answer`() = runTest {
        val flights = InFlightRequests()
        val gate = CompletableDeferred<String>()
        var calls = 0
        val first = async { flights.share("a") { calls++; gate.await() } }
        val second = async { flights.share("a") { calls++; gate.await() } }
        advanceUntilIdle()
        first.cancel()
        gate.complete("answer")
        assertEquals("answer", second.await())
        assertEquals(1, calls)
        assertFailsWith<kotlinx.coroutines.CancellationException> { first.await() }
    }

    @Test
    fun `a completed request is not reused`() = runTest {
        val flights = InFlightRequests()
        var calls = 0
        assertEquals(1, flights.share("a") { ++calls })
        assertEquals(2, flights.share("a") { ++calls })
    }
}
