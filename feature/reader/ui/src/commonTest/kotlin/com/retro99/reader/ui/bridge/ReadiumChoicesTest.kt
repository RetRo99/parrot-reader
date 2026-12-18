package com.retro99.reader.ui.bridge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadiumChoicesTest {
    @Test
    fun theBooksOwnFontAndWeightAreGivenAsNothing() {
        assertNull(ReadiumChoices.fontFamily("default"))
        assertEquals("Literata", ReadiumChoices.fontFamily("Literata"))
        assertNull(ReadiumChoices.fontWeight(1.0))
        assertEquals(1.5, ReadiumChoices.fontWeight(1.5))
    }

    @Test
    fun sideMarginsAreAFactorOfSixteenWithinZeroAndFour() {
        assertEquals(1.0, ReadiumChoices.pageMargins(16))
        assertEquals(0.5, ReadiumChoices.pageMargins(8))
        assertEquals(0.0, ReadiumChoices.pageMargins(-4))
        assertEquals(4.0, ReadiumChoices.pageMargins(100))
    }

    @Test
    fun theWebSetsEndAndCentreItselfSoARightToLeftBookEndsOnTheLeft() {
        assertEquals("start" to null, ReadiumChoices.webTextAlign("START"))
        assertEquals("justify" to null, ReadiumChoices.webTextAlign("JUSTIFY"))
        assertEquals("start" to "center", ReadiumChoices.webTextAlign("CENTER"))
        // Not "right": that is the start of a right-to-left line.
        assertEquals("start" to "end", ReadiumChoices.webTextAlign("END"))
    }
}
