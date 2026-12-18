package com.retro99.reader.ui.navigator

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberNightColors
import org.readium.r2.navigator.Decoration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Readium draws a decoration over the text, so a filled box in the accent hid the word it found
 * (04-reader.md P2). Hits are underlined; the selected one's word gets its colours from the page
 * script (SearchAnchorResolver: accent behind, onAccent text), which must read at 4.5:1.
 */
class SearchHitStyleTest {

    private val accent = 0xFFD98A4E.toInt()
    private val soft = 0xFF3A2615.toInt()

    @Test
    fun `the selected hit is underlined, not covered`() =
        assertEquals(Decoration.Style.Underline(tint = accent), searchHitStyle(selected = true, accent, soft, eink = false))

    @Test
    fun `the other hits are underlined in the accent`() =
        assertEquals(Decoration.Style.Underline(tint = accent), searchHitStyle(selected = false, accent, soft, eink = false))

    @Test
    fun `e-ink keeps black underlines`() {
        assertEquals(Decoration.Style.Underline(tint = android.graphics.Color.BLACK), searchHitStyle(selected = true, accent, soft, eink = true))
        assertEquals(Decoration.Style.Underline(tint = android.graphics.Color.BLACK), searchHitStyle(selected = false, accent, soft, eink = true))
    }

    @Test
    fun `the selected word reads at 4_5 to 1 in the day and night colours`() {
        for (colors in listOf(EmberDayColors, EmberNightColors)) {
            val ratio = contrast(colors.onAccent, colors.accent)
            assertTrue(ratio >= 4.5, "onAccent on accent is $ratio")
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        val (light, dark) = listOf(a.luminance() + 0.05, b.luminance() + 0.05).sortedDescending()
        return (light / dark).toDouble()
    }
}
