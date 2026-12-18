package com.retro99.base.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChapterHrefTest {

    // Known vectors: read-aloud sentence text and EPUB paths go through this, so the output must not change.
    @Test
    fun `percentDecode keeps the outputs the four old copies gave`() {
        assertEquals("plain text", percentDecode("plain text"))
        assertEquals("ch 1.xhtml", percentDecode("ch%201.xhtml"))
        assertEquals("café — “quoted”", percentDecode("caf%C3%A9%20%E2%80%94%20%E2%80%9Cquoted%E2%80%9D"))
        assertEquals("100%", percentDecode("100%"))
        assertEquals("a%2", percentDecode("a%2"))
        assertEquals("%zz ok", percentDecode("%zz%20ok"))
        assertEquals("%", percentDecode("%25"))
        assertEquals("ä", percentDecode("%c3%a4"))
    }

    @Test
    fun `chapterHrefKey drops fragment and query and resolves dots`() {
        assertEquals("OEBPS/Text/ch 1.xhtml", chapterHrefKey("/OEBPS/./Text/ch%201.xhtml?x=1#p3"))
        assertEquals("Text/ch1.xhtml", chapterHrefKey("../Text/ch1.xhtml"))
        assertEquals("OEBPS/ch1.xhtml", chapterHrefKey("OEBPS/Text/../ch1.xhtml"))
        assertEquals("", chapterHrefKey("#only-a-fragment"))
    }

    @Test
    fun `sameChapterHref matches written forms of one file`() {
        assertTrue(sameChapterHref("Text/ch%201.xhtml#a", "Text/ch 1.xhtml"))
        assertTrue(sameChapterHref("./ch1.xhtml", "ch1.xhtml"))
        assertTrue(sameChapterHref("OEBPS/Text/ch1.xhtml", "/Text/ch1.xhtml#x"))
        assertFalse(sameChapterHref("OEBPS/ch1.xhtml", "OEBPS/ch11.xhtml"))
        assertFalse(sameChapterHref("ch1.xhtml", ""))
    }

    @Test
    fun `indexOfChapterHref prefers the same path over a suffix`() {
        val readingOrder = listOf("OEBPS/a/ch1.xhtml", "ch1.xhtml", "OEBPS/ch 2.xhtml")
        assertEquals(1, readingOrder.indexOfChapterHref("/ch1.xhtml#p"))
        assertEquals(2, readingOrder.indexOfChapterHref("ch%202.xhtml"))
        assertEquals(0, readingOrder.indexOfChapterHref("a/ch1.xhtml"))
        assertEquals(-1, readingOrder.indexOfChapterHref("ch3.xhtml"))
        assertEquals(-1, readingOrder.indexOfChapterHref(""))
    }
}
