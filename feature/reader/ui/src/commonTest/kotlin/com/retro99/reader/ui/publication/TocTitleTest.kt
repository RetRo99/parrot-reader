package com.retro99.reader.ui.publication

import kotlin.test.Test
import kotlin.test.assertEquals

class TocTitleTest {
    @Test
    fun `a heading word run into its number gets its space back`() {
        assertEquals("“On the Stairs.” CHAPTER XXVII.", tocTitle("“On the Stairs.” CHAPTERXXVII."))
        assertEquals("“At the door.” CHAPTER XXVIII.", tocTitle("“At the door.” CHAPTERXXVIII."))
        assertEquals("Chapter 12", tocTitle("Chapter12"))
        assertEquals("BOOK II: The Return", tocTitle("BOOKII: The Return"))
    }

    @Test
    fun `titles that are only words stay as the book wrote them`() {
        listOf(
            "CHAPTER XXXVII.", "PARTIAL ECLIPSE", "Bookkeeping", "Partly Cloudy", "Chapters",
            "CHAPTERHOUSE", "The Book Thief", "Notebook1",
        ).forEach { title -> assertEquals(title, tocTitle(title)) }
    }
}
