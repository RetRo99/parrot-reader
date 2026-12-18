package com.retro99.settings.ui

import androidx.compose.ui.graphics.Color

/** Hue (0..360), saturation and value (0..1) of [color]; the colour picker library keeps its own private. */
internal fun hsvOf(color: Color): Triple<Float, Float, Float> {
    val max = maxOf(color.red, color.green, color.blue)
    val delta = max - minOf(color.red, color.green, color.blue)
    val hue = when {
        delta == 0f -> 0f
        max == color.red -> 60f * (((color.green - color.blue) / delta).mod(6f))
        max == color.green -> 60f * ((color.blue - color.red) / delta + 2f)
        else -> 60f * ((color.red - color.green) / delta + 4f)
    }
    return Triple(hue, if (max == 0f) 0f else delta / max, max)
}
