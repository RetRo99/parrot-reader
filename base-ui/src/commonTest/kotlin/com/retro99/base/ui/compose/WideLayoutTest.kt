package com.retro99.base.ui.compose

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class WideLayoutTest {
    private fun layout(width: Float, header: Boolean = false) = wideLayoutFor(width.dp, header)

    @Test
    fun `phone upright keeps the bottom bar and one pane`() {
        assertEquals(WideLayout(NavPlacement.BottomBar, false), layout(360f))
        assertEquals(WideLayout(NavPlacement.BottomBar, false), layout(430f))
    }

    @Test
    fun `Fold cover screen at 320 dp keeps the bottom bar and one pane`() {
        assertEquals(WideLayout(NavPlacement.BottomBar, false), layout(320f))
        assertEquals(WideLayout(NavPlacement.BottomBar, false), layout(599f))
    }

    @Test
    fun `Fold inner screen at 673 dp has the rail and one pane`() {
        assertEquals(WideLayout(NavPlacement.Rail, false), layout(673f))
        assertEquals(WideLayout(NavPlacement.Rail, false), layout(600f))
    }

    @Test
    fun `phone sideways under 840 dp has the rail and one pane`() {
        assertEquals(WideLayout(NavPlacement.Rail, false), layout(780f))
        assertEquals(WideLayout(NavPlacement.Rail, false), layout(839f))
    }

    @Test
    fun `big phone sideways at 891 dp has the rail and two panes`() {
        assertEquals(WideLayout(NavPlacement.Rail, true), layout(891f))
        assertEquals(WideLayout(NavPlacement.Rail, true), layout(840f))
    }

    @Test
    fun `tablet sideways has the rail and two panes`() {
        assertEquals(WideLayout(NavPlacement.Rail, true), layout(1280f))
    }

    @Test
    fun `desktop web shows the site header and two panes from 840 dp`() {
        assertEquals(WideLayout(NavPlacement.SiteHeader, true), layout(1280f, header = true))
        assertEquals(WideLayout(NavPlacement.SiteHeader, true), layout(900f, header = true))
    }

    @Test
    fun `web under 840 dp has no site header`() {
        assertEquals(WideLayout(NavPlacement.Rail, false), layout(700f, header = true))
        assertEquals(WideLayout(NavPlacement.BottomBar, false), layout(400f, header = true))
    }

    @Test
    fun `the list pane is a third of the width kept between 320 and 420 dp`() {
        assertEquals(320.dp, listPaneWidthFor(760.dp))
        assertEquals(360.dp, listPaneWidthFor(1000.dp))
        assertEquals(420.dp, listPaneWidthFor(1800.dp))
    }

    @Test
    fun `the width class the app reads gives the same layout as the width`() {
        listOf(320f, 599f, 600f, 839f, 840f, 1280f).forEach { w ->
            listOf(false, true).forEach { header ->
                assertEquals(wideLayoutFor(w.dp, header), wideLayoutFor(widthClassFor(w.dp), header), "$w $header")
            }
        }
    }
}
