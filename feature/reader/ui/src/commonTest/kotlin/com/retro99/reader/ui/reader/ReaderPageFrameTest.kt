package com.retro99.reader.ui.reader

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

// design/WEB_READER_PANELS_DESIGN.md §0: a floating panel never changes the frame; a pinned one
// docks from a 1200 window and the frame follows the same lane rule inside the rest.
class ReaderPageFrameTest {
    // window -> frame, lane, panel, docked, modal
    private val floating = listOf(
        390 to ReaderPageFrame(390.dp, 0.dp, 334.dp, docked = false, modal = true),
        599 to ReaderPageFrame(599.dp, 0.dp, 400.dp, docked = false, modal = true),
        600 to ReaderPageFrame(600.dp, 0.dp, 400.dp, docked = false, modal = false),
        879 to ReaderPageFrame(879.dp, 0.dp, 400.dp, docked = false, modal = false),
        880 to ReaderPageFrame(680.dp, 100.dp, 400.dp, docked = false, modal = false),
        899 to ReaderPageFrame(699.dp, 100.dp, 400.dp, docked = false, modal = false),
        900 to ReaderPageFrame(700.dp, 100.dp, 400.dp, docked = false, modal = false),
        1024 to ReaderPageFrame(824.dp, 100.dp, 400.dp, docked = false, modal = false),
        1099 to ReaderPageFrame(899.dp, 100.dp, 400.dp, docked = false, modal = false),
        1100 to ReaderPageFrame(900.dp, 100.dp, 400.dp, docked = false, modal = false),
        1199 to ReaderPageFrame(999.dp, 100.dp, 400.dp, docked = false, modal = false),
        1200 to ReaderPageFrame(1000.dp, 100.dp, 400.dp, docked = false, modal = false),
        1280 to ReaderPageFrame(1080.dp, 100.dp, 400.dp, docked = false, modal = false),
        1440 to ReaderPageFrame(1240.dp, 100.dp, 400.dp, docked = false, modal = false),
        1499 to ReaderPageFrame(1299.dp, 100.dp, 400.dp, docked = false, modal = false),
        1500 to ReaderPageFrame(1300.dp, 100.dp, 400.dp, docked = false, modal = false),
        1920 to ReaderPageFrame(1720.dp, 100.dp, 400.dp, docked = false, modal = false),
    )

    private val pinned = listOf(
        390 to ReaderPageFrame(390.dp, 0.dp, 334.dp, docked = false, modal = true),
        599 to ReaderPageFrame(599.dp, 0.dp, 400.dp, docked = false, modal = true),
        600 to ReaderPageFrame(600.dp, 0.dp, 400.dp, docked = false, modal = false),
        879 to ReaderPageFrame(879.dp, 0.dp, 400.dp, docked = false, modal = false),
        880 to ReaderPageFrame(680.dp, 100.dp, 400.dp, docked = false, modal = false),
        899 to ReaderPageFrame(699.dp, 100.dp, 400.dp, docked = false, modal = false),
        900 to ReaderPageFrame(700.dp, 100.dp, 400.dp, docked = false, modal = false),
        1024 to ReaderPageFrame(824.dp, 100.dp, 400.dp, docked = false, modal = false),
        1099 to ReaderPageFrame(899.dp, 100.dp, 400.dp, docked = false, modal = false),
        1100 to ReaderPageFrame(900.dp, 100.dp, 400.dp, docked = false, modal = false),
        1199 to ReaderPageFrame(999.dp, 100.dp, 400.dp, docked = false, modal = false),
        1200 to ReaderPageFrame(800.dp, 0.dp, 400.dp, docked = true, modal = false),
        1280 to ReaderPageFrame(680.dp, 100.dp, 400.dp, docked = true, modal = false),
        1440 to ReaderPageFrame(840.dp, 100.dp, 400.dp, docked = true, modal = false),
        1499 to ReaderPageFrame(899.dp, 100.dp, 400.dp, docked = true, modal = false),
        1500 to ReaderPageFrame(900.dp, 100.dp, 400.dp, docked = true, modal = false),
        1920 to ReaderPageFrame(1320.dp, 100.dp, 400.dp, docked = true, modal = false),
    )

    @Test
    fun aFloatingPanelLeavesTheFrameAsWithoutOne() {
        for ((window, want) in floating) {
            assertEquals(want, readerPageFrame(window.dp, panelShown = true, pinned = false), "window $window")
            assertEquals(want.frame, readerPageFrame(window.dp, panelShown = false, pinned = false).frame, "window $window closed")
        }
    }

    @Test
    fun aPinnedPanelDocksFrom1200AndTheFrameKeepsTheLaneRule() {
        for ((window, want) in pinned) {
            assertEquals(want, readerPageFrame(window.dp, panelShown = true, pinned = true), "window $window")
        }
    }

    @Test
    fun listeningDocksFrom960AndLeavesTheRestToReading() {
        val narrower = readerPageFrame(959.dp, panelShown = true, pinned = true, earlyDock = true)
        assertEquals(false, narrower.docked)
        val wide = readerPageFrame(960.dp, panelShown = true, pinned = true, earlyDock = true)
        assertEquals(ReaderPageFrame(560.dp, 0.dp, 400.dp, docked = true, modal = false), wide)
    }

    @Test
    fun pinnedWithNoPanelShownIsTheFloatingFrame() {
        for ((window, want) in floating) {
            assertEquals(want.frame, readerPageFrame(window.dp, panelShown = false, pinned = true).frame, "window $window")
        }
    }
}
