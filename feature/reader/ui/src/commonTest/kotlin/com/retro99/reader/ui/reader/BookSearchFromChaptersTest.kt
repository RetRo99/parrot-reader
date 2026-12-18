package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class BookSearchFromChaptersTest {
    @Test
    fun `the Chapters search row opens Search then runs the typed query`() {
        assertEquals(
            listOf(ReaderIntent.SelectBookTab(BookTab.SEARCH), ReaderIntent.SearchBook("hill", submitOnly = true), ReaderIntent.SubmitBookSearch),
            bookSearchIntents("hill"),
        )
    }
}
