package com.retro99.reader.domain.pen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PagePlacementsTest {
    private fun at(top: Float) = PagePlacement(0f, top, 1000f, 1400f)

    @Test
    fun `a page that scrolled off is not under the touch even if its old rectangle was`() {
        val placements = PagePlacements()
        placements.beginPass()
        placements.record(page = 2, placement = at(0f))
        // Scrolled: the next pass draws page 3 where page 2 was.
        placements.beginPass()
        placements.record(page = 3, placement = at(0f))
        assertEquals(3, placements.pick(500f, 300f, viewHeight = 1800f))
        assertNull(placements.placementOf(2))
    }

    @Test
    fun `pages of one pass are all kept and the touch picks by position`() {
        val placements = PagePlacements()
        placements.beginPass()
        placements.record(1, at(-1000f))
        placements.record(2, at(408f))
        assertEquals(1, placements.pick(500f, 100f, 1800f))
        assertEquals(2, placements.pick(500f, 900f, 1800f))
    }

    @Test
    fun `a touch on no drawn page picks none`() {
        val placements = PagePlacements()
        placements.beginPass()
        placements.record(1, at(0f))
        assertNull(placements.pick(500f, 1500f, 1800f))
    }

    @Test
    fun `of two overlapping candidates the one with more inside the view wins`() {
        val placements = PagePlacements()
        placements.beginPass()
        placements.record(1, PagePlacement(0f, -1300f, 1000f, 1400f)) // 100 px visible
        placements.record(2, PagePlacement(0f, -1300f, 1000f, 3000f)) // overlapping, mostly visible
        assertEquals(2, placements.pick(500f, 50f, 1800f))
    }
}
