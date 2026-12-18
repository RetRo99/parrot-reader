package com.retro99.saved.ui.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AttributionTextTest {
    @Test fun `rule lines and line numbers go and wrapped lines join`() {
        val raw = "Intro line one\nand line two.\n\n=============\n\nWordNet License\n\n=====\n  1 This software is\n  2 provided to you.\n"
        assertEquals(listOf("Intro line one and line two.", "WordNet License", "This software is provided to you."), licenceParagraphs(raw))
    }

    @Test fun `no paragraph is a row of rule characters`() {
        val raw = "a\n=======================================================================\nb\n----\nc"
        assertTrue(licenceParagraphs(raw).none { p -> p.all { it in "=-" } })
        assertEquals(listOf("a", "b", "c"), licenceParagraphs(raw))
    }
}
