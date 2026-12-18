package com.retro99.reader.domain.position

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextBeforePositionTest {
    private val filler = "Plain filler words go on here. "
    private val chapter = "First paragraph begins here.\n" + filler.repeat(120) + "\nThe Darcy line comes mid sentence, and carries on.\n" + filler.repeat(120) + "\nLast words end it."
    private val book = "Earlier chapter text.\n" + chapter + "\nNext chapter."
    private val start = "Earlier chapter text.\n".length
    private val end = start + chapter.length

    @Test
    fun `an image-heavy chapter is located by the words and not by the progression`() {
        // Images fill the first part of the layout: the page reports 0.9 while its text sits near the start.
        val quoteAt = book.indexOf("Plain filler words go on here. Plain")
        val offset = textBeforePosition(book, start, end, ReadingLocator(0.9, quote = "Plain", before = "First paragraph begins here."))
        assertEquals(book.indexOf("Plain", start), offset)
        assertTrue(offset < quoteAt + 10)
    }

    @Test
    fun `a position in the middle of a sentence is the exact start of the words`() {
        val offset = textBeforePosition(book, start, end, ReadingLocator(0.5, quote = "mid sentence", before = "The Darcy line comes "))
        assertEquals(book.indexOf("mid sentence"), offset)
    }

    @Test
    fun `the same lead-in early and late gives the early one even when the estimate is late`() {
        // An image-heavy chapter: the estimate (0.97) is far past where the reader is.
        val twice = "Intro.\nWe saw Darcy. " + filler.repeat(40) + "\nWe saw Darcy. " + filler.repeat(40)
        val first = twice.indexOf("Darcy")
        assertEquals(first, textBeforePosition(twice, 0, twice.length, ReadingLocator(0.97, quote = "Darcy", before = "We saw ")))
    }

    @Test
    fun `when every match is after the estimate the earliest of them is chosen`() {
        val twice = "Intro.\n" + filler.repeat(40) + "\nWe saw Darcy. " + filler.repeat(10) + "\nWe saw Darcy. " + filler.repeat(10)
        val first = twice.indexOf("Darcy")
        assertEquals(first, textBeforePosition(twice, 0, twice.length, ReadingLocator(0.0, quote = "Darcy", before = "We saw ")))
    }

    @Test
    fun `the earliest of three matches is chosen`() {
        val three = "We saw Darcy. " + filler.repeat(20) + "\nWe saw Darcy. " + filler.repeat(20) + "\nWe saw Darcy. " + filler.repeat(20)
        val first = three.indexOf("Darcy")
        assertEquals(first, textBeforePosition(three, 0, three.length, ReadingLocator(0.6, quote = "Darcy", before = "We saw ")))
    }

    @Test
    fun `a no-break space and curly apostrophes match plain ones`() {
        val text = "Intro.\nIt was Darcy's line mid\u00a0sentence here. " + filler.repeat(20)
        val at = text.indexOf("mid")
        assertEquals(at, textBeforePosition(text, 0, text.length, ReadingLocator(0.5, quote = "mid sentence", before = "It was Darcy\u2019s line ")))
    }

    @Test
    fun `the first page of a chapter is its start`() {
        assertEquals(start, textBeforePosition(book, start, end, ReadingLocator(null)))
        assertEquals(start, textBeforePosition(book, start, end, ReadingLocator(0.0)))
        assertEquals(start, textBeforePosition(book, start, end, ReadingLocator(0.01)))
    }

    @Test
    fun `without the words the bound is the chapter start whatever the progression says`() {
        for (progression in listOf(0.0, 0.5, 0.8, 1.0)) assertEquals(start, textBeforePosition(book, start, end, ReadingLocator(progression)), "progression $progression")
        assertEquals(start, textBeforePosition(book, start, end, ReadingLocator(0.5, quote = "absent words", before = "nothing like it ")))
        assertEquals(start, textBeforePosition(book, start, end, ReadingLocator(0.5, quote = "Plain", before = "")))
    }

    @Test
    fun `an 80 percent image chapter with the reader at the start of its text never passes that start`() {
        val text = "A".repeat(0) + "Opening words of the chapter. ".repeat(3) + "x".repeat(9_910)
        assertEquals(10_000, text.length)
        assertEquals(0, textBeforePosition(text, 0, text.length, ReadingLocator(0.8)))
    }

    @Test
    fun `words in another chapter do not count`() {
        val other = "The Darcy line comes later.\n" + filler.repeat(10)
        val text = other + chapter
        val offset = textBeforePosition(text, other.length, text.length, ReadingLocator(0.0, quote = "Darcy", before = "The "))
        assertTrue(offset >= other.length)
    }
}
