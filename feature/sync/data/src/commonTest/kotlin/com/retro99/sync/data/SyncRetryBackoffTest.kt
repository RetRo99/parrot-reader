package com.retro99.sync.data

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncRetryBackoffTest {
    @Test
    fun doublesByAttemptUpToSixtyFourSeconds() {
        assertEquals(
            listOf(1L, 1L, 2L, 4L, 8L, 16L, 32L, 64L, 64L, 64L),
            listOf(-1, 0, 1, 2, 3, 4, 5, 6, 7, 40).map { syncRetryDelaySeconds(it, null) },
        )
    }

    @Test
    fun serverRetryAfterWinsAndIsAtLeastOneSecond() {
        assertEquals(30L, syncRetryDelaySeconds(5, 30_000L))
        assertEquals(1L, syncRetryDelaySeconds(5, 200L))
        assertEquals(1L, syncRetryDelaySeconds(0, 0L))
    }
}
