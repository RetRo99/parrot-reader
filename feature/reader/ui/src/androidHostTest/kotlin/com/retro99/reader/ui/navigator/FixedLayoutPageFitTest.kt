package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

/** How much smaller Readium's width-fitted fixed-layout row is drawn so the whole page shows. */
class FixedLayoutPageFitTest {

    @Test
    fun `a page taller than the reader at full width is drawn to the reader's height`() {
        // Fold 3 upright: a 600x800 page fitted to 1768 px wide is 2357 tall in a 1805 px reader.
        assertEquals(1805f / 2357, fixedLayoutPageScale(1768, 1805, 1768, 2357))
        // Lenovo sideways: two 1080 px pages, each 1440 tall, in a 2160x1150 reader.
        assertEquals(1150f / 1440, fixedLayoutPageScale(2160, 1150, 2160, 1440))
    }

    @Test
    fun `a page that already fits is left as Readium drew it, never enlarged`() {
        assertEquals(1f, fixedLayoutPageScale(1080, 2000, 1080, 1440))
        assertEquals(1f, fixedLayoutPageScale(1080, 1440, 1080, 1440))
    }

    @Test
    fun `a row wider than the reader is drawn to the reader's width`() {
        assertEquals(0.5f, fixedLayoutPageScale(1000, 2000, 2000, 1000))
    }
}
