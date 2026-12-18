package com.retro99.saved.ui

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.colors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StylePillOutlineTest {
    @Test
    fun `a selected style pill outline stays visible on the nav active fill in every mode`() {
        EmberMode.entries.forEach { mode ->
            val colors = mode.colors()
            val outline = stylePillOutline(colors, selected = true)
            val a = outline.compositeOver(colors.navActive).luminance() + 0.05f
            val b = colors.navActive.luminance() + 0.05f
            assertTrue(maxOf(a, b) / minOf(a, b) >= 3f, "$mode outline on navActive")
        }
    }

    @Test
    fun `an unselected style pill keeps the chip border`() {
        val colors = EmberMode.Day.colors()
        assertEquals(colors.chipBorder, stylePillOutline(colors, selected = false))
    }
}
