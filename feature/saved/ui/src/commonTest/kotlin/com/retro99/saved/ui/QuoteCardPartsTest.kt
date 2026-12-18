package com.retro99.saved.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/** A selection that runs across chapters is one quote. */
class QuoteCardPartsTest {

    @Test
    fun `parts from two chapters are joined by one space`() {
        assertEquals("It ends here. And it begins there.", joinQuoteParts(listOf("It ends here.", "And it begins there.")))
    }

    @Test
    fun `lines inside a part are folded and blank parts are dropped`() {
        assertEquals("one two three", joinQuoteParts(listOf("  one\n two ", "", "   ", "\tthree\n")))
    }

    @Test
    fun `one part and no parts`() {
        assertEquals("only", joinQuoteParts(listOf("only")))
        assertEquals("", joinQuoteParts(emptyList()))
    }

    @Test
    fun `the joined text is what the card shows and counts`() {
        assertEquals("a b", quoteCardText(joinQuoteParts(listOf("a", "b"))))
    }
}
