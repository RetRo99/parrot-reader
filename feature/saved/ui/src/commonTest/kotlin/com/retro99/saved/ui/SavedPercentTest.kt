package com.retro99.saved.ui

import com.retro99.books.domain.BookLength
import kotlin.test.Test
import kotlin.test.assertEquals

class SavedPercentTest {
    @Test
    fun savedWordUsesReadiumPositionWithoutChangingItsStoredFraction() {
        val entries = listOf("before.xhtml" to 15L * 1024, "ch3.xhtml" to 5L * 1024, "after.xhtml" to 63L * 1024)
        val word = 0.18887051802081725
        val displayed = savedReadiumProgression("ch3.xhtml", 0.13525059914556634, word, entries)
        assertEquals(16.0 / 83, displayed)
        assertEquals(15.0 / 83, savedReadiumProgression("ch3.xhtml", 0.0, word, entries))
        assertEquals(19.0 / 83, savedReadiumProgression("ch3.xhtml", 1.0, word, entries))
        assertEquals(21, savedPercent(displayed, BookLength(words = 29568, backMatterWords = 2907)))
        assertEquals(word, savedReadiumProgression("missing.xhtml", 0.135, word, entries))
        assertEquals(word, savedReadiumProgression("ch3.xhtml", null, word, entries))
        assertEquals(word, savedReadiumProgression("ch3.xhtml", Double.NaN, word, entries))
        assertEquals(word, savedReadiumProgression("ch3.xhtml", 0.135, word, null))
        assertEquals(null, savedReadiumProgression("ch3.xhtml", 0.135, null, entries))
        assertEquals(word, savedReadiumProgression("ch3.xhtml", 0.135, word, listOf("ch3.xhtml" to 5000)))
        assertEquals(entries, savedPositionEntries(entries.map { it.first }, listOf(0.0, 15.0 / 83, 20.0 / 83), 83))
        assertEquals(null, savedPositionEntries(listOf("ch3.xhtml"), emptyList(), 83))
    }

    @Test
    fun savedPositionUsesTheSameStoryPercentageAsTheReader() {
        val length = BookLength(words = 1000, backMatterWords = 100)
        assertEquals(20, savedPercent(0.18, length))
        assertEquals(18, savedPercent(0.18, null))
        assertEquals(100, savedPercent(0.95, length))
    }
}
