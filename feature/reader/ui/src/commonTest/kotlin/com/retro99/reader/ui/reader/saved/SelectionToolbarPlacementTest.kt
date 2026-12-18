package com.retro99.reader.ui.reader.saved

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.retro99.reader.ui.navigator.PageRect
import kotlin.test.Test
import kotlin.test.assertEquals

class SelectionToolbarPlacementTest {
    private fun place(top: Int, bottom: Int, floor: Int = 760, ceiling: Int = 0) =
        selectionToolbarY(top, bottom, 116, ceiling, floor, 12, 32)

    @Test fun topSelectionClearsHandlesBelow() {
        assertEquals(132, place(60, 100))
    }

    @Test fun bottomSelectionPlacesTwelveAboveFirstLine() {
        assertEquals(552, place(680, 720))
    }

    @Test fun panelOrKeyboardForcesAbove() {
        assertEquals(332, place(460, 540, floor = 620))
    }

    @Test fun fullPageSelectionPinsAboveProgress() {
        assertEquals(644, place(0, 760))
    }

    @Test fun topBarCannotBeCovered() {
        assertEquals(72, place(10, 40, ceiling = 65))
    }

    @Test fun obscuredSelectionCannotPutToolbarInsidePanel() {
        assertEquals(384, place(700, 740, floor = 500))
    }

    @Test fun panelCentresOnSelection() {
        assertEquals(400, selectionToolbarX(656, 512, 1440))
    }

    @Test fun panelStaysInsideAtTheEdges() {
        assertEquals(0, selectionToolbarX(130, 512, 1440))
        assertEquals(928, selectionToolbarX(1300, 512, 1440))
    }

    @Test fun panelWiderThanBoxSticksLeft() {
        assertEquals(0, selectionToolbarX(200, 512, 400))
    }

    // Android: a tablet spread 2000 px wide from window x 0, panel 1088 (480 dp plus padding at 2x).
    private val spread = IntRect(0, 100, 2000, 1200)

    @Test fun androidLeftEdgeWordKeepsThePanelAtTheLeft() {
        assertEquals(0, selectionToolbarBoxX(60, 1088, spread, 0, 2000))
    }

    @Test fun androidRightEdgeWordKeepsThePanelAtTheRight() {
        assertEquals(912, selectionToolbarBoxX(1950, 1088, spread, 0, 2000))
    }

    @Test fun androidRightPageWordCentresThePanelOnIt() {
        // Centre 1400: left 856, not the spread's middle (456).
        assertEquals(856, selectionToolbarBoxX(1400, 1088, spread, 0, 2000))
    }

    @Test fun androidLeftPageWordCentresThePanelOnIt() {
        assertEquals(156, selectionToolbarBoxX(700, 1088, spread, 0, 2000))
    }

    @Test fun androidPanelWiderThanTheReaderIsCentredAsBefore() {
        // Phone upright: the panel is the reader's width plus its padding, so it overhangs both sides evenly.
        assertEquals(-32, selectionToolbarBoxX(100, 1144, IntRect(0, 100, 1080, 2000), 0, 1080))
    }

    @Test fun androidPanelStaysInsideTheWindowWhenTheReaderRunsUnderASideBar() {
        // Reader 0..2400 but the window stops at 2280 (navigation bar on the right).
        assertEquals(2280 - 1088, selectionToolbarBoxX(2350, 1088, IntRect(0, 0, 2400, 1080), 0, 2280))
    }

    @Test fun androidOffsetReaderUsesItsOwnLeft() {
        // Reader from x 200: a word near its left keeps the panel at 200; centre 1144 inside it gives 200 + 600.
        assertEquals(200, selectionToolbarBoxX(400, 1088, IntRect(200, 0, 2200, 1000), 0, 2400))
        assertEquals(800, selectionToolbarBoxX(1144, 1088, IntRect(200, 0, 2200, 1000), 0, 2400))
    }

    @Test fun androidLeftBarKeepsTheLeftEdgeWordsPanelRightOfIt() {
        // Phone sideways, bar or cutout 150 px on the left: reader 0..2400, panel 1088.
        assertEquals(150, selectionToolbarBoxX(40, 1088, IntRect(0, 0, 2400, 1080), 150, 2400))
    }

    @Test fun androidRightBarKeepsTheRightEdgeWordsPanelLeftOfIt() {
        assertEquals(2250 - 1088, selectionToolbarBoxX(2380, 1088, IntRect(0, 0, 2400, 1080), 0, 2250))
    }

    @Test fun androidBarsOnBothSidesCentreAWiderPanelInTheSafeSpace() {
        // Space 150..2250 is 2100 wide, the panel 2200: centred, 50 over each side.
        assertEquals(100, selectionToolbarBoxX(1200, 2200, IntRect(0, 0, 2400, 1080), 150, 2250))
    }

    @Test fun draggedSelectionRepositions() {
        assertEquals(312, place(240, 280))
        assertEquals(552, place(680, 720))
    }
}

/**
 * The web reader's two-page layout: the reader area (the anchor) sits between page-turn lanes
 * and below the bar, and the selection comes in window CSS pixels. Window 1440x900, lanes 56,
 * bar 61, panel 480x240, gaps 12 above and 32 below.
 */
class SelectionToolbarWindowPlacementTest {
    private val window = IntSize(1440, 900)
    private val area = IntRect(56, 61, 1384, 860)
    private val panel = IntSize(480, 240)
    private fun place(rect: PageRect, viewportWidth: Double = 1440.0, win: IntSize = window, anchor: IntRect = area) =
        selectionToolbarWindowOffset(rect, viewportWidth, win, anchor, panel, 0, win.height - anchor.top, 12, 32)

    @Test fun leftPageWordGetsThePanelCentredUnderIt() {
        // Word 380..420 at y 140..160 on the left page: centre 400, so left 160; below at 160 + 32.
        assertEquals(IntOffset(160, 192), place(PageRect(380.0, 140.0, 420.0, 160.0)))
    }

    @Test fun rightPageWordGetsThePanelCentredUnderIt() {
        // Centre 1000 on the right page: left 760, not the window's or the area's middle.
        assertEquals(IntOffset(760, 192), place(PageRect(980.0, 140.0, 1020.0, 160.0)))
    }

    @Test fun rightPageEdgeKeepsThePanelInsideTheArea() {
        // Centre 1300: the panel would end at 1540, so its right edge goes to the area's (1384).
        assertEquals(IntOffset(1384 - 480, 192), place(PageRect(1280.0, 140.0, 1320.0, 160.0)))
    }

    @Test fun leftPageEdgeKeepsThePanelInsideTheArea() {
        assertEquals(IntOffset(56, 192), place(PageRect(120.0, 140.0, 160.0, 160.0)))
    }

    @Test fun rightPageBottomWordGetsThePanelAbove() {
        // No room below 800..820: above, 12 over the word.
        assertEquals(IntOffset(760, 800 - 12 - 240), place(PageRect(980.0, 800.0, 1020.0, 820.0)))
    }

    @Test fun windowCssPixelsScaleToDevicePixels() {
        // Twice the pixels (a 2x screen): the same right-page word, everything doubled.
        val win = IntSize(2880, 1800)
        val anchor = IntRect(112, 122, 2768, 1720)
        assertEquals(IntOffset(2000 - 240, 320 + 32), selectionToolbarWindowOffset(
            PageRect(980.0, 140.0, 1020.0, 160.0), 1440.0, win, anchor, panel, 0, win.height - anchor.top, 12, 32))
    }

    @Test fun onePageLayoutCentresOnTheWord() {
        // 900 wide, one page in a 788 area from 56: centre 450, left 210.
        assertEquals(IntOffset(210, 192), place(PageRect(430.0, 140.0, 470.0, 160.0), 900.0, IntSize(900, 900), IntRect(56, 61, 844, 860)))
    }

    // QA-BUG-2450: More opens away from the selection, on the side the one-row toolbar took.
    private fun open(top: Int, bottom: Int, expanded: Int, floor: Int = 760, ceiling: Int = 0) =
        selectionToolbarY(top, bottom, expanded, ceiling, floor, 12, 32, collapsedHeight = 116)

    @Test fun moreGrowsDownWhenTheToolbarIsBelowTheSelection() {
        // Below at 132 (60..100 + 32): the top edge stays, the bottom edge grows down.
        assertEquals(132, open(60, 100, expanded = 400))
    }

    @Test fun moreGrowsUpWhenTheToolbarIsAboveTheSelection() {
        // Above at 552 for one row (680 - 12 - 116): the bottom edge stays at 668, so the top moves up.
        assertEquals(268, open(680, 720, expanded = 400))
    }

    @Test fun moreFlipsAboveInsteadOfCoveringTheSelectionWhenItDoesNotFitBelow() {
        // Row fits below (532 + 116 < 700) but 400 does not: it goes above, never over the line.
        assertEquals(88, open(300, 500, expanded = 200, floor = 700))
    }

    @Test fun expandedMenuStaysOnScreenWhenNeitherSideOfTheWordIsTallEnough() {
        val top = open(145, 160, expanded = 212, floor = 320)
        kotlin.test.assertTrue(top >= 0 && top + 212 <= 320, "The entire menu must fit: y=$top")
    }

    @Test fun moreCardHeightIncludesAllOfTheChromeAndCanDockIfTheRangeFillsTheReader() {
        assertEquals(760 - 132, selectionMoreCardHeight(60, 100, 156, 0, 760, 12, 32))
        assertEquals(680 - 12, selectionMoreCardHeight(680, 720, 156, 0, 760, 12, 32))
        assertEquals(193, selectionMoreCardHeight(205, 225, 156, 0, 400, 12, 32))
        assertEquals(760, selectionMoreCardHeight(20, 710, 156, 0, 760, 12, 32))
    }
}
