package com.retro99.base

import kotlin.test.Test
import kotlin.test.assertEquals

class BundledReaderFontsTest {

    /** The families are stored and synced as font_family, the ids name the settings chips: both stay as they were. */
    @Test
    fun theFamiliesAndIdsAreUnchanged() {
        assertEquals(
            listOf(
                "droid_sans" to "Droid Sans",
                "atkinson_hyperlegible" to "Atkinson Hyperlegible",
                "literata" to "Literata",
                "merriweather" to "Merriweather",
                "source_serif_4" to "Source Serif 4",
                "noto_sans" to "Noto Sans",
                "noto_serif" to "Noto Serif",
            ),
            bundledReaderFonts.map { it.id to it.cssFamily },
        )
    }
}
