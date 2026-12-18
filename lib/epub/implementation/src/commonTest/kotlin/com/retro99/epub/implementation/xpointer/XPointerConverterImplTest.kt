package com.retro99.epub.implementation.xpointer

import com.github.michaelbull.result.get
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.epub.api.XPointerRung
import com.retro99.epub.implementation.EpubTextReaderImpl
import com.retro99.epub.implementation.check.ByteArraySource
import com.retro99.epub.implementation.check.TestEntry
import com.retro99.epub.implementation.check.TestZip
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XPointerConverterImplTest {

    private fun converterFor(book: FixtureBook): EpubXPointerConverterImpl {
        val entries = book.files.map { (name, text) -> TestEntry(name, text) }
        val bytes = TestZip.build(listOf(TestEntry("mimetype", "application/epub+zip")) + entries)
        val reader = EpubTextReaderImpl(RecordingAnalytics()).apply { openSource = { ByteArraySource(bytes) } }
        return EpubXPointerConverterImpl(reader)
    }

    @Test
    fun `reads the spine through the archive the way KOReader numbers it with the ghost itemref and linear no included`() = runTest {
        val converter = converterFor(kosyncFixtureBooks.first { it.name == "pd-pride-linear-no.epub" })

        val notes = assertNotNull(converter.toParrot("book.epub", "/body/DocFragment[4]/body/div/p/text().0", null).get())
        val third = assertNotNull(converter.toParrot("book.epub", "/body/DocFragment[5]/body/div/p[1]/text().4", null).get())

        assertEquals("OEBPS/notes.xhtml", notes.place?.href)
        assertEquals("OEBPS/ch3.xhtml", third.place?.href)
        assertEquals(XPointerRung.Full, third.rung)
    }

    @Test
    fun `pushes the notes chapter as fragment 4 and a chapter as the omitted form`() = runTest {
        val converter = converterFor(kosyncFixtureBooks.first { it.name == "pd-pride-linear-no.epub" })

        val notes = assertNotNull(converter.fromParrot("book.epub", "OEBPS/notes.xhtml", 0.0, null).get())

        assertEquals("/body/DocFragment[4]/body/div/h1/text().0", notes.xpointer.toString())
    }

    @Test
    fun `a href that is not in the spine is null and the percentage rung reads the whole book`() = runTest {
        val converter = converterFor(kosyncFixtureBooks.first { it.name == "pd-alice-epub2-ncx.epub" })

        val outside = converter.fromParrot("book.epub", "OEBPS/none.xhtml", 0.0, null)
        assertTrue(outside.isOk)
        assertNull(outside.get())
        val byShare = assertNotNull(converter.toParrot("book.epub", null, 0.999).get())
        assertEquals(XPointerRung.Percentage, byShare.rung)
        assertEquals("OEBPS/c3.xhtml", byShare.place?.href)
    }

    @Test
    fun `a missing file is an error`() = runTest {
        val reader = EpubTextReaderImpl(RecordingAnalytics()).apply { openSource = { null } }

        val result = EpubXPointerConverterImpl(reader).toParrot("gone.epub", "/body/DocFragment[1]/body", null)

        assertNull(result.get())
    }
}
