package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.BookExcerpt
import com.retro99.books.domain.EXCERPT_DOCUMENT_BYTES
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTocEntry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The first lines of an own EPUB on the iPhone and the web (QA-BUG-2901): the shared reader takes the reading order's documents the way Android's does. */
class EpubExcerptTest {
    private val titlepage = """<html><body epub:type="frontmatter"><section epub:type="titlepage"><h1>Moby-Dick</h1><p>By Herman Melville.</p></section></body></html>"""
    private val chapter = """<html><body><h2>Loomings</h2>
        <p>Call me Ishmael. Some years ago, never mind how long precisely, having little or no money in my purse, and nothing particular to interest me on shore, I thought I would sail about a little and see the watery part of the world.</p></body></html>"""

    private class Spine(val order: List<String>, val files: Map<String, String>, val fails: Set<String> = emptySet()) : EpubSpineReader {
        val read = mutableListOf<String>()
        override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = Ok(order)
        override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> =
            if (filePath == "broken.epub") Err(AppError.UnknownError(IllegalStateException("not a zip"))) else Ok(order)
        /** Asked for at most this many bytes of a document; the whole document is a read that took them all (QA-BUG-2924). */
        var largestAsk = 0
        override suspend fun readChapterSourcePrefix(filePath: String, href: String, maxBytes: Int): AppResult<String?> {
            largestAsk = maxOf(largestAsk, maxBytes)
            read += href
            return if (href in fails) Err(AppError.UnknownError(IllegalStateException("damaged"))) else Ok(files[href]?.take(maxBytes))
        }
        override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> {
            largestAsk = Int.MAX_VALUE
            read += href
            return if (href in fails) Err(AppError.UnknownError(IllegalStateException("damaged"))) else Ok(files[href])
        }
        override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Ok(emptyList())
    }

    @Test
    fun `the first lines skip front matter and name the chapter`() = runTest {
        val spine = Spine(listOf("title.xhtml", "ch1.xhtml"), mapOf("title.xhtml" to titlepage, "ch1.xhtml" to chapter))
        val lines = epubExcerpt(spine, "book.epub") as BookExcerpt.Lines
        assertEquals("Loomings", lines.section)
        assertTrue(lines.text.startsWith("Call me Ishmael."), lines.text)
    }

    @Test
    fun `documents are read in order and no more than twelve`() = runTest {
        val files = (1..20).associate { "d$it.xhtml" to "<html><body><p>Short.</p></body></html>" }
        val spine = Spine(files.keys.toList(), files)
        assertNull(epubExcerpt(spine, "book.epub"))
        assertEquals((1..12).map { "d$it.xhtml" }, spine.read)
    }

    @Test
    fun `a damaged or missing document is passed over`() = runTest {
        val spine = Spine(listOf("gone.xhtml", "bad.xhtml", "ch1.xhtml"), mapOf("ch1.xhtml" to chapter), fails = setOf("bad.xhtml"))
        assertEquals("Loomings", (epubExcerpt(spine, "book.epub") as BookExcerpt.Lines).section)
    }

    @Test
    fun `a file that does not open gives no excerpt`() = runTest {
        assertNull(epubExcerpt(Spine(listOf("ch1.xhtml"), mapOf("ch1.xhtml" to chapter)), "broken.epub"))
    }

    @Test
    fun `a book with no readable prose gives no excerpt`() = runTest {
        assertNull(epubExcerpt(Spine(listOf("title.xhtml"), mapOf("title.xhtml" to titlepage)), "book.epub"))
    }

    @Test
    fun `a document longer than the limit is read only up to it`() = runTest {
        val long = "<html><body><p>" + "x".repeat(EXCERPT_DOCUMENT_BYTES + 10) + "</p><p>" + chapter + "</p></body></html>"
        // The first paragraph never closes inside the limit: nothing is read from it, and the next document is tried.
        val spine = Spine(listOf("long.xhtml", "ch1.xhtml"), mapOf("long.xhtml" to long, "ch1.xhtml" to chapter))
        assertEquals("Loomings", (epubExcerpt(spine, "book.epub") as BookExcerpt.Lines).section)
    }

    @Test
    fun `no document is asked for beyond the limit`() = runTest {
        val spine = Spine(listOf("title.xhtml", "ch1.xhtml"), mapOf("title.xhtml" to titlepage, "ch1.xhtml" to chapter))
        epubExcerpt(spine, "book.epub")
        assertTrue(spine.largestAsk in 1..EXCERPT_DOCUMENT_BYTES, "a document was read up to ${spine.largestAsk} bytes, limit $EXCERPT_DOCUMENT_BYTES")
    }
}
