package com.retro99.books.ui.list

import com.retro99.base.ui.compose.WindowWidthClass
import kotlin.test.Test
import kotlin.test.assertEquals

class FiltersAsPopoverTest {
    @Test
    fun `phones keep the sheet and tablets and the web get the popover`() {
        assertEquals(false, filtersAsPopover(false, WindowWidthClass.Compact))
        assertEquals(true, filtersAsPopover(false, WindowWidthClass.Medium))
        assertEquals(true, filtersAsPopover(false, WindowWidthClass.Expanded))
        assertEquals(true, filtersAsPopover(true, WindowWidthClass.Compact))
    }
}
