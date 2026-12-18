package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.navigator.PageText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class XRayRequestTest {
    private fun position(href: String, progression: Double?) = PositionUiModel(
        createdAt = null, href = href, type = "application/xhtml+xml", title = null, progression = progression,
        position = null, totalProgression = null, chapterIndex = null, totalChapters = null,
    )

    private fun selection(href: String, progression: Double, quote: String = "Darcy", before: String = "Mr. ") =
        ReaderTextSelection(href, "application/xhtml+xml", PageText(quote = quote, before = before, progression = progression))

    @Test
    fun `the request comes from the selection itself`() {
        val request = assertNotNull(xrayRequest("/b.epub", false, selection("ch5.xhtml", 0.3), position("ch5.xhtml", 0.9), "en"))
        assertEquals(XRayRequest("ch5.xhtml", 0.3, "Darcy", "Mr. "), request)
    }

    @Test
    fun `a lookup after a jump uses the new chapter and not the position left behind`() {
        // The reader still reports chapter 3 for a moment after a jump to chapter 40.
        val stale = position("ch3.xhtml", 0.2)
        val request = assertNotNull(xrayRequest("/b.epub", false, selection("ch40.xhtml", 0.6), stale, "en"))
        assertEquals("ch40.xhtml", request.href)
        assertEquals(0.6, request.progression)
    }

    @Test
    fun `a PDF or a comic is never asked`() {
        assertNull(xrayRequest("/b.pdf", false, selection(PdfPosition.HREF, 0.0), position(PdfPosition.HREF, 0.0), "en"))
        assertNull(xrayRequest("/b.epub", false, selection(PdfPosition.HREF, 0.0), position(PdfPosition.HREF, 0.0), "en"))
        assertNull(xrayRequest("/c.cbz", true, selection("page1", 0.0), position("page1", 0.0), "en"))
        assertNull(xrayRequest("/c.epub", true, selection("ch1.xhtml", 0.0), position("ch1.xhtml", 0.0), "en"))
    }

    @Test
    fun `no file or a German book is not asked`() {
        assertNull(xrayRequest(null, false, selection("ch1.xhtml", 0.0), position("ch1.xhtml", 0.0), "en"))
        assertNull(xrayRequest("/b.epub", false, selection("ch1.xhtml", 0.0), position("ch1.xhtml", 0.0), "de"))
        assertNull(xrayRequest("/b.epub", false, selection("ch1.xhtml", 0.0), position("ch1.xhtml", 0.0), "DE-ch"))
    }
}
