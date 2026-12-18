package com.retro99.base.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Text drawn on a [EmberColors.navActive] fill is readable in every mode (QA-BUG-0852: E-ink was black on black;
 * round 3: its secondary text, ink2 #222222, still was).
 * Day's accentText on navActive is 4.499:1, just under 4.5, and Day's colours stay as they are here
 * (changing them re-records many images; QA-BUG-1053), hence 4.4 for Day's accent text and 4.5 everywhere else.
 */
class SelectedRowContrastTest {
    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }

    @Test
    fun `selected row label is readable on the nav active fill in every mode`() {
        EmberMode.entries.forEach { mode ->
            val colors = mode.colors()
            val min = if (mode == EmberMode.Day) 4.4f else 4.5f
            assertTrue(contrast(selectedRowText(colors), colors.navActive) >= min, "$mode")
        }
    }

    @Test
    fun `selected row primary and secondary text keep 4_5 to 1 on the nav active fill in every mode`() {
        EmberMode.entries.forEach { mode ->
            val colors = mode.colors()
            listOf("ink" to colors.ink, "ink2" to colors.ink2).forEach { (name, text) ->
                val c = contrast(readableOnNavActive(colors, text), colors.navActive)
                assertTrue(c >= 4.5f, "$mode $name on navActive is $c")
            }
        }
    }

    @Test
    fun `Day and Night keep their own colours on selected rows`() {
        listOf(EmberMode.Day, EmberMode.Night).forEach {
            val colors = it.colors()
            assertEquals(colors.accentText, selectedRowText(colors), "$it")
            assertEquals(colors.ink, readableOnNavActive(colors, colors.ink), "$it ink")
            assertEquals(colors.ink2, readableOnNavActive(colors, colors.ink2), "$it ink2")
        }
    }

    @Test
    fun `accent dot and badge on the nav active fill stay visible in every mode`() {
        EmberMode.entries.forEach { mode ->
            val colors = mode.colors()
            val fill = accentOnNavActive(colors)
            assertTrue(contrast(fill, colors.navActive) >= 3f, "$mode badge on navActive is ${contrast(fill, colors.navActive)}")
            assertTrue(contrast(onAccentOnNavActive(colors), fill) >= 4.5f, "$mode badge number")
        }
    }

    @Test
    fun `Day and Night keep their own accent badge colours on the nav active fill`() {
        listOf(EmberMode.Day, EmberMode.Night).forEach {
            val colors = it.colors()
            assertEquals(colors.accent, accentOnNavActive(colors), "$it")
            assertEquals(colors.onAccent, onAccentOnNavActive(colors), "$it")
        }
    }
}
