package com.retro99.base.ui.compose

import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

/** Snackbar text and action colours must stay readable on the inverse surface in every mode. */
class InverseSurfaceContrastTest {
    @Test
    fun `inverse text and action keep 4_5 to 1 on the inverse surface in every mode`() {
        EmberMode.entries.forEach { mode ->
            val scheme = emberColorScheme(mode)
            listOf(scheme.inverseOnSurface, scheme.inversePrimary).forEach { fg ->
                val (high, low) = listOf(fg.luminance(), scheme.inverseSurface.luminance()).sortedDescending()
                val ratio = (high + 0.05f) / (low + 0.05f)
                assertTrue(ratio >= 4.5f, "$mode: $ratio")
            }
        }
    }
}
