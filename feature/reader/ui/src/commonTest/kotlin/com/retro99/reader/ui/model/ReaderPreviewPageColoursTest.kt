package com.retro99.reader.ui.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// QA-BUG-0146: the iPhone Display preview painted the app's colours, so Sepia stayed dark.
class ReaderPreviewPageColoursTest {
    private fun contrast(a: Color, b: Color): Float {
        val hi = maxOf(a.luminance(), b.luminance())
        val lo = minOf(a.luminance(), b.luminance())
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun theSamplePageFollowsTheChosenThemeNotTheApp() {
        for (appDark in listOf(true, false)) {
            assertEquals(Color(0xFFFAF4E8), ReaderThemeUi.SEPIA.previewPage(appDark).background)
            assertEquals(Color(0xFFFFFFFF), ReaderThemeUi.LIGHT.previewPage(appDark).background)
            assertEquals(Color(0xFF000000), ReaderThemeUi.DARK.previewPage(appDark).background)
        }
        assertEquals(Color(0xFF16110D), ReaderThemeUi.SYSTEM.previewPage(appDark = true).background)
        assertEquals(Color(0xFFF7F1E8), ReaderThemeUi.SYSTEM.previewPage(appDark = false).background)
    }

    @Test
    fun theSampleTextIsReadableOnEveryPage() {
        for (theme in ReaderThemeUi.entries) for (appDark in listOf(true, false)) {
            val page = theme.previewPage(appDark)
            assertTrue(contrast(page.text, page.background) >= 7f, "$theme appDark=$appDark")
        }
    }
}
