package com.retro99.base.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The one sheet frame: 28dp top corners, 24dp sides, a scrim that shows in Day (QA-BUG-2321, 2332, 2426). */
class SheetFrameTest {
    @Test
    fun `sheet corners are 28dp and sides 24dp`() {
        assertEquals(28.dp, SHEET_TOP_RADIUS)
        assertEquals(24.dp, SHEET_SIDE_PADDING)
    }

    @Test
    fun `a day sheet stands out from the page behind it`() {
        val colors = EmberDayColors
        val dimmedPage = emberSheetScrim(colors).compositeOver(colors.bg)
        assertTrue(contrast(colors.surface, dimmedPage) >= 3f, "white sheet over dimmed page: ${contrast(colors.surface, dimmedPage)}")
    }

    @Test
    fun `the night scrim stays the dark nav at 62 percent`() {
        assertEquals(EmberNightColors.nav.copy(alpha = 0.62f), emberSheetScrim(EmberNightColors))
    }

    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }
}
