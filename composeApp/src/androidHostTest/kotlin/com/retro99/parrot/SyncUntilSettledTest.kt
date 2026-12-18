package com.retro99.parrot

import com.retro99.sync.domain.SyncResult
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncUntilSettledTest {

    @Test
    fun triesAgainAfterAFailureAndStopsOnceASyncGetsThrough() = runTest {
        val results = ArrayDeque(listOf(SyncResult.Failed("down"), SyncResult.Offline(1), SyncResult.Completed(1, 0, 0)))
        var calls = 0
        syncUntilSettled { calls++; results.removeFirst() }
        assertEquals(3, calls)
        assertEquals(2_000L + 4_000L, currentTime)
    }

    @Test
    fun givesUpAfterItsAttempts() = runTest {
        var calls = 0
        syncUntilSettled(attempts = 3) { calls++; SyncResult.Failed("down") }
        assertEquals(3, calls)
        assertEquals(2_000L + 4_000L, currentTime, "no wait after the last attempt")
    }

    @Test
    fun aSignedOutAnswerIsNotRetried() = runTest {
        var calls = 0
        syncUntilSettled { calls++; SyncResult.NotAuthenticated }
        assertEquals(1, calls)
    }
}
