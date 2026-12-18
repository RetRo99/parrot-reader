package com.retro99.base

import kotlin.test.Test
import kotlin.test.assertEquals

class CoverSampleSizeTest {
    @Test
    fun `a cover within the limit decodes whole`() {
        assertEquals(1, coverSampleSize(1600, 2400, maxSide = 2400))
        assertEquals(1, coverSampleSize(600, 900))
    }

    @Test
    fun `a huge cover is sampled until its long side fits`() {
        assertEquals(4, coverSampleSize(8000, 8000))
        assertEquals(2, coverSampleSize(2049, 100))
        assertEquals(8, coverSampleSize(1000, 12000, maxSide = 2000))
    }
}
