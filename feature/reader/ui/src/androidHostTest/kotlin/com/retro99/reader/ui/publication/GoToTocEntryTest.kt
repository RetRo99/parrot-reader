package com.retro99.reader.ui.publication

import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.TocPlace
import com.retro99.reader.ui.navigator.BookController
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test

/** QA-BUG-2664: a found chapter is gone to by its title's words, from the read-aloud and sync paths too. */
class GoToTocEntryTest {
    private val found = TocItemUiModel(
        "text/a.html#parrot-toc-p-3", "Part One", place = TocPlace(0.4, "before ", "PART ONE", " after"),
    )
    private val own = TocItemUiModel("text/b.html", "Chapter Two")

    @Test
    fun `a found chapter goes to its title words and not to the file top`() {
        val book = mockk<BookController>(relaxed = true)
        book.goToTocEntry(listOf(own, found), found.href)
        verify(exactly = 1) { book.goToSearchResult(match { it.match == "PART ONE" && it.href == "text/a.html" }) }
        verify(exactly = 0) { book.goToChapter(any()) }
    }

    @Test
    fun `an own entry or a file not in the list goes by href`() {
        val book = mockk<BookController>(relaxed = true)
        book.goToTocEntry(listOf(own, found), own.href)
        book.goToTocEntry(listOf(own, found), "text/c.html")
        verify(exactly = 1) { book.goToChapter("text/b.html") }
        verify(exactly = 1) { book.goToChapter("text/c.html") }
        verify(exactly = 0) { book.goToSearchResult(any()) }
    }
}
