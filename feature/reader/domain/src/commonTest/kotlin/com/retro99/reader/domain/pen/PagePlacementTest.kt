package com.retro99.reader.domain.pen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PagePlacementTest {

    private fun assertNear(expected: Float, actual: Float, message: String = "") =
        assertTrue(kotlin.math.abs(expected - actual) < 1e-4f, "$message expected $expected but was $actual")

    @Test
    fun `a point survives the round trip at any page size and offset`() {
        val sizes = listOf(
            PagePlacement(0f, 0f, 360f, 509f), // phone, fit to width
            PagePlacement(-120f, -3400f, 1080f, 1527f), // zoomed 3x, scrolled
            PagePlacement(24f, 80f, 720f, 1018f), // tablet, page centred
            PagePlacement(0f, 0f, 509f, 360f), // sideways page
            PagePlacement(7.5f, 12.25f, 33f, 47f), // tiny
        )
        for (page in sizes) {
            for ((nx, ny) in listOf(0f to 0f, 1f to 1f, 0.5f to 0.25f, 0.137f to 0.912f)) {
                val x = page.screenX(nx)
                val y = page.screenY(ny)
                assertNear(nx, page.normX(x), "x at ${page.width}")
                assertNear(ny, page.normY(y), "y at ${page.width}")
            }
        }
    }

    @Test
    fun `the same normalised point lands on the same spot of the page after a resize`() {
        // A touch at 25 percent across and 40 percent down, before and after the window grows.
        val before = PagePlacement(0f, 100f, 400f, 600f)
        val after = PagePlacement(30f, -50f, 1000f, 1500f)
        val nx = before.normX(100f)
        val ny = before.normY(340f)
        assertNear(0.25f, nx)
        assertNear(0.4f, ny)
        assertNear(280f, after.screenX(nx))
        assertNear(550f, after.screenY(ny))
    }

    @Test
    fun `a touch outside the page is held on its edge`() {
        val page = PagePlacement(50f, 50f, 100f, 200f)
        assertEquals(0f, page.normX(-30f))
        assertEquals(1f, page.normX(400f))
        assertEquals(0f, page.normY(0f))
        assertEquals(1f, page.normY(900f))
    }

    @Test
    fun `a width keeps its share of the page when the page is zoomed`() {
        val small = PagePlacement(0f, 0f, 360f, 500f)
        val zoomed = PagePlacement(0f, 0f, 1080f, 1500f)
        val fraction = small.normWidth(3.6f)
        assertNear(0.01f, fraction)
        assertNear(10.8f, zoomed.pxWidth(fraction))
    }

    @Test
    fun `aspect is height over width and contains follows the box`() {
        val page = PagePlacement(10f, 20f, 100f, 150f)
        assertNear(1.5f, page.aspect)
        assertTrue(page.contains(10f, 20f))
        assertTrue(page.contains(110f, 170f))
        assertFalse(page.contains(9f, 100f))
        assertFalse(page.contains(50f, 171f))
    }

    @Test
    fun `a page with no size never divides by zero`() {
        val page = PagePlacement(0f, 0f, 0f, 0f)
        assertEquals(0f, page.normX(5f))
        assertEquals(0f, page.normY(5f))
        assertEquals(0f, page.normWidth(3f))
    }
}
