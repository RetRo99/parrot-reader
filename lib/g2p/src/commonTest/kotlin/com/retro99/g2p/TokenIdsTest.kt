package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The same text gives the same token ids on every platform: ids-us.txt was recorded on the
 * Android host and is checked on the iPhone simulator too. The text runs every source,
 * the model included (Pemberley's neighbours Brobdingnag and Quetzalcoatl).
 */
class TokenIdsTest {
    @Test
    fun sameIdsOnEveryPlatform() {
        val expected = TestData.fixture("ids-us.txt").lines().filter { it.isNotBlank() }
        val actual = TEXT.map { TestData.tokens.ids(TestData.us.phonemize(it)).joinToString(" ") }
        actual.forEach { println(it) }
        assertEquals(expected, actual)
    }

    @Test
    fun tokensTable() {
        assertEquals(listOf(16), TestData.tokens.ids(" ").toList())
        assertEquals(listOf(4, 55, 156, 57), TestData.tokens.ids(".mˈo").toList())
        assertEquals(emptyList(), TestData.tokens.ids("❓").toList())
    }

    private companion object {
        val TEXT = listOf(
            "It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.",
            "\"My dear Mr. Bennet,\" said his lady to him one day, \"have you heard that Netherfield Park is let at last?\"",
            "In 1811, she paid $5.50 for the 21st edition of Chapter XII.",
            "The travellers from Brobdingnag met Quetzalcoatl at Pemberley's gate—naïvely, of course!",
            "They read; they used to read... I'll read it, won't you?",
        )
    }
}
