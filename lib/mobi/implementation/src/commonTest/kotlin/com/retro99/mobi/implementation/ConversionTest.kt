package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiFile
import com.retro99.mobi.api.MobiFormat
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConversionTest {
    private val html = "<html><head><guide></guide></head><body><h1>One</h1><p>The first chapter, the words and the rest.</p>" +
        "<mbp:pagebreak/><h1>Two</h1><p>The second chapter.</p></body></html>"

    private fun allText(e: TestEpub) = e.names.filter { it.endsWith(".xhtml") && "nav" !in it }.joinToString(" ") { e.text(it) }

    private fun assertTwoChapters(input: ByteArray) {
        val e = epub(input)
        val text = allText(e)
        assertContains(text, "The first chapter, the words and the rest.")
        assertContains(text, "The second chapter.")
        assertEquals(2, e.names.count { Regex("OEBPS/s\\d+\\.xhtml").matches(it) })
    }

    @Test
    fun `MOBI6 with no compression`() = assertTwoChapters(TestBooks.mobi6(html, TestBooks.Packing.None))

    @Test
    fun `MOBI6 with PalmDOC`() = assertTwoChapters(TestBooks.mobi6(html, TestBooks.Packing.PalmDoc))

    @Test
    fun `MOBI6 with HUFF and CDIC`() = assertTwoChapters(TestBooks.mobi6(html, TestBooks.Packing.Huff))

    @Test
    fun `long text crosses records in each compression`() {
        val long = "<html><body>" + "<p>The same sentence again, and the chapter goes on.</p>".repeat(400) + "</body></html>"
        for (p in TestBooks.Packing.entries) assertEquals(400, Regex("the chapter goes on").findAll(allText(epub(TestBooks.mobi6(long, p)))).count(), p.name)
    }

    @Test
    fun `KF8 chapters and contents`() {
        val input = TestBooks.kf8(listOf("<p>Alpha</p>", "<p>Beta</p>"), toc = listOf("First" to 0, "Second" to 1))
        val c = converted(input)
        assertEquals(MobiFormat.Kf8, c.metadata.format)
        val e = TestEpub(c.epub)
        assertContains(e.text("OEBPS/s0001.xhtml"), "Alpha")
        assertContains(e.text("OEBPS/s0002.xhtml"), "Beta")
        assertContains(e.text("OEBPS/nav.xhtml"), "<a href=\"s0002.xhtml\">Second</a>")
    }

    // The spike lost every KF8 stylesheet while each automated check passed.
    @Test
    fun `stylesheets fonts and images arrive and are linked`() {
        val chapter = "<link rel=\"stylesheet\" type=\"text/css\" href=\"kindle:flow:0001?mime=text/css\"/><p>Text</p><img src=\"kindle:embed:0001?mime=image/jpeg\"/>"
        val font = TestBooks.font(TestBooks.FONT_BYTES, zlib = true, xorKey = ByteArray(16) { (it * 7).toByte() })
        val input = TestBooks.kf8(listOf(chapter), flows = listOf(TestBooks.CSS), resources = listOf(TestBooks.JPEG, font))
        val e = epub(input)
        val page = e.text("OEBPS/s0001.xhtml")
        assertContains(page, "href=\"res/flow0001.css\"")
        assertContains(page, "src=\"res/r00000.jpg\"")
        val css = e.text("OEBPS/res/flow0001.css")
        assertContains(css, "url(r00000.jpg)")
        assertContains(css, "url(r00001.ttf)")
        assertContentEquals(TestBooks.JPEG, e.entries.first { it.name == "OEBPS/res/r00000.jpg" }.body)
        assertContentEquals(TestBooks.FONT_BYTES, e.entries.first { it.name == "OEBPS/res/r00001.ttf" }.body)
        val opf = e.text("OEBPS/content.opf")
        for (path in listOf("res/flow0001.css", "res/r00000.jpg", "res/r00001.ttf")) assertContains(opf, "href=\"$path\"")
    }

    @Test
    fun `fonts in each form decode`() {
        val forms = listOf(
            TestBooks.font(TestBooks.FONT_BYTES, zlib = false, xorKey = null),
            TestBooks.font(TestBooks.FONT_BYTES, zlib = true, xorKey = null),
            TestBooks.font(TestBooks.FONT_BYTES, zlib = false, xorKey = ByteArray(16) { 9 }),
            TestBooks.font(TestBooks.FONT_BYTES, zlib = true, xorKey = ByteArray(20) { (it + 1).toByte() }),
        )
        for (f in forms) {
            val linked = epub(TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/><p>x</p>"), flows = listOf("@font-face { src: url(kindle:embed:0001) }"), resources = listOf(f)))
            assertContentEquals(TestBooks.FONT_BYTES, linked.entries.first { it.name.endsWith(".ttf") }.body)
        }
    }

    @Test
    fun `a font that will not decode loses its rule and leaves the rest`() {
        val bad = TestBooks.font(TestBooks.FONT_BYTES, zlib = true, xorKey = null).copyOf(40)
        val e = epub(TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/><p>x</p>"), flows = listOf("@font-face { src: url(kindle:embed:0001) } p { color: red }"), resources = listOf(bad)))
        val css = e.text("OEBPS/res/flow0001.css")
        assertFalse("font-face" in css)
        assertContains(css, "color: red")
    }

    @Test
    fun `a flow naming itself does not recurse`() {
        val e = epub(TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/><p>x</p>"), flows = listOf("@import url(kindle:flow:0001?mime=text/css); p { color: red }")))
        assertContains(e.text("OEBPS/res/flow0001.css"), "color: red")
    }

    private fun kf8Records() = TestBooks.records(TestBooks.kf8(listOf("<p>From the KF8 half</p>")))

    @Test
    fun `dual file takes KF8`() {
        val c = converted(TestBooks.dual(html, kf8Records()))
        assertEquals(MobiFormat.Dual, c.metadata.format)
        assertContains(allText(TestEpub(c.epub)), "From the KF8 half")
    }

    @Test
    fun `dual file with a broken KF8 half falls back to MOBI6`() {
        val records = kf8Records().toMutableList()
        val skeleton = records.indexOfFirst { it.size >= 4 && it.decodeToString(0, 4) == "INDX" }
        records[skeleton] = "XXXX".encodeToByteArray() + records[skeleton].copyOfRange(4, records[skeleton].size)
        assertContains(allText(epub(TestBooks.dual(html, records))), "The first chapter")
    }

    @Test
    fun `MOBI6 images and cover`() {
        val body = "<html><body><p>Text</p><img recindex=\"2\" alt=\"pic\"/></body></html>"
        val input = TestBooks.mobi6(body, resources = listOf(TestBooks.JPEG, TestBooks.PNG))
        val c = converted(input)
        assertTrue(c.metadata.hasCover)
        val e = TestEpub(c.epub)
        assertContains(e.text("OEBPS/s0001.xhtml"), "src=\"res/r00001.png\"")
        assertContains(e.text("OEBPS/cover.xhtml"), "res/r00000.jpg")
        assertContains(e.text("OEBPS/content.opf"), "cover-image")
    }

    @Test
    fun `metadata comes from EXTH`() {
        val input = TestBooks.kf8(
            listOf("<p>x</p>"),
            exth = listOf(100 to "First Author".encodeToByteArray(), 100 to "Second Author".encodeToByteArray(), 503 to "The Long Title".encodeToByteArray(), 524 to "sl".encodeToByteArray(), 101 to "Press".encodeToByteArray()),
        )
        val m = converted(input).metadata
        assertEquals("The Long Title", m.title)
        assertEquals(listOf("First Author", "Second Author"), m.creators)
        assertEquals("sl", m.language)
        assertEquals("Press", m.publisher)
        assertTrue(m.identifier.startsWith("urn:mobi:"))
    }

    @Test
    fun `the EPUB is laid out as readers expect`() {
        val e = epub(TestBooks.mobi6(html))
        val first = e.entries.first()
        assertEquals("mimetype", first.name)
        assertEquals(0, first.method)
        assertEquals("application/epub+zip", first.body.decodeToString())
        assertTrue(e.entries.drop(1).all { it.method == 8 }, "all but mimetype deflated")
    }

    @Test
    fun `same input gives the same bytes`() {
        val input = TestBooks.kf8(listOf("<p>Alpha</p>", "<p>Beta</p>"), flows = listOf(TestBooks.CSS), resources = listOf(TestBooks.JPEG))
        assertContentEquals(converted(input).epub, converted(input.copyOf()).epub)
        val other = TestBooks.kf8(listOf("<p>Alpha</p>", "<p>Betb</p>"), flows = listOf(TestBooks.CSS), resources = listOf(TestBooks.JPEG))
        assertFalse(converted(input).metadata.identifier == converted(other).metadata.identifier)
    }

    @Test
    fun `dates in the archive are fixed`() {
        val a = converted(TestBooks.mobi6(html)).epub
        assertEquals(0x21, a[12].toInt() and 255)
        assertEquals(0, a[13].toInt())
    }

    @Test
    fun `a text file that starts CONT is no KFX`() {
        assertRefused(MobiFailure.NotMobi, ("CONTENTS of this book\n" + "Chapter\n".repeat(50)).encodeToByteArray())
        assertRefused(MobiFailure.Unsupported, KFX_HEADER + ByteArray(100))
    }

    @Test
    fun `characters XML forbids do not reach the metadata`() {
        val title = 503 to "A\uFFFEB\uFFFFC".encodeToByteArray()
        val book = epub(TestBooks.mobi6(html, exth = listOf(title, 100 to "\uFFFEWriter\uFFFF".encodeToByteArray())))
        val opf = book.text("OEBPS/content.opf")
        assertContains(opf, "<dc:title>ABC</dc:title>")
        assertContains(opf, "<dc:creator>Writer</dc:creator>")
        assertFalse(book.text("OEBPS/nav.xhtml").contains('\uFFFF'))
    }

    @Test
    fun `a title of nothing XML allows is no title`() {
        val opf = epub(TestBooks.mobi6(html, exth = listOf(503 to "\uFFFE\uFFFF".encodeToByteArray()))).text("OEBPS/content.opf")
        assertContains(opf, "<dc:title>Untitled</dc:title>")
    }

    @Test
    fun `the date reaches the OPF when it is one`() {
        fun date(s: String) = Regex("<dc:date>(.*)</dc:date>").find(epub(TestBooks.mobi6(html, exth = listOf(106 to s.encodeToByteArray()))).text("OEBPS/content.opf"))?.groupValues?.get(1)
        assertEquals("2011-05-03", date("2011-05-03T00:00:00+00:00"))
        assertEquals("1813", date("1813"))
        assertEquals("1813-01", date("1813-01"))
        assertEquals(null, date("Sat, 3 May 2011"))
        assertEquals(null, date("2011-13-45"))
        assertEquals(null, date(""))
        assertFalse(epub(TestBooks.mobi6(html)).text("OEBPS/content.opf").contains("dc:date"))
    }

    @Test
    fun `a font with a wrong checksum is lost and the book is not`() {
        val font = TestBooks.font(TestBooks.FONT_BYTES, true, null).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        val css = "@font-face { font-family: x; src: url(kindle:embed:0001?mime=font/ttf) } p { margin: 0 }"
        val book = epub(TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/><p>Words</p>"), flows = listOf(css), resources = listOf(font)))
        assertEquals(0, book.names.count { it.endsWith(".ttf") })
        assertContains(book.text("OEBPS/s0001.xhtml"), "Words")
    }

    @Test
    fun `header detection`() {
        fun head(b: ByteArray) = b.copyOf(minOf(b.size, MobiFile.HEADER_BYTES))
        assertTrue(MobiFile.isMobiFamily(head(TestBooks.mobi6(html))))
        assertTrue(MobiFile.isMobiFamily(head(TestBooks.pdb(listOf(ByteArray(8)), "TEXtREAd"))))
        assertTrue(MobiFile.isMobiFamily(head("TPZ0xxx".encodeToByteArray())))
        assertTrue(MobiFile.isMobiFamily(head(KFX_HEADER)))
        assertFalse(MobiFile.isMobiFamily(head("CONTENTS of this book\nChapter 1\n".encodeToByteArray())))
        assertFalse(MobiFile.isMobiFamily(head("CONT".encodeToByteArray() + ByteArray(1) + byteArrayOf(9))))
        assertTrue(MobiFile.isMobiFamily(head(byteArrayOf(0xea.toByte()) + "DRMION".encodeToByteArray() + byteArrayOf(0xee.toByte()))))
        assertFalse(MobiFile.isMobiFamily(head("%PDF-1.7".encodeToByteArray())))
        assertFalse(MobiFile.isMobiFamily(ByteArray(0)))
        assertFalse(MobiFile.isMobiFamily(ByteArray(100)))
    }

    @Test
    fun `refused formats`() {
        val drmion = byteArrayOf(0xea.toByte()) + "DRMION".encodeToByteArray() + byteArrayOf(0xee.toByte())
        assertRefused(MobiFailure.Drm, TestBooks.mobi6(html, encryption = 1))
        assertRefused(MobiFailure.Drm, TestBooks.mobi6(html, encryption = 2))
        assertRefused(MobiFailure.Drm, "TPZ0".encodeToByteArray() + ByteArray(200))
        assertRefused(MobiFailure.Drm, drmion + ByteArray(200))
        assertRefused(MobiFailure.Unsupported, KFX_HEADER + ByteArray(200))
        assertRefused(MobiFailure.Unsupported, TestBooks.pdb(listOf(ByteArray(16)), "TEXtREAd"))
        assertRefused(MobiFailure.NotMobi, ByteArray(0))
        assertRefused(MobiFailure.NotMobi, ByteArray(500))
        assertRefused(MobiFailure.NotMobi, "PK".encodeToByteArray() + ByteArray(500))
    }

    @Test
    fun `an encrypted KF8 half is refused and not fallen back from`() {
        val records = kf8Records().toMutableList()
        records[0] = records[0].copyOf().also { it[13] = 2 }
        assertRefused(MobiFailure.Drm, TestBooks.dual(html, records))
    }

    @Test
    fun `fixed layout is refused`() =
        assertRefused(MobiFailure.Unsupported, TestBooks.mobi6(html, exth = listOf(122 to "true".encodeToByteArray())))

    @Test
    fun `reflowable marked false is not refused`() = assertTwoChapters(TestBooks.mobi6(html, exth = listOf(122 to "false".encodeToByteArray())))

    @Test
    fun `dictionaries are refused`() {
        val records = TestBooks.records(TestBooks.mobi6(html)).toMutableList()
        records[0] = TestBooks.record0(2, 1, 10, 6, orthographic = 3)
        assertRefused(MobiFailure.Unsupported, TestBooks.pdb(records))
    }

    // Pro Git's KF8 half: kindlegen fills this field in books that are no dictionaries.
    @Test
    fun `the orthographic field of a KF8 header says nothing`() {
        assertContains(allText(epub(TestBooks.kf8(listOf("<p>Alpha</p>"), orthographic = 367))), "Alpha")
    }

    @Test
    fun `a dictionary is known by its languages too`() {
        assertRefused(MobiFailure.Unsupported, TestBooks.kf8(listOf("<p>Alpha</p>"), exth = listOf(531 to "en".encodeToByteArray())))
    }

    @Test
    fun `print replica is refused`() =
        assertRefused(MobiFailure.Unsupported, TestBooks.mobi6(html, resources = listOf("%PDF-1.4 pages".encodeToByteArray())))

    @Test
    fun `an unknown compression is refused`() {
        val records = TestBooks.records(TestBooks.mobi6(html)).toMutableList()
        records[0] = records[0].copyOf().also { it[1] = 9 }
        assertRefused(MobiFailure.Unsupported, TestBooks.pdb(records))
    }

    @Test
    fun `a cut inside the last record is seen`() {
        val book = TestBooks.mobi6(html)
        assertRefused(MobiFailure.Corrupt, book.copyOf(book.size - 1))
        val noMarker = TestBooks.records(book).let { records ->
            book.copyOf(book.size - TestBooks.EOF.size).also { assertTrue(records.isNotEmpty()) }
        }
        assertRefused(MobiFailure.Corrupt, noMarker)
    }

    // Six of the real test books: an old maker ended the file at the last text record.
    @Test
    fun `a book that ends at its last text record converts`() {
        val book = TestBooks.pdb(TestBooks.records(TestBooks.mobi6(html)), closed = false)
        assertTrue(convertMobi(book) is com.retro99.mobi.api.MobiConversion.Converted)
    }

    @Test
    fun `a cut in such a last text record is seen`() {
        val book = TestBooks.pdb(TestBooks.records(TestBooks.mobi6(html)), closed = false)
        assertRefused(MobiFailure.Corrupt, book.copyOf(book.size - 2))
    }

    @Test
    fun `a file with pictures and no closing marker is refused`() {
        val records = TestBooks.records(TestBooks.mobi6(html, resources = listOf(TestBooks.JPEG)))
        assertRefused(MobiFailure.Corrupt, TestBooks.pdb(records, closed = false))
    }

    @Test
    fun `truncated files are refused whole`() {
        for (book in listOf(TestBooks.mobi6(html, resources = listOf(TestBooks.JPEG)), TestBooks.kf8(listOf("<p>x</p>"), toc = listOf("One" to 0)))) {
            for (percent in listOf(1, 10, 50, 90, 99)) {
                val r = convertMobi(book.copyOf(book.size * percent / 100))
                assertFalse(r is com.retro99.mobi.api.MobiConversion.Converted, "converted at $percent%")
            }
        }
    }

    private companion object {
        // Container magic, version 2, header length 18, container info at 18, 40 bytes long. All little-endian.
        val KFX_HEADER = "CONT".encodeToByteArray() + byteArrayOf(2, 0, 18, 0, 0, 0, 18, 0, 0, 0, 40, 0, 0, 0)
    }
}
