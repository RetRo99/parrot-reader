package com.retro99.books.ui.list

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-2392: no cover-size slider above one book. */
class CoverSizeSliderTest {
    @Test
    fun `a few books show no slider`() {
        assertFalse(coverSizeSliderShown(0))
        assertFalse(coverSizeSliderShown(1))
        assertFalse(coverSizeSliderShown(5))
    }

    @Test
    fun `six books or more show the slider`() {
        assertTrue(coverSizeSliderShown(6))
        assertTrue(coverSizeSliderShown(200))
    }
}
