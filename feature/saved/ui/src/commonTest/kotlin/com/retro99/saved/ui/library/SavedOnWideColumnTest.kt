package com.retro99.saved.ui.library

import com.retro99.base.ui.compose.WindowWidthClass
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-3270: the sync card's column does not depend on whether one book is open. */
class SavedOnWideColumnTest {
    @Test
    fun `wide web workspace puts the sync card on the column`() {
        assertTrue(savedOnWideColumn(hasWideLayout = true, widthClass = WindowWidthClass.Expanded))
    }

    @Test
    fun `no wide workspace or a narrower window keeps the full width card`() {
        assertFalse(savedOnWideColumn(hasWideLayout = false, widthClass = WindowWidthClass.Expanded))
        assertFalse(savedOnWideColumn(hasWideLayout = true, widthClass = WindowWidthClass.Medium))
    }
}
