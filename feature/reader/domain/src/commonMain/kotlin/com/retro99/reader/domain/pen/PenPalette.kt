package com.retro99.reader.domain.pen

/**
 * The pen's inks: black, then the four highlight hues (amber, rose, sage, sky) at their line
 * strength, as ARGB. Strokes store the colour itself, so a later palette change leaves old ink alone.
 */
object PenPalette {
    val inks: List<Long> = listOf(0xFF2A2622, 0xFFB98A1E, 0xFFB5564C, 0xFF5E8A45, 0xFF4A7BA8)
    const val DEFAULT_INDEX = 0
}
