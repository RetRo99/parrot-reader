package com.retro99.reader.ui.bridge

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.retro99.reader.ui.model.ReaderThemeUi
import com.retro99.reader.ui.model.renderedPageColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The web page's links follow the reader theme, never the browser's blue (04-reader.md P1 #7:
// 2.16:1 on the Dark page), and every theme's link reads at 4.5:1 or more on its page.
class WebPageColoursTest {
    private fun color(hex: String) = Color(0xFF000000 or hex.removePrefix("#").toLong(16))

    private fun contrast(a: String, b: String): Double {
        val (light, dark) = listOf(color(a).luminance(), color(b).luminance()).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }

    @Test
    fun everyThemesLinkReachesFourAndAHalfToOneOnItsPage() {
        for ((theme, appIsDark) in listOf("LIGHT" to false, "SEPIA" to false, "DARK" to false, "SYSTEM" to false, "SYSTEM" to true)) {
            val page = webPageColours(theme, appIsDark)
            val ratio = contrast(page.link, page.background)
            println("$theme appIsDark=$appIsDark link ${page.link} on ${page.background}: ${(ratio * 100).toInt() / 100.0}:1")
            assertTrue(ratio >= 4.5, "$theme: ${page.link} on ${page.background} is $ratio:1")
        }
    }

    @Test
    fun linksAreEmbersAccentTextOfThePagesLightness() {
        assertEquals("#9A4D1A", webPageColours("LIGHT", appIsDark = true).link)
        assertEquals("#9A4D1A", webPageColours("SEPIA", appIsDark = true).link)
        assertEquals("#E59A5F", webPageColours("DARK", appIsDark = false).link)
        assertEquals("#E59A5F", webPageColours("SYSTEM", appIsDark = true).link)
    }

    @Test
    fun thePageAndTextColoursAreUnchanged() {
        assertEquals("#FFFFFF" to "#1A1A1A", webPageColours("LIGHT", false).let { it.background to it.text })
        assertEquals("#F4ECD8" to "#3B2F20", webPageColours("SEPIA", false).let { it.background to it.text })
        assertEquals("#17120E" to "#E8DFD0", webPageColours("DARK", false).let { it.background to it.text })
    }

    @Test
    fun theColourAroundThePageIsThePageTheReaderDraws() {
        // The margins above and below the page view are painted with renderedPageColor (I1).
        assertEquals(color("#17120E"), ReaderThemeUi.DARK.renderedPageColor(appDark = false, web = true))
        assertEquals(color("#F4ECD8"), ReaderThemeUi.SEPIA.renderedPageColor(appDark = false, web = true))
        assertEquals(color("#17120E"), ReaderThemeUi.SYSTEM.renderedPageColor(appDark = true, web = true))
        assertEquals(color("#FFFFFF"), ReaderThemeUi.SYSTEM.renderedPageColor(appDark = false, web = true))
        // The phones: Readium's pages, and Match app is the app's own background (Night warm brown, Day cream; QA-BUG-2293).
        assertEquals(color("#16110D"), ReaderThemeUi.SYSTEM.renderedPageColor(appDark = true, web = false))
        assertEquals(color("#F7F1E8"), ReaderThemeUi.SYSTEM.renderedPageColor(appDark = false, web = false))
        assertEquals(color("#000000"), ReaderThemeUi.DARK.renderedPageColor(appDark = false, web = false))
        assertEquals(color("#FAF4E8"), ReaderThemeUi.SEPIA.renderedPageColor(appDark = true, web = false))
    }
}
