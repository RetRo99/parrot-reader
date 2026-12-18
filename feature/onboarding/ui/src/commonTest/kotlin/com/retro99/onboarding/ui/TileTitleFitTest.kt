package com.retro99.onboarding.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-2659: "Frankenstein" showed as "Frankenstei" and "n" in a narrow book tile; the title now shrinks until no line starts inside a word. */
class TileTitleFitTest {
    @Test
    fun aLineThatStartsInsideAWordIsABreakInsideTheWord() {
        // "Frankenstei" / "n": the second line starts at index 11, after the letter i.
        assertTrue(breaksMidWord("Frankenstein", listOf(0, 11)))
    }

    @Test
    fun breaksAtSpacesAndHyphensAreFine() {
        assertFalse(breaksMidWord("Pride and Prejudice", listOf(0, 10)))
        assertFalse(breaksMidWord("Moby-Dick", listOf(0, 5)))
        assertFalse(breaksMidWord("Frankenstein", listOf(0)))
    }

    @Test
    fun theTitleShrinksOnePointAtATimeAndStopsAtTheFloor() {
        assertEquals(14f, shrunkTitleSize(15f))
        assertEquals(11f, shrunkTitleSize(12f))
        assertNull(shrunkTitleSize(11f))
    }

    @Test
    fun theEinkFloorIs13NotBelow() {
        assertEquals(13f, shrunkTitleSize(14f, floor = 13f))
        assertNull(shrunkTitleSize(13f, floor = 13f))
    }
}
