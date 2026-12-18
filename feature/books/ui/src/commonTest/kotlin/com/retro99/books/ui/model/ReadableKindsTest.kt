package com.retro99.books.ui.model

import com.retro99.books.domain.model.BookKind
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadableKindsTest {
    private val all = setOf(BookKind.EPUB, BookKind.PDF, BookKind.COMIC)

    @Test
    fun `a book is known by its name or its type`() {
        assertTrue(isReadableFile("Pocahontas.EPUB", "application/octet-stream", all))
        assertTrue(isReadableFile("1234", "application/epub+zip", all))
        assertTrue(isReadableFile("notes.pdf", "application/octet-stream", all))
        assertTrue(isReadableFile("1234", "application/pdf", all))
        assertTrue(isReadableFile("Little Nemo.CBZ", null, all))
        assertTrue(isReadableFile("1234", "application/vnd.comicbook+zip", all))
        assertTrue(isReadableFile("1234", "application/x-cbz", all))
    }

    @Test
    fun `a Kindle file is known by its name or its type wherever EPUB is readable`() {
        for (name in listOf("a.mobi", "a.azw3", "a.azw", "a.prc", "A.MOBI")) {
            assertTrue(isReadableFile(name, "application/octet-stream", all), name)
            assertFalse(isReadableFile(name, null, setOf(BookKind.PDF)), name)
        }
        assertTrue(isReadableFile("1234", "application/x-mobipocket-ebook", all))
        assertTrue(isReadableFile("1234", "application/vnd.amazon.ebook", all))
        assertFalse(isReadableFile("1234", "application/x-mobipocket-ebook", setOf(BookKind.PDF)))
    }

    @Test
    fun `a document file is known by its name wherever EPUB is readable`() {
        for (name in listOf("a.fb2", "a.fb2.zip", "a.FBZ", "a.txt", "a.html", "a.HTM", "a.xhtml", "a.docx", "archive.zip")) {
            assertTrue(isReadableFile(name, "application/octet-stream", all), name)
            assertFalse(isReadableFile(name, null, setOf(BookKind.PDF)), name)
        }
        assertTrue(isReadableFile("1234", "application/x-fictionbook+xml", all))
        assertFalse(isReadableFile("1234", "application/x-fictionbook+xml", setOf(BookKind.PDF)))
        // Shared plain text and HTML are not offered to Parrot without a name that says so.
        assertFalse(isReadableFile("1234", "text/plain", all))
        assertFalse(isReadableFile("1234", "text/html", all))
    }

    @Test
    fun `a Kindle type is no type a catalogue or OPDS server is told about`() {
        assertFalse(BookKind.entries.any { "application/x-mobipocket-ebook" in it.mimeTypes })
    }

    @Test
    fun `a file of a kind the reader does not open is refused`() {
        assertFalse(isReadableFile("archive.rar", null, all))
        assertFalse(isReadableFile("comic.cbr", "application/octet-stream", all))
        assertFalse(isReadableFile("1234", "application/octet-stream", all))
        assertFalse(isReadableFile("1234", null, all))
    }

    @Test
    fun `only the kinds given count`() {
        assertFalse(isReadableFile("notes.pdf", "application/pdf", setOf(BookKind.EPUB)))
        assertTrue(isReadableFile("book.epub", null, setOf(BookKind.EPUB)))
    }
}
