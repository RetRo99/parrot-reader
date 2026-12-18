package com.retro99.base.ui.compose

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

/** The anchor rule of design/WEB_WIDE_LAYOUTS_DESIGN.md §3 (gap 8, margin 16). */
class AnchorRuleTest {
    private val window = IntSize(1280, 800)
    private fun place(anchor: IntRect, popup: IntSize, win: IntSize = window) = anchoredPopupOffset(anchor, popup, win, 8, 16)

    @Test
    fun belowWithLeftEdgesLinedUp() {
        assertEquals(IntOffset(100, 148), place(IntRect(100, 100, 200, 140), IntSize(280, 300)))
    }

    @Test
    fun rightEdgesLinedUpWhenItWouldPassTheRightEdge() {
        // 1100 + 280 > 1280 - 16: the popup's right edge goes to the button's right edge.
        assertEquals(IntOffset(1200 - 280, 148), place(IntRect(1100, 100, 1200, 140), IntSize(280, 300)))
    }

    @Test
    fun fitsExactlyAtTheMarginStaysLeftAligned() {
        assertEquals(IntOffset(984, 148), place(IntRect(984, 100, 1100, 140), IntSize(280, 300)))
    }

    @Test
    fun aboveWhenNoRoomBelowAndMoreAbove() {
        // Below: 800 - 700 - 8 = 92 < 300 + 16; above: 660 - 8 = 652.
        assertEquals(IntOffset(100, 660 - 8 - 300), place(IntRect(100, 660, 200, 700), IntSize(280, 300)))
    }

    @Test
    fun staysBelowWhenAboveHasLessRoom() {
        // Too tall for either side, below has more room: stays below, kept inside the window.
        assertEquals(IntOffset(100, 800 - 700), place(IntRect(100, 200, 200, 240), IntSize(280, 700)))
    }

    @Test
    fun neverOffTheLeftEdge() {
        // Right-aligned to a button near the left edge of a narrow window: too wide for two 16 margins, so the room is shared.
        assertEquals(IntOffset(5, 148), place(IntRect(10, 100, 100, 140), IntSize(360, 300), IntSize(370, 800)))
    }

    @Test
    fun keepsTheSideMarginWhenTheButtonSitsAtTheEdge() {
        assertEquals(IntOffset(16, 148), place(IntRect(0, 100, 60, 140), IntSize(280, 300), IntSize(360, 800)))
        assertEquals(IntOffset(360 - 16 - 280, 148), place(IntRect(300, 100, 360, 140), IntSize(280, 300), IntSize(360, 800)))
    }
}
