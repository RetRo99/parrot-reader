package com.retro99.reader.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberEinkColors
import com.retro99.base.ui.compose.EmberNightColors
import com.retro99.reader.ui.model.ReaderThemeUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Read aloud report P1 #1 and #3, P2 chapter label, P3 pill: the overlay's listening rules. */
class ListenOverlayRulesTest {
    @Test fun theSheetOpenMeansNoOtherPlayerOnAnyPlatformOrWidth() {
        for (web in listOf(true, false)) for (panel in listOf(true, false)) {
            assertEquals(ListenPlayer.NONE, listenPlayer(isListening = true, sheetOpen = true, web = web, panelShown = panel))
        }
    }

    @Test fun withTheSheetClosedTheShownPanelsCardIsTheOnlyPlayer() {
        assertEquals(ListenPlayer.CARD, listenPlayer(isListening = true, sheetOpen = false, web = true, panelShown = true))
        assertEquals(ListenPlayer.CARD, listenPlayer(isListening = true, sheetOpen = false, web = false, panelShown = true))
    }

    @Test fun withThePanelAwayTheWebHasItsBarAndTheAppsItsMiniPlayer() {
        assertEquals(ListenPlayer.BAR, listenPlayer(isListening = true, sheetOpen = false, web = true, panelShown = false))
        assertEquals(ListenPlayer.MINI, listenPlayer(isListening = true, sheetOpen = false, web = false, panelShown = false))
    }

    @Test fun notListeningNoPlayer() {
        assertEquals(ListenPlayer.NONE, listenPlayer(isListening = false, sheetOpen = false, web = true, panelShown = false))
    }

    @Test fun theBarsSurfaceFollowsThePageTheme() {
        assertSame(EmberDayColors, listenBarColors(ReaderThemeUi.LIGHT, appDark = true, isEink = false))
        assertSame(EmberDayColors, listenBarColors(ReaderThemeUi.SEPIA, appDark = true, isEink = false))
        assertSame(EmberNightColors, listenBarColors(ReaderThemeUi.DARK, appDark = false, isEink = false))
        // "Match app" follows the app's theme, as the page itself does on the web.
        assertSame(EmberNightColors, listenBarColors(ReaderThemeUi.SYSTEM, appDark = true, isEink = false))
        assertSame(EmberDayColors, listenBarColors(ReaderThemeUi.SYSTEM, appDark = false, isEink = false))
        assertSame(EmberEinkColors, listenBarColors(ReaderThemeUi.DARK, appDark = true, isEink = true))
    }

    @Test fun theBarsTextAndIconsReach4point5To1OnItsSurface() {
        for (theme in ReaderThemeUi.entries) for (appDark in listOf(true, false)) {
            val c = listenBarColors(theme, appDark, isEink = false)
            listOf("ink" to c.ink, "ink2" to c.ink2, "accent" to c.accent).forEach { (name, ink) ->
                val ratio = contrast(ink, c.surface)
                assertTrue(ratio >= 4.5, "$theme appDark=$appDark: $name on surface $ratio:1")
            }
            val play = contrast(c.onAccent, c.accent)
            assertTrue(play >= 4.5, "$theme appDark=$appDark: play icon on accent $play:1")
        }
    }

    @Test fun chapterLabelIsTheContentsTitle() {
        assertEquals("Chapter 1. Arrival", listenChapterLabel("Chapter 1. Arrival", "Arrival", "A Book"))
    }

    @Test fun chapterLabelFallsBackToThePositionsTitle() {
        assertEquals("Arrival", listenChapterLabel(null, "Arrival", "A Book"))
    }

    @Test fun chapterLabelIsNeverAFileName() {
        assertEquals("Arrival", listenChapterLabel("ch1.xhtml", "Arrival", "A Book"))
        assertEquals("Narrated Book", listenChapterLabel("ch1.xhtml", "Text/ch1.html", "Narrated Book"))
        assertEquals("Narrated Book", listenChapterLabel(null, null, "Narrated Book"))
    }

    private fun contrast(a: Color, b: Color): Double {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return ((light + 0.05) / (dark + 0.05)).let { kotlin.math.round(it * 100) / 100 }
    }
}
