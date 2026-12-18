package com.retro99.base.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

/** The player's text over its scrim over any part of the blurred cover, whatever the cover's colour. */
class BackdropContrastTest {
    @Test
    fun `night text keeps 4_5 to 1 over any cover - a white one included`() = assertWorstContrast(light = false)

    @Test
    fun `day text keeps 4_5 to 1 over any cover - a black one included`() = assertWorstContrast(light = true)

    private fun assertWorstContrast(light: Boolean) {
        val greys = (0..20).map { step -> Color(step / 20f, step / 20f, step / 20f) }
        greys.forEach { seed ->
            val scheme = backdropColorScheme(seed, light)
            greys.forEach { under ->
                val background = scheme.surface.copy(alpha = BackdropScrimAlpha).compositeOver(under)
                listOf(scheme.onSurface, scheme.onSurfaceVariant).forEach { text ->
                    val ratio = contrast(text.compositeOver(background), background)
                    assertTrue(ratio >= 4.5f, "light=$light seed=${seed.red} under=${under.red}: $ratio")
                }
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }
}
