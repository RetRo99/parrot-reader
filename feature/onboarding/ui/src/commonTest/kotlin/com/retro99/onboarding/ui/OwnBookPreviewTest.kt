package com.retro99.onboarding.ui

import com.retro99.books.domain.BookExcerpt
import kotlin.test.Test
import kotlin.test.assertEquals

/** The own-book card's pure parts (QA-BUG-2877): the initial tile's letter and how a read excerpt becomes the card's text block. */
class OwnBookPreviewTest {
    @Test
    fun `the tile letter is the first letter of the first significant word`() {
        assertEquals("M", coverInitial("The Meditations"))
        assertEquals("S", coverInitial("A Scandal in Bohemia"))
        assertEquals("E", coverInitial("An Essay on Man"))
        assertEquals("F", coverInitial("  frankenstein"))
        assertEquals("M", coverInitial("the meditations"))
    }

    @Test
    fun `a title that is only an article keeps its letter`() {
        assertEquals("A", coverInitial("A"))
        assertEquals("T", coverInitial("The"))
    }

    @Test
    fun `lines become the text block with their section and a scan becomes unavailable`() {
        assertEquals(PreviewText.Lines("The First Book", "Of my grandfather."), previewTextOf(BookExcerpt.Lines("The First Book", "Of my grandfather.")))
        assertEquals(PreviewText.Unavailable, previewTextOf(BookExcerpt.NoText))
        assertEquals(PreviewText.None, previewTextOf(null))
    }
}
