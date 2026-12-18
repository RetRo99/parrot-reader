package com.retro99.books.domain.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BookKindTest {

    @Test
    fun `an EPUB is an EPUB`() {
        val names = listOf("mimetype", "META-INF/container.xml", "OEBPS/content.opf", "OEBPS/cover.jpg")
        assertEquals(BookKind.EPUB, BookKind.detect(epubHeader(), names))
    }

    @Test
    fun `a PDF header is a PDF`() {
        assertEquals(BookKind.PDF, BookKind.detect("%PDF-1.7\n%âãÏÓ".encodeToByteArray(), null))
    }

    @Test
    fun `a zip of pictures is a comic`() {
        val names = listOf("Issue 1/", "Issue 1/001.jpg", "Issue 1/002.PNG", "Issue 1/003.webp", "ComicInfo.xml", "__MACOSX/._001.jpg")
        assertEquals(BookKind.COMIC, BookKind.detect(localHeader("Issue 1/"), names))
    }

    @Test
    fun `a zip with the EPUB mimetype but no package document is an EPUB for the EPUB checks to refuse`() {
        assertEquals(BookKind.EPUB, BookKind.detect(epubHeader(), listOf("mimetype", "001.jpg", "002.jpg")))
    }

    @Test
    fun `random bytes are refused`() {
        assertNull(BookKind.detect(Random(7).nextBytes(BookKind.HEADER_BYTES), null))
    }

    @Test
    fun `a zip of other files is refused`() {
        assertNull(BookKind.detect(localHeader("notes.txt"), listOf("notes.txt", "data.csv", "cover.jpg")))
    }

    @Test
    fun `a stored value reads back and null reads as EPUB`() {
        assertEquals(BookKind.COMIC, BookKind.fromValue("cbz"))
        assertEquals(BookKind.EPUB, BookKind.fromValue(null))
    }

    /** A ZIP local file header for a stored entry [name] followed by [content]. */
    private fun localHeader(name: String, content: String = ""): ByteArray {
        val nameBytes = name.encodeToByteArray()
        val header = ByteArray(30)
        byteArrayOf(0x50, 0x4B, 0x03, 0x04).copyInto(header)
        header[26] = nameBytes.size.toByte()
        return (header + nameBytes + content.encodeToByteArray()).copyOf(BookKind.HEADER_BYTES)
    }

    private fun epubHeader() = localHeader("mimetype", "application/epub+zip")
}
