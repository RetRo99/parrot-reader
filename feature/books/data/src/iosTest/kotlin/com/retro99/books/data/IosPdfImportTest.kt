package com.retro99.books.data

import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.ReaderCapabilities
import com.retro99.books.domain.model.pickerExtensions
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.PDFKit.PDFDocument
import platform.PDFKit.PDFDocumentOwnerPasswordOption
import platform.PDFKit.PDFDocumentUserPasswordOption
import platform.PDFKit.PDFPage
import com.github.michaelbull.result.getError
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosPdfImportTest {

    @Test
    fun `the iPhone reads and picks PDFs and comics`() {
        assertEquals(setOf(BookKind.EPUB, BookKind.PDF, BookKind.COMIC), ReaderCapabilities.readableKinds)
        assertEquals(listOf("epub", "mobi", "azw3", "azw", "prc", "fb2", "fbz", "zip", "txt", "html", "htm", "xhtml", "docx", "pdf", "cbz"), pickerExtensions(ReaderCapabilities.readableKinds))
    }

    @Test
    fun `only a PDF that needs a password to open counts as protected`() {
        val extractor = IosEpubMetadataExtractor()

        assertTrue(extractor.isPasswordProtectedPdf(writePdf(mapOf<Any?, Any?>(PDFDocumentUserPasswordOption to "secret", PDFDocumentOwnerPasswordOption to "owner"))), "user password")
        assertFalse(extractor.isPasswordProtectedPdf(writePdf(emptyMap<Any?, Any?>())), "plain")
        assertFalse(extractor.isPasswordProtectedPdf(NSTemporaryDirectory() + "missing-${NSUUID().UUIDString}.pdf"))
    }

    @Test
    fun `a PDF that needs a password is refused as password protected not as DRM`() = runTest {
        val locked = writePdf(mapOf<Any?, Any?>(PDFDocumentUserPasswordOption to "secret", PDFDocumentOwnerPasswordOption to "owner"))

        val error = IosEpubMetadataExtractor().extractMetadata(locked).getError()

        assertTrue(((error as com.retro99.base.result.AppError.UnknownError).throwable as com.retro99.books.domain.StagedBookProtected).passwordProtected)
    }

    private fun writePdf(options: Map<Any?, Any?>): String {
        val path = NSTemporaryDirectory() + "pdf-${NSUUID().UUIDString}.pdf"
        val document = PDFDocument()
        document.insertPage(PDFPage(), atIndex = 0u)
        assertTrue(document.writeToURL(NSURL.fileURLWithPath(path), withOptions = options), "write")
        return path
    }
}
