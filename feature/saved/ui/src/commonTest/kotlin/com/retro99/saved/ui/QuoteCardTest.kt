package com.retro99.saved.ui

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuoteCardTest {

    @Test
    fun `a quote up to 400 characters stays whole - with its spacing tidied`() {
        assertEquals("I declare after all there is no enjoyment like reading!", quoteCardText("  I declare after all\n there is no  enjoyment like reading! "))
        val exactly = "a".repeat(QUOTE_CARD_CUT)
        assertEquals(exactly, quoteCardText(exactly))
    }

    @Test
    fun `a longer quote is cut at a word and ends with an ellipsis`() {
        val quote = "word ".repeat(100) // 500 characters
        val card = quoteCardText(quote)
        assertTrue(card.endsWith("word…"), card)
        assertTrue(card.length <= QUOTE_CARD_CUT + 1, "${card.length}")
        // Punctuation before the cut is dropped, not left before the ellipsis.
        assertEquals("${"x".repeat(398)}…", quoteCardText("${"x".repeat(398)}, ${"y".repeat(50)}"))
        // One unbroken run is cut at the limit.
        assertEquals("${"z".repeat(QUOTE_CARD_CUT)}…", quoteCardText("z".repeat(450)))
    }

    @Test
    fun `quotes over 140 characters use the smaller type`() {
        assertFalse(isLongQuote("a".repeat(140)))
        assertTrue(isLongQuote("a".repeat(141)))
    }

    @Test
    fun `the file is named after the book and is a png`() {
        assertEquals("Pride and Prejudice quote.png", quoteCardFileName("Pride and Prejudice quote"))
        assertEquals("AC DC quote.png", quoteCardFileName("AC/DC: quote"))
        assertEquals("quote.png", quoteCardFileName(" / "))
    }

    @Test
    fun `the shared text carries the quote - author and title`() {
        assertEquals("“It is a truth.” — Jane Austen, Pride and Prejudice", quoteCardShareText(" It is a truth. ", "Jane Austen", "Pride and Prejudice"))
        assertEquals("“It is a truth.” — Pride and Prejudice", quoteCardShareText("It is a truth.", " ", "Pride and Prejudice"))
    }

    @Test
    fun `the card style starts at Paper and then is the one last chosen`() {
        val preferences = InMemoryPreferences()
        assertEquals(QuoteCardStyle.Paper, preferences.lastQuoteCardStyle())
        preferences.rememberQuoteCardStyle(QuoteCardStyle.Ember)
        assertEquals(QuoteCardStyle.Ember, preferences.lastQuoteCardStyle())
        preferences.putString(PreferencesKey.QuoteCardStyle, "Neon")
        assertEquals(QuoteCardStyle.Paper, preferences.lastQuoteCardStyle())
    }
}
