package com.retro99.books.data

import com.retro99.books.domain.BookExcerpt
import com.retro99.books.domain.excerptFromPdfPages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The first lines of an own PDF on the iPhone read page by page, bounded while reading (QA-BUG-2926). */
class PdfPageTextsTest {
    private val prose = "Call me Ishmael. Some years ago, never mind how long precisely, having little or no money in my purse, and nothing particular to interest me on shore, I thought I would sail about a little and see the watery part of the world."

    private class Pages(val texts: List<String>, val lengths: List<Int> = texts.map { it.length }) {
        val read = mutableListOf<Int>()
        fun sequence() = pdfPageTexts(texts.size, { lengths[it] }) { read += it; texts[it] }
    }

    @Test
    fun `a page larger than the cap is passed over without its text being read`() {
        val pages = Pages(listOf(prose, prose), lengths = listOf(EXCERPT_PDF_PAGE_CHARS + 1, prose.length))
        val excerpt = excerptFromPdfPages(pages.sequence())
        assertEquals(listOf(1), pages.read, "only the second page's text is read")
        assertTrue(assertIs<BookExcerpt.Lines>(excerpt).text.startsWith("Call me Ishmael."))
    }

    @Test
    fun `reading stops at the first page with prose`() {
        val pages = Pages(listOf("PRELUDE", prose, prose, prose))
        excerptFromPdfPages(pages.sequence())
        assertEquals(listOf(0, 1), pages.read)
    }

    @Test
    fun `no more than the first twelve pages are read`() {
        val pages = Pages(List(20) { "" })
        assertEquals(BookExcerpt.NoText, excerptFromPdfPages(pages.sequence()))
        assertEquals((0 until EXCERPT_PDF_PAGES).toList(), pages.read)
    }

    @Test
    fun `a page whose text is only just over the cap is cut at it`() {
        val sequence = pdfPageTexts(1, { 0 }) { "a".repeat(EXCERPT_PDF_PAGE_CHARS + 50) }
        assertEquals(EXCERPT_PDF_PAGE_CHARS, sequence.single().length)
    }
}
