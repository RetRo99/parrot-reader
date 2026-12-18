package com.retro99.cloud.implementation.transfer

import kotlin.test.Test
import kotlin.test.assertEquals

class TusUploadMetadataTest {

    private fun contentType(fileName: String, mediaType: String = "ebook") =
        TusUploadMetadata("path", "book", fileName, mediaType, 1, "hash").contentType()

    @Test
    fun `an ebook's content type comes from its file name`() {
        assertEquals("application/epub+zip", contentType("b_ebook.epub"))
        assertEquals("application/pdf", contentType("b_ebook.pdf"))
        assertEquals("application/octet-stream", contentType("b_ebook.cbz"))
        assertEquals("application/epub+zip", contentType("b_readaloud.epub", "readaloud"))
    }

    @Test
    fun `an ebook name without a known extension stays an EPUB`() {
        // Web library files are named <id>.ebook.
        assertEquals("application/epub+zip", contentType("b.ebook"))
        assertEquals("application/epub+zip", contentType("book"))
    }

    @Test
    fun `audiobooks are unchanged`() {
        assertEquals("audio/mp4", contentType("a.m4b", "audiobook"))
        assertEquals("audio/mpeg", contentType("a.mp3", "audiobook"))
    }
}
