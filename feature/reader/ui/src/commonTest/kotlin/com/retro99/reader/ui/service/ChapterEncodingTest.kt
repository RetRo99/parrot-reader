package com.retro99.reader.ui.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The iPhone puts the chapter's direction on it in the encoding it is written in (QA-BUG-0174), or leaves it when it cannot tell. */
class ChapterEncodingTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun ascii(text: String) = text.encodeToByteArray()

    @Test
    fun `a utf 8 mark is utf 8 with its three bytes`() {
        val encoding = chapterEncoding(bytes(0xEF, 0xBB, 0xBF) + ascii("<?xml"))
        assertEquals("utf-8", encoding?.name)
        assertEquals(3, encoding?.bomLength)
    }

    @Test
    fun `utf 16 marks give the byte order`() {
        assertEquals("utf-16le", chapterEncoding(bytes(0xFF, 0xFE, 0x3C, 0x00))?.name)
        assertEquals("utf-16be", chapterEncoding(bytes(0xFE, 0xFF, 0x00, 0x3C))?.name)
        assertEquals(2, chapterEncoding(bytes(0xFF, 0xFE, 0x3C, 0x00))?.bomLength)
    }

    @Test
    fun `utf 16 without a mark is known by its first characters`() {
        val little = chapterEncoding(bytes(0x3C, 0x00, 0x3F, 0x00, 0x78, 0x00))
        assertEquals("utf-16le", little?.name)
        assertEquals(0, little?.bomLength)
        assertEquals("utf-16be", chapterEncoding(bytes(0x00, 0x3C, 0x00, 0x3F, 0x00, 0x78))?.name)
    }

    @Test
    fun `the declaration names a single byte encoding`() {
        assertEquals("iso-8859-1", chapterEncoding(ascii("<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><html/>"))?.name)
        assertEquals("windows-1252", chapterEncoding(ascii("<?xml version='1.0' encoding='windows-1252'?>"))?.name)
    }

    @Test
    fun `no declaration is utf 8`() {
        assertEquals("utf-8", chapterEncoding(ascii("<html><head/></html>"))?.name)
        assertEquals("utf-8", chapterEncoding(ascii("<?xml version=\"1.0\" encoding=\"UTF-8\"?><html/>"))?.name)
    }

    @Test
    fun `an encoding it does not know is left alone`() {
        assertNull(chapterEncoding(ascii("<?xml version=\"1.0\" encoding=\"Shift_JIS\"?><html/>")))
        assertNull(chapterEncoding(bytes(0xFF, 0xFE, 0x00, 0x00, 0x3C, 0x00, 0x00, 0x00)))
        assertNull(chapterEncoding(ascii("<?xml version=\"1.0\" encoding=\"UTF-16\"?><html/>")))
    }

    @Test
    fun `a chapter moved to utf 8 says so`() {
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?><html/>", declareUtf8("<?xml version=\"1.0\" encoding=\"UTF-16\"?><html/>"))
        assertEquals("<?xml version='1.0' encoding='utf-8'?>\n<html/>", declareUtf8("<?xml version='1.0' encoding='windows-1252'?>\n<html/>"))
    }

    @Test
    fun `a chapter with no declaration is left as it is`() {
        assertEquals("<html encoding=\"UTF-16\"/>", declareUtf8("<html encoding=\"UTF-16\"/>"))
    }

    @Test
    fun `an html meta charset says utf 8 too`() {
        assertEquals("<html><head><meta charset=\"utf-8\"></head></html>", declareUtf8("<html><head><meta charset=\"UTF-16\"></head></html>"))
        assertEquals("<meta charset='utf-8'/>", declareUtf8("<meta charset='windows-1252'/>"))
    }

    @Test
    fun `a meta http equiv content type says utf 8 too`() {
        assertEquals(
            "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=utf-8\">",
            declareUtf8("<meta http-equiv=\"Content-Type\" content=\"text/html; charset=ISO-8859-1\">"),
        )
    }

    @Test
    fun `the xml declaration and a meta charset are both rewritten`() {
        val out = declareUtf8("<?xml version=\"1.0\" encoding=\"UTF-16\"?><html><head><meta charset=\"utf-16\"/></head></html>")
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?><html><head><meta charset=\"utf-8\"/></head></html>", out)
    }
}
