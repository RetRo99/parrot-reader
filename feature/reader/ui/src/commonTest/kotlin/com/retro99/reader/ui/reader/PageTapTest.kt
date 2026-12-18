package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

// While the bars are up a tap on the page only hides them: a reach for a bar button that lands
// on the page must not turn it (04-reader.md P1 #3). With the bars down, the sides turn pages.
class PageTapTest {
    @Test
    fun withTheBarsUpEveryTapOnlyHidesThem() {
        for (x in listOf(0.1, 0.5, 0.9)) {
            assertEquals(PageTap.HIDE_BARS, pageTap(x, barsUp = true, tapNavigationEnabled = true, mouseTurns = false))
            assertEquals(PageTap.HIDE_BARS, pageTap(x, barsUp = true, tapNavigationEnabled = true, mouseTurns = true))
        }
    }

    @Test
    fun withTheBarsDownTheSidesDoTheirTapActions() {
        assertEquals(PageTap.LEFT_ACTION, pageTap(0.1, barsUp = false, tapNavigationEnabled = true, mouseTurns = false))
        assertEquals(PageTap.RIGHT_ACTION, pageTap(0.9, barsUp = false, tapNavigationEnabled = true, mouseTurns = false))
        assertEquals(PageTap.TOGGLE_BARS, pageTap(0.5, barsUp = false, tapNavigationEnabled = true, mouseTurns = false))
    }

    @Test
    fun tapNavigationOffLeavesTheSidesAlone() {
        assertEquals(PageTap.NONE, pageTap(0.1, barsUp = false, tapNavigationEnabled = false, mouseTurns = false))
        assertEquals(PageTap.NONE, pageTap(0.9, barsUp = false, tapNavigationEnabled = false, mouseTurns = false))
    }

    @Test
    fun aWideWebMouseClickOnASideTurnsLikeItsButton() {
        assertEquals(PageTap.PREVIOUS, pageTap(0.1, barsUp = false, tapNavigationEnabled = false, mouseTurns = true))
        assertEquals(PageTap.NEXT, pageTap(0.9, barsUp = false, tapNavigationEnabled = false, mouseTurns = true))
        assertEquals(PageTap.TOGGLE_BARS, pageTap(0.5, barsUp = false, tapNavigationEnabled = true, mouseTurns = true))
    }
}
