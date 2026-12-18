package com.retro99.reader.domain.align

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MatchShareTest {
    private val book = ("it was a bright cold day in april and the clocks were striking thirteen winston smith slipped quickly through the glass doors " +
        "of victory mansions though not quickly enough to prevent a swirl of gritty dust from entering along with him the hallway smelt of boiled cabbage " +
        "and old rag mats at one end of it a coloured poster too large for indoor display had been tacked to the wall").split(' ')

    private fun heard(words: List<String>) = words.mapIndexed { i, w -> HeardWord(w, i * 400L) }

    @Test
    fun `the same book read aloud shares almost everything`() {
        assertTrue(matchShare(book, heard(listOf("this", "is", "a", "librivox", "recording") + book)) > 0.8f)
    }

    @Test
    fun `a different book that only shares common words shares almost nothing`() {
        val other = ("the sun was a hot copper coin over the sea and the boats were drifting slowly in the harbour while the old fisherman mended a net " +
            "and the children ran along the quay with a kite that had been made from the pages of a ledger and the wind took it").split(' ')
        assertTrue(matchShare(book, heard(other)) < MIN_MATCH_SHARE)
    }

    @Test
    fun `nothing heard or an empty book is zero`() {
        assertEquals(0f, matchShare(book, emptyList()))
        assertEquals(0f, matchShare(emptyList(), heard(book)))
    }

    @Test
    fun `a narrator who skips a paragraph still matches`() {
        val skipped = book.take(30) + book.drop(60)
        assertTrue(matchShare(book, heard(skipped)) > MIN_MATCH_SHARE)
    }
}
