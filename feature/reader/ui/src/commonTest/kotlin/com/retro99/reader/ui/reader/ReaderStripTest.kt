package com.retro99.reader.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberEinkColors
import com.retro99.base.ui.compose.EmberNightColors
import com.retro99.reader.ui.model.ReaderThemeUi
import com.retro99.reader.ui.model.renderedPageColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ReaderStripTest {
    @Test
    fun theStripSaysTheTimeWhereThereIsNoSystemStatusBar() {
        // A phone with the bar showing has the time up there; full screen on a phone and the web (no bar at all) need the strip's.
        assertEquals("", stripClock("11:30 AM", fullscreen = false, web = false))
        assertEquals("11:30 AM", stripClock("11:30 AM", fullscreen = true, web = false))
        assertEquals("11:30 AM", stripClock("11:30 AM", fullscreen = false, web = true))
        assertEquals("11:30 AM", stripClock("11:30 AM", fullscreen = true, web = true))
    }

    @Test
    fun theStripKeepsTheChapterTitleOnlyWithoutThePanel() {
        assertEquals("", stripChapterTitle("Chapter I", panelShown = true))
        assertEquals("Chapter I", stripChapterTitle("Chapter I", panelShown = false))
    }

    @Test
    fun theStripDropsAnAudioLineThePlayerAlreadyDraws() {
        assertNull(stripAudioLabel("System voice", "System voice"))
        assertEquals("Sentence 4 of 90", stripAudioLabel("Sentence 4 of 90", "System voice"))
    }

    @Test
    fun aBlankStripLabelShowsNothing() {
        assertNull(stripAudioLabel("", "System voice"))
        assertNull(stripAudioLabel("  ", null))
    }

    // QA-BUG-2451: the dock's scrubber says "Page X of Y in chapter" and the time left; the strip then says neither.
    @Test
    fun theStripLeavesOutThePageAndTimeTheDockShows() {
        assertEquals(StripNumbers("", null), stripNumbers("Page 3 of 10 in chapter", "5 min left", panelShown = true))
        assertEquals(StripNumbers("Page 3 of 10 in chapter", "5 min left"), stripNumbers("Page 3 of 10 in chapter", "5 min left", panelShown = false))
    }

    @Test
    fun webPanelsDockFromSixHundredAndAreSheetsUnderIt() {
        assertFalse(panelsDock(500.dp))
        assertFalse(panelsDock(599.dp))
        assertTrue(panelsDock(600.dp))
    }

    // QA-BUG-2452: the bars take the page's colour (no seam), except on e-ink where the page and the bars are the e-ink surface.
    @Test
    fun theChromeTakesThePageColourExceptOnEink() {
        val page = Color(0xFFF7F1E8)
        val surface = Color(0xFFFFFFFF)
        assertEquals(page, chromeSurface(page, surface, eink = false))
        assertEquals(surface, chromeSurface(page, surface, eink = true))
    }

    // QA-BUG-2455: the bar's title, arrow and status icons follow the bar's own colour, not the app's theme.
    @Test
    fun aLightPageInADarkAppGetsDarkInkAndDarkStatusIcons() {
        val bar = chromeSurface(ReaderThemeUi.LIGHT.renderedPageColor(appDark = true, eink = false), EmberNightColors.surface, eink = false)
        val ink = chromeInk(bar, eink = false)
        assertSame(EmberDayColors, ink.colors)
        assertTrue(ink.darkStatusIcons)
    }

    @Test
    fun aDarkPageInALightAppGetsLightInkAndLightStatusIcons() {
        val bar = chromeSurface(ReaderThemeUi.DARK.renderedPageColor(appDark = false, eink = false), EmberDayColors.surface, eink = false)
        val ink = chromeInk(bar, eink = false)
        assertSame(EmberNightColors, ink.colors)
        assertFalse(ink.darkStatusIcons)
    }

    @Test
    fun aSepiaPageGetsDarkInkInEitherApp() {
        for (appDark in listOf(true, false)) {
            val ink = chromeInk(ReaderThemeUi.SEPIA.renderedPageColor(appDark, eink = false), eink = false)
            assertSame(EmberDayColors, ink.colors)
            assertTrue(ink.darkStatusIcons)
        }
    }

    @Test
    fun einkKeepsItsOwnInkWhateverTheBarColour() {
        val ink = chromeInk(Color.Black, eink = true)
        assertSame(EmberEinkColors, ink.colors)
        assertTrue(ink.darkStatusIcons)
    }
}
