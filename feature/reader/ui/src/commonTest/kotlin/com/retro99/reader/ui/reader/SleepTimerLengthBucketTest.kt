package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class SleepTimerLengthBucketTest {
    private val minute = 60_000L

    @Test
    fun timerLengthsFallIntoFourBoundedBuckets() {
        assertEquals("up_to_15_min", sleepTimerLengthBucket(5 * minute))
        assertEquals("up_to_15_min", sleepTimerLengthBucket(15 * minute))
        assertEquals("up_to_30_min", sleepTimerLengthBucket(30 * minute))
        assertEquals("up_to_60_min", sleepTimerLengthBucket(45 * minute))
        assertEquals("up_to_60_min", sleepTimerLengthBucket(60 * minute))
        assertEquals("over_60_min", sleepTimerLengthBucket(90 * minute))
    }
}
