package com.retro99.server.kosync

import com.retro99.epub.api.ParrotToXPointerRung
import com.retro99.epub.api.TextQuote
import com.retro99.epub.api.XPointerRung
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private fun remote(progress: String, percentage: Double = 0.5) =
    KosyncRemoteProgress("doc", progress, percentage, "Kobo", "kobo-1", 1794482771)

class KosyncProgressMapperTest {

    // ---- PDF -------------------------------------------------------------------

    @Test
    fun `a pdf page goes out as a string with page over pages`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(PDF_BOOK, pdfSnapshot(page = 3)))

        assertEquals("3", out.progress)
        assertEquals(0.6, out.percentage)
        assertNull(out.rung)
    }

    @Test
    fun `the last pdf page is percentage 1`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(PDF_BOOK, pdfSnapshot(page = 5)))

        assertEquals("5", out.progress)
        assertEquals(1.0, out.percentage)
    }

    @Test
    fun `a pdf page past the page count is clamped to the last page`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(PDF_BOOK, pdfSnapshot(page = 9)))

        assertEquals("5", out.progress)
        assertEquals(1.0, out.percentage)
    }

    @Test
    fun `a pdf without a page count gets the count back from the saved place the way PdfPosition does`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        // Parrot saves totalProgression = (page - 1) / count: 41 / 60 = 0.68333
        val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(PDF_BOOK.copy(pageCount = null), pdfSnapshot(page = 42, totalProgression = 41.0 / 60)))

        assertEquals("42", out.progress)
        assertEquals(0.7, out.percentage)
    }

    @Test
    fun `a pdf on page one without a page count has no share to send and sends zero`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(PDF_BOOK.copy(pageCount = null), pdfSnapshot(page = 1, totalProgression = 0.0)))

        assertEquals("1", out.progress)
        assertEquals(0.0, out.percentage)
    }

    @Test
    fun `a pdf place survives out and back in with every page of a 5 page book`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())
        for (page in 1..5) {
            val saved = parrotPdfSnapshot(page, pages = 5)

            val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(PDF_BOOK, saved))
            val back = mapper.toParrot(PDF_BOOK, KosyncRemoteProgress("doc", out.progress, out.percentage, "Parrot", "p", 1)).snapshot

            assertEquals(saved.position, back?.position, "page $page")
            assertEquals(saved.locator, back?.locator, "page $page")
            assertEquals(saved.progression, back?.progression, "page $page")
            assertEquals(saved.totalProgression, back?.totalProgression, "page $page")
            assertEquals(page.toString(), out.progress)
            assertEquals(page / 5.0, out.percentage)
        }
    }

    @Test
    fun `a kosync page survives in and back out`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())
        for (page in 1..5) {
            val incoming = mapper.toParrot(PDF_BOOK, KosyncRemoteProgress("doc", page.toString(), page / 5.0, "Kobo", "k", 1))

            val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(PDF_BOOK, assertNotNull(incoming.snapshot)))

            assertEquals(page.toString(), out.progress, "page $page")
            assertEquals(page / 5.0, out.percentage, "page $page")
        }
    }

    @Test
    fun `a pdf place round trips with a page count worked out from the saved place`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())
        val noCount = PDF_BOOK.copy(pageCount = null)
        for (page in 2..60 step 7) {
            val saved = parrotPdfSnapshot(page, pages = 60)

            val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(noCount, saved))

            assertEquals(page.toString(), out.progress)
            assertEquals(kotlin.math.round(page / 60.0 * 10_000) / 10_000, out.percentage, "page $page")
            assertEquals(page, mapper.toParrot(noCount, KosyncRemoteProgress("doc", out.progress, out.percentage, null, null, null)).snapshot?.position)
        }
    }

    @Test
    fun `a pdf with no page or a page below one cannot be sent`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        assertEquals(KosyncOutgoing.Unmappable(KosyncUnmappable.NoPlace), mapper.toKosync(PDF_BOOK, pdfSnapshot(page = null)))
        assertEquals(KosyncOutgoing.Unmappable(KosyncUnmappable.NoPlace), mapper.toKosync(PDF_BOOK, pdfSnapshot(page = 0)))
    }

    @Test
    fun `a pdf page string comes in as the page position`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        val incoming = mapper.toParrot(PDF_BOOK, remote("3", 0.6))

        assertEquals(3, incoming.snapshot?.position)
        // The shape Parrot's own PDF reader saves (PdfPosition): href "pdf", type application/pdf, (page - 1) / pages.
        assertEquals("pdf", incoming.snapshot?.locator?.href)
        assertEquals("application/pdf", incoming.snapshot?.locator?.type)
        assertEquals(0.0, incoming.snapshot?.progression)
        assertEquals(0.4, incoming.snapshot?.totalProgression)
        assertNull(incoming.rung)
        assertEquals(0.6, incoming.kosyncPercentage)
    }

    @Test
    fun `a pdf page string that is not a page is no position`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        for (bad in listOf("", "abc", "0", "-3", "3.5", "/body/DocFragment[1]/body")) {
            assertNull(mapper.toParrot(PDF_BOOK, remote(bad)).snapshot, bad)
        }
    }

    @Test
    fun `a pdf page past the page count comes in as the last page`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        assertEquals(5, mapper.toParrot(PDF_BOOK, remote("99")).snapshot?.position)
    }

    @Test
    fun `a pdf page written as a whole number with a fraction of zero is read`() = runTest {
        val mapper = KosyncProgressMapper(FakeConverter())

        assertEquals(4, mapper.toParrot(PDF_BOOK, remote("4.0")).snapshot?.position)
    }

    // ---- EPUB ------------------------------------------------------------------

    @Test
    fun `an epub place goes out as the converter's xpointer with the total progression as percentage`() = runTest {
        val converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body/div/p[1]/text().12", ParrotToXPointerRung.Progression))
        val mapper = KosyncProgressMapper(converter)

        val out = assertIs<KosyncOutgoing.Ready>(mapper.toKosync(EPUB_BOOK, epubSnapshot(href = "OEBPS/ch2.xhtml", progression = 0.25, totalProgression = 0.4)))

        assertEquals("/body/DocFragment[2]/body/div/p[1]/text().12", out.progress)
        assertEquals(0.4, out.percentage)
        assertEquals(ParrotToXPointerRung.Progression, out.rung)
        assertEquals(listOf(FakeConverter.FromParrotCall("/books/a.epub", "OEBPS/ch2.xhtml", 0.25, null)), converter.fromParrotCalls)
    }

    @Test
    fun `the rung the converter used is carried out`() = runTest {
        val converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body", ParrotToXPointerRung.ChapterStart))

        val out = assertIs<KosyncOutgoing.Ready>(KosyncProgressMapper(converter).toKosync(EPUB_BOOK, epubSnapshot()))

        assertEquals(ParrotToXPointerRung.ChapterStart, out.rung)
    }

    @Test
    fun `an epub percentage without a total progression is zero and a stray value is clamped`() = runTest {
        val converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))
        val mapper = KosyncProgressMapper(converter)

        assertEquals(0.0, assertIs<KosyncOutgoing.Ready>(mapper.toKosync(EPUB_BOOK, epubSnapshot(totalProgression = null))).percentage)
        assertEquals(1.0, assertIs<KosyncOutgoing.Ready>(mapper.toKosync(EPUB_BOOK, epubSnapshot(totalProgression = 1.7))).percentage)
        assertEquals(0.0, assertIs<KosyncOutgoing.Ready>(mapper.toKosync(EPUB_BOOK, epubSnapshot(totalProgression = -0.2))).percentage)
    }

    @Test
    fun `an epub percentage is rounded to four decimals like KOReader`() = runTest {
        val converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))

        val out = assertIs<KosyncOutgoing.Ready>(KosyncProgressMapper(converter).toKosync(EPUB_BOOK, epubSnapshot(totalProgression = 0.123456789)))

        assertEquals(0.1235, out.percentage)
    }

    @Test
    fun `an epub place with no href cannot be sent`() = runTest {
        val converter = FakeConverter()

        val out = KosyncProgressMapper(converter).toKosync(EPUB_BOOK, epubSnapshot(href = null))

        assertEquals(KosyncOutgoing.Unmappable(KosyncUnmappable.NoPlace), out)
        assertEquals(emptyList(), converter.fromParrotCalls)
    }

    @Test
    fun `an epub href that is not in the spine cannot be sent`() = runTest {
        val converter = FakeConverter(fromParrotAnswer = com.github.michaelbull.result.Ok(null))

        assertEquals(KosyncOutgoing.Unmappable(KosyncUnmappable.NotInBook), KosyncProgressMapper(converter).toKosync(EPUB_BOOK, epubSnapshot()))
    }

    @Test
    fun `an epub that cannot be read cannot be sent`() = runTest {
        val converter = FakeConverter(fromParrotAnswer = failedAnswer())

        assertEquals(KosyncOutgoing.Unmappable(KosyncUnmappable.FileUnreadable), KosyncProgressMapper(converter).toKosync(EPUB_BOOK, epubSnapshot()))
    }

    @Test
    fun `an epub without a file on this device cannot be sent`() = runTest {
        val converter = FakeConverter()

        val out = KosyncProgressMapper(converter).toKosync(EPUB_BOOK.copy(filePath = null), epubSnapshot())

        assertEquals(KosyncOutgoing.Unmappable(KosyncUnmappable.NoFile), out)
        assertEquals(emptyList(), converter.fromParrotCalls)
    }

    @Test
    fun `an xpointer comes in as href and chapter progression with the rung`() = runTest {
        val quote = TextQuote("before ", "start here", " after")
        val converter = FakeConverter(toParrotAnswer = placeAnswer("OEBPS/ch3.xhtml", 0.5, XPointerRung.Full, quote))
        val mapper = KosyncProgressMapper(converter)

        val incoming = mapper.toParrot(EPUB_BOOK, remote("/body/DocFragment[3]/body/div/p[2]/text().10", 0.31))

        assertEquals("OEBPS/ch3.xhtml", incoming.snapshot?.locator?.href)
        assertEquals("application/xhtml+xml", incoming.snapshot?.locator?.type)
        assertEquals(0.5, incoming.snapshot?.progression)
        assertNull(incoming.snapshot?.totalProgression)
        assertEquals(XPointerRung.Full, incoming.rung)
        assertEquals(quote, incoming.quote)
        assertEquals(0.31, incoming.kosyncPercentage)
        assertEquals(listOf(FakeConverter.ToParrotCall("/books/a.epub", "/body/DocFragment[3]/body/div/p[2]/text().10", 0.31)), converter.toParrotCalls)
    }

    @Test
    fun `every rung the converter reports is carried in`() = runTest {
        for (rung in listOf(XPointerRung.OffsetDropped, XPointerRung.ElementStart, XPointerRung.ChapterStart, XPointerRung.Percentage)) {
            val converter = FakeConverter(toParrotAnswer = placeAnswer("OEBPS/ch1.xhtml", 0.0, rung))
            assertEquals(rung, KosyncProgressMapper(converter).toParrot(EPUB_BOOK, remote("/body/DocFragment[1]/body")).rung)
        }
    }

    @Test
    fun `a pointer the converter cannot use at all is no position`() = runTest {
        val converter = FakeConverter(toParrotAnswer = com.github.michaelbull.result.Ok(com.retro99.epub.api.EpubPointerToParrot(null, XPointerRung.None)))

        val incoming = KosyncProgressMapper(converter).toParrot(EPUB_BOOK, remote("garbage"))

        assertNull(incoming.snapshot)
        assertEquals(XPointerRung.None, incoming.rung)
    }

    @Test
    fun `an epub that cannot be read on the way in is no position`() = runTest {
        val converter = FakeConverter(toParrotAnswer = failedAnswer())

        assertNull(KosyncProgressMapper(converter).toParrot(EPUB_BOOK, remote("/body/DocFragment[1]/body")).snapshot)
    }

    @Test
    fun `an epub without a file on this device is no position and the converter is not asked`() = runTest {
        val converter = FakeConverter()

        val incoming = KosyncProgressMapper(converter).toParrot(EPUB_BOOK.copy(filePath = null), remote("/body/DocFragment[1]/body"))

        assertNull(incoming.snapshot)
        assertEquals(emptyList(), converter.toParrotCalls)
    }
}
