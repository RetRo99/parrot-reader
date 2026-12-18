package com.retro99.reader.domain.pen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PenBitmapPlanTest {
    @Test
    fun `height is capped as well as width`() {
        val tall = PenBitmapPlan.size(pageWidthPx = 1200f, aspect = 6f)
        assertTrue(tall.height <= PenBitmapPlan.MAX_HEIGHT)
        assertTrue(tall.width in 1..PenBitmapPlan.MAX_WIDTH)
    }

    @Test
    fun `every shape of page fits the per bitmap share of the total budget`() {
        val share = PenBitmapPlan.MAX_TOTAL_BYTES / PenBitmapPlan.MAX_BITMAPS
        for (width in listOf(300f, 900f, 1600f, 4000f)) for (aspect in listOf(0.5f, 1.414f, 3f, 20f)) {
            assertTrue(PenBitmapPlan.size(width, aspect).bytes <= share, "w=$width aspect=$aspect")
        }
        assertTrue(PenBitmapPlan.MAX_BITMAPS * share <= PenBitmapPlan.MAX_TOTAL_BYTES)
    }

    @Test
    fun `an ordinary page keeps its width and the shape of the page`() {
        val size = PenBitmapPlan.size(1000f, 1.414f)
        assertEquals(1000, size.width)
        assertEquals(1414, size.height)
    }

    @Test
    fun `shrinking halves both sides and never reaches zero`() {
        val full = PenBitmapPlan.size(1000f, 1.4f)
        val half = PenBitmapPlan.size(1000f, 1.4f, shrink = 1)
        assertEquals(full.width / 2, half.width)
        assertEquals(full.height / 2, half.height)
        val tiny = PenBitmapPlan.size(1000f, 1.4f, shrink = 30)
        assertTrue(tiny.width >= 1 && tiny.height >= 1)
    }

    @Test
    fun `a failed page is blocked with a growing delay and a success clears it`() {
        val backoff = BuildBackoff(baseMs = 2_000, maxMs = 10_000)
        assertFalse(backoff.blocked(1, 0))
        backoff.failed(1, nowMs = 0, outOfMemory = false)
        assertTrue(backoff.blocked(1, 1_999))
        assertFalse(backoff.blocked(1, 2_000))
        assertFalse(backoff.blocked(2, 1_000)) // another page is not affected
        backoff.failed(1, nowMs = 2_000, outOfMemory = false)
        assertTrue(backoff.blocked(1, 5_999))
        assertFalse(backoff.blocked(1, 6_000))
        repeat(10) { backoff.failed(1, nowMs = 100_000, outOfMemory = false) }
        assertFalse(backoff.blocked(1, 110_000)) // capped at maxMs
        backoff.succeeded(1)
        assertFalse(backoff.blocked(1, 100_001))
    }

    @Test
    fun `an out of memory shrinks the next bitmaps until one succeeds`() {
        val backoff = BuildBackoff()
        assertEquals(0, backoff.shrink())
        backoff.failed(1, 0, outOfMemory = true)
        assertEquals(1, backoff.shrink())
        backoff.failed(2, 0, outOfMemory = true)
        assertEquals(2, backoff.shrink())
        backoff.succeeded(3)
        assertEquals(0, backoff.shrink())
    }
}
