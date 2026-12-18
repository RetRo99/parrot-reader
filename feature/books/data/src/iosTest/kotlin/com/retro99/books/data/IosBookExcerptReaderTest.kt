package com.retro99.books.data

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.domain.BookExcerpt
import com.retro99.epub.implementation.EpubTextReaderImpl
import kotlinx.coroutines.runBlocking
import platform.PDFKit.PDFDocument
import platform.PDFKit.PDFPage
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The first lines of an own book on the iPhone (QA-BUG-2901): an EPUB through the shared zip reader, a PDF through PDFKit. */
class IosBookExcerptReaderTest {
    private val reader = IosBookExcerptReader(EpubTextReaderImpl(RecordingAnalytics()), RecordingAnalytics())

    @Test
    fun `an own EPUB gives its first lines`() = runBlocking {
        val excerpt = reader.read("$STARTER_LIBRARY_DIR/frankenstein.epub", isPdf = false)

        val lines = assertIs<BookExcerpt.Lines>(excerpt)
        assertTrue(lines.text.contains("You will rejoice to hear"), lines.text)
    }

    @Test
    fun `an own PDF gives the first lines of its first page with prose`() = runBlocking {
        val path = writeTextPdf(
            listOf(
                listOf("PRELUDE"),
                listOf(
                    "CHAPTER ONE", "",
                    "Call me Ishmael. Some years ago, never mind how long precisely, having little or no",
                    "money in my purse, and nothing particular to interest me on shore, I thought I would",
                    "sail about a little and see the watery part of the world.",
                ),
            ),
        )

        val lines = assertIs<BookExcerpt.Lines>(reader.read(path, isPdf = true))

        assertEquals("Chapter One", lines.section)
        assertTrue(lines.text.startsWith("Call me Ishmael."), lines.text)
    }

    @Test
    fun `a page with more text than the cap is passed over and the next page gives the lines`() = runBlocking {
        // QA-BUG-2926: one huge page's string is not read whole.
        val sentence = "Call me Ishmael. Some years ago, never mind how long precisely, having little or no money in my purse, and nothing particular to interest me on shore."
        // 1 pt text, 1 pt apart: 150 lines of 1000 characters all sit on the page, so PDFKit counts them (12 pt text would run off it)
        val huge = List(150) { "HUGE PAGE $sentence ".repeat(8).take(1000) }
        val path = writeTextPdf(listOf(huge, listOf("Letters from the sea, with an opening that reads like prose and carries on for a whole sentence or two so it counts as text.", "A second sentence follows it, and a third, so the page has enough to show as the book's first lines.")), fontSize = 1)

        val lines = assertIs<BookExcerpt.Lines>(reader.read(path, isPdf = true))

        assertTrue(lines.text.startsWith("Letters from the sea"), lines.text)
    }

    @Test
    fun `a PDF with no text on its pages is scanned`() = runBlocking {
        val path = NSTemporaryDirectory() + "scan-${NSUUID().UUIDString}.pdf"
        val document = PDFDocument()
        document.insertPage(PDFPage(), atIndex = 0u)
        assertTrue(document.writeToURL(NSURL.fileURLWithPath(path)), "write")

        assertEquals(BookExcerpt.NoText, reader.read(path, isPdf = true))
    }

    @Test
    fun `a file that is not there or not a book gives no excerpt`() = runBlocking {
        assertNull(reader.read(NSTemporaryDirectory() + "missing-${NSUUID().UUIDString}.pdf", isPdf = true))
        assertNull(reader.read(NSTemporaryDirectory() + "missing-${NSUUID().UUIDString}.epub", isPdf = false))
        val notAnEpub = TestFiles.write("notes-${NSUUID().UUIDString}.epub", "not a zip".encodeToByteArray())
        assertNull(reader.read(notAnEpub, isPdf = false))
    }

    /** A PDF with one page per list of lines, written as the PDF text operators say it (a real file, so PDFKit does the reading). */
    private fun writeTextPdf(pages: List<List<String>>, fontSize: Int = 12): String {
        fun escaped(s: String) = s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
        val objects = mutableListOf<String>()
        objects += "<< /Type /Catalog /Pages 2 0 R >>"
        objects += "<< /Type /Pages /Kids [${pages.indices.joinToString(" ") { "${4 + it * 2} 0 R" }}] /Count ${pages.size} >>"
        objects += "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
        pages.forEachIndexed { index, lines ->
            val stream = "BT /F1 $fontSize Tf 72 720 Td ${if (fontSize == 12) 16 else fontSize} TL " + lines.joinToString(" T* ") { "(${escaped(it)}) Tj" } + " ET"
            objects += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents ${5 + index * 2} 0 R >>"
            objects += "<< /Length ${stream.length} >>\nstream\n$stream\nendstream"
        }
        val out = StringBuilder("%PDF-1.4\n")
        val offsets = objects.mapIndexed { i, body -> out.length.also { out.append("${i + 1} 0 obj\n$body\nendobj\n") } }
        val xref = out.length
        out.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { out.append(it.toString().padStart(10, '0')).append(" 00000 n \n") }
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return TestFiles.write("text-${NSUUID().UUIDString}.pdf", out.toString().encodeToByteArray())
    }
}
