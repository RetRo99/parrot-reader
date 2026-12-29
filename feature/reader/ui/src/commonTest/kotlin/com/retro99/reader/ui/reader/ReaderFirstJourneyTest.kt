package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubPageList
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.server.api.TextAnchor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReaderFirstJourneyTest {
    private val toc = listOf(
        TocItemUiModel("text/title.xhtml", "Title page"),
        TocItemUiModel("text/one.xhtml#chapter", "Chapter I"),
        TocItemUiModel("text/two.xhtml", "Chapter II"),
    )
    private val pages = EpubPageList(listOf("text/title.xhtml", "text/one.xhtml", "text/two.xhtml"), emptyList())

    @Test
    fun `publisher body landmark wins and keeps its fragment`() {
        assertEquals(
            "text/one.xhtml#opening",
            epubFirstReadingPosition(pages.copy(bodyStartHref = "text/one.xhtml#opening"), toc)?.href,
        )
    }

    @Test
    fun `missing or invalid landmark can use the first named chapter`() {
        assertEquals("text/one.xhtml#chapter", epubFirstReadingPosition(pages, toc)?.href)
        assertEquals(
            "text/one.xhtml#chapter",
            epubFirstReadingPosition(pages.copy(bodyStartHref = "publisher.xhtml"), toc)?.href,
        )
    }

    @Test
    fun `fixed layouts and unrecognized chapter titles preserve spine opening`() {
        assertNull(epubFirstReadingPosition(pages.copy(fixedLayout = true), toc))
        assertNull(epubFirstReadingPosition(pages, toc.filter { it.title != "Chapter I" }))
    }

    @Test
    fun `counts require a whole resource with boundaries matching the spine`() {
        val chapters = listOf(TocItemUiModel("one.xhtml", "One"), TocItemUiModel("two.xhtml", "Two"))
        val spine = listOf("title.xhtml", "one.xhtml", "two.xhtml")
        assertTrue(hasVerifiedChapterPages("one.xhtml", chapters, spine))
        assertTrue(hasVerifiedChapterPages("two.xhtml", chapters, spine))

        val anchoredStart = listOf(chapters[0].copy(href = "one.xhtml#start"), chapters[1])
        val anchoredEnd = listOf(chapters[0], chapters[1].copy(href = "two.xhtml#start"))
        assertFalse(hasVerifiedChapterPages("one.xhtml", anchoredStart, spine))
        assertFalse(hasVerifiedChapterPages("one.xhtml", anchoredEnd, spine))
        assertFalse(hasVerifiedChapterPages("one.xhtml", chapters, listOf("one.xhtml", "continuation.xhtml", "two.xhtml")))
        assertFalse(hasVerifiedChapterPages("two.xhtml", chapters, spine + "endnotes.xhtml"))
        assertFalse(hasVerifiedChapterPages("one.xhtml", chapters, emptyList()))
    }

    @Test
    fun `later jumps preserve the first place until dismissed`() {
        val origin = place("text/one.xhtml", 0.2)
        val later = place("text/two.xhtml", 0.5)
        val reading = ReaderViewState(BookType.EBOOK, "book", tableOfContents = toc)
        val first = requireNotNull(reading.rememberReadingPlace(origin, JumpKind.CONTENTS))

        assertEquals("Chapter I", first.chapter)
        assertEquals(origin, first.position)
        assertEquals(first, reading.copy(journeyReturn = first).rememberReadingPlace(later, JumpKind.SCRUB))
        assertEquals(later, reading.rememberReadingPlace(later, JumpKind.SEARCH)?.position)
    }

    @Test
    fun `a saved place or search jump returns to the place it just left not the first one`() {
        val a = place("text/one.xhtml", 0.2)
        val b = place("text/two.xhtml", 0.5)
        val reading = ReaderViewState(BookType.EBOOK, "book", tableOfContents = toc)
        val first = requireNotNull(reading.rememberReadingPlace(a, JumpKind.CONTENTS))
        for (kind in listOf(JumpKind.MARK, JumpKind.SEARCH)) {
            assertEquals(b, reading.copy(journeyReturn = first).rememberReadingPlace(b, kind)?.position)
        }
        // The same jump reported again from the same place keeps its place.
        val atB = requireNotNull(reading.rememberReadingPlace(b, JumpKind.MARK))
        assertEquals(atB, reading.copy(journeyReturn = atB).rememberReadingPlace(b, JumpKind.SEARCH))
    }

    @Test
    fun `a link and an accepted position can preserve a valid first reading place`() {
        val origin = place("text/one.xhtml", 0.2)
        val later = place("text/two.xhtml", 0.5)
        val reading = ReaderViewState(BookType.EBOOK, "book", tableOfContents = toc)
        val linkOrigin = requireNotNull(reading.rememberReadingPlace(origin, JumpKind.LINK))
        val savedOrigin = requireNotNull(reading.rememberReadingPlace(origin, JumpKind.POSITION))

        assertEquals(origin, linkOrigin.position)
        assertEquals(linkOrigin, savedOrigin)
        assertEquals(linkOrigin, reading.copy(journeyReturn = linkOrigin).rememberReadingPlace(later, JumpKind.POSITION))
        assertEquals(savedOrigin, reading.copy(journeyReturn = savedOrigin).rememberReadingPlace(later, JumpKind.LINK))
        assertNull(reading.rememberReadingPlace(null, JumpKind.LINK))
    }

    @Test
    fun `reflow stores the same return text and neighboring text is a different place`() {
        val exact = TextAnchor("before the excerpt", "the words we were reading")
        val beginning = place("text/one.xhtml", 0.4).copy(textAnchor = exact)
        val returnPlace = ReaderReturnPlace(beginning, "Chapter I", 5, exact.after)

        assertTrue(returnPlace.matches(beginning.copy(progression = 0.6)))
        assertFalse(returnPlace.matches(beginning.copy(textAnchor = exact.copy(after = "some different words"))))
        assertFalse(returnPlace.matches(beginning.copy(href = "text/two.xhtml")))
    }

    private fun place(href: String, progression: Double) = PositionUiModel(
        createdAt = null, href = href, type = "application/xhtml+xml", title = null,
        progression = progression, position = null, totalProgression = null, chapterIndex = null, totalChapters = null,
    )
}
