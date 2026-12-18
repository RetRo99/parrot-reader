package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiLimits
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LimitsTest {
    @Test
    fun `input size`() = assertRefused(MobiFailure.TooLarge, ByteArray(MobiLimits.MAX_INPUT_BYTES + 1))

    @Test
    fun `record count`() {
        val w = W().zeros(60).text("BOOKMOBI").zeros(8).u16(MobiLimits.MAX_RECORDS + 1).zeros(100)
        assertRefused(MobiFailure.TooLarge, w.array())
    }

    // One record of copies that each give ten bytes for two: 14 MB on disk, 70 MB of text.
    @Test
    fun `decompressed text size`() {
        val packed = ByteArray(14 * 1024 * 1024) { if (it < 10) 'a'.code.toByte() else if (it % 2 == 0) 0x80.toByte() else ((10 shl 3) or 7).toByte() }
        val r0 = TestBooks.record0(2, 1, 0, 6, resourceStart = 2)
        assertRefused(MobiFailure.TooLarge, TestBooks.pdb(listOf(r0, packed)))
    }

    // Each entry names the one before it twice: small on disk, doubling at every level.
    @Test
    fun `HUFF dictionary that unfolds without end`() {
        val bits = 14
        val size = 1 shl bits
        fun code(c: Int) = size - 1 - c
        fun encode(codes: List<Int>): ByteArray {
            val out = W()
            var buffer = 0L
            var count = 0
            for (c in codes) {
                buffer = (buffer shl bits) or code(c).toLong()
                count += bits
                while (count >= 8) { count -= 8; out.u8(((buffer ushr count) and 255).toInt()) }
                buffer = buffer and ((1L shl count) - 1)
            }
            if (count > 0) out.u8(((buffer shl (8 - count)) and 255).toInt())
            return out.array()
        }
        val (_, tables) = TestBooks.huffRecords(listOf("x".encodeToByteArray()), emptyList())
        val offsets = W()
        val body = W()
        for (i in 0 until 1024) {
            offsets.u16(2048 + body.size)
            if (i == 0) {
                body.u16(0x8000 or 1000).zeros(1000)
            } else {
                // A record of 32 copies of entry i - 1, unexpanded.
                val v = encode(List(32) { i - 1 })
                body.u16(v.size).bytes(v)
                if (body.size % 2 != 0) body.u8(0)
            }
        }
        val cdic = W().text("CDIC").u32(16).u32(size).u32(10).bytes(offsets.array()).bytes(body.array()).array()
        val text = encode(List(16) { 5 })
        val r0 = TestBooks.record0(17480, 1, 0, 6, resourceStart = 2, huffcdic = 2, numHuffcdic = 2)
        val refused = convertMobi(TestBooks.pdb(listOf(r0, text, tables[0], cdic)))
        assertIs<MobiConversion.Failed>(refused)
        assertTrue(refused.failure == MobiFailure.TooLarge || refused.failure == MobiFailure.Corrupt, refused.toString())
    }

    @Test
    fun `HUFF recursion`() {
        val (_, tables) = TestBooks.huffRecords(listOf("x".encodeToByteArray()), emptyList())
        val offsets = W()
        val body = W()
        // Entry i names entry i + 1, past the nesting limit.
        for (i in 0 until 1024) {
            offsets.u16(2048 + body.size)
            val c = (1 shl 14) - 1 - minOf(i + 1, 1023)
            body.u16(2).u16(c shl 2)
        }
        val cdic = W().text("CDIC").u32(16).u32(1 shl 14).u32(10).bytes(offsets.array()).bytes(body.array()).array()
        val text = W().u16(((1 shl 14) - 1) shl 2).array()
        val r0 = TestBooks.record0(17480, 1, 0, 6, resourceStart = 2, huffcdic = 2, numHuffcdic = 2)
        assertRefused(MobiFailure.Corrupt, TestBooks.pdb(listOf(r0, text, tables[0], cdic)))
    }

    @Test
    fun `single resource size`() {
        val big = ByteArray(MobiLimits.MAX_RESOURCE_BYTES + 1).also { TestBooks.JPEG.copyInto(it) }
        assertRefused(MobiFailure.TooLarge, TestBooks.mobi6("<html><body><img recindex=\"1\"/></body></html>", resources = listOf(big)))
    }

    @Test
    fun `inflate output of one font`() {
        val font = TestBooks.font(ByteArray(MobiLimits.MAX_RESOURCE_BYTES + 1), zlib = true, xorKey = null)
        assertRefused(MobiFailure.TooLarge, TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/>"), flows = listOf("@font-face { src: url(kindle:embed:0001) }"), resources = listOf(font)))
    }

    @Test
    fun `inflate output of all fonts together`() {
        val font = TestBooks.font(ByteArray(MobiLimits.MAX_RESOURCE_BYTES - 1), zlib = true, xorKey = null)
        val count = MobiLimits.MAX_INFLATED_BYTES / MobiLimits.MAX_RESOURCE_BYTES + 2
        val urls = (1..count).joinToString(" ") { "@font-face { src: url(kindle:embed:000${it.toString(32).uppercase()}) }" }
        assertRefused(MobiFailure.TooLarge, TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/>"), flows = listOf(urls), resources = List(count) { font }))
    }

    @Test
    fun `flows nested past the limit`() {
        val n = MobiLimits.MAX_NESTING + 3
        val flows = (1..n).map { "@import url(kindle:flow:" + (it + 1).toString(32).uppercase().padStart(4, '0') + "?mime=text/css);" }
        assertRefused(MobiFailure.Corrupt, TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/>"), flows = flows))
    }

    // A real book's flows sit side by side; many of them is no reason to refuse.
    @Test
    fun `many flows side by side convert`() {
        val n = MobiLimits.MAX_NESTING * 3
        val links = (1..n).joinToString("") { "<link rel=\"stylesheet\" href=\"kindle:flow:" + it.toString(32).uppercase().padStart(4, '0') + "?mime=text/css\"/>" }
        val e = epub(TestBooks.kf8(listOf(links), flows = List(n) { "p { margin: ${it}px }" }))
        assertEquals(n, e.names.count { it.endsWith(".css") })
    }

    @Test
    fun `contents that loop only lose the contents`() {
        // A deep run of nested blockquotes in a MOBI6 contents page stays within the limit.
        val nest = (1..200).joinToString("") { "<blockquote><a filepos=\"0\">Item $it</a>" }
        val html = "<html><head><guide><reference type=\"toc\" filepos=\"0\"/></guide></head><body>$nest</body></html>"
        val nav = epub(TestBooks.mobi6(html, TestBooks.Packing.None)).text("OEBPS/nav.xhtml")
        assertContains(nav, "Item 200")
        assertTrue(Regex("<ol>").findAll(nav).count() <= MobiLimits.MAX_NESTING + 2)
    }

    @Test
    fun `very deep nesting does not overflow`() {
        val html = "<html><body>" + "<div>".repeat(100_000) + "text" + "</div>".repeat(100_000) + "</body></html>"
        convertMobi(TestBooks.mobi6(html, TestBooks.Packing.None))
    }

    @Test
    fun `HUFF dictionary of one slice named over and over`() =
        assertRefused(MobiFailure.TooLarge, hugeDictionary(), "HUFF dictionary")

    @Test
    fun `HUFF dictionary of a million empty entries`() =
        assertRefused(MobiFailure.TooLarge, TestBooks.sameSliceDictionary(1 shl 20, 0), "HUFF dictionary")

    @Test
    fun `FDST that claims more entries than its record holds loses the flows only`() =
        assertContains(epub(hugeFdst()).names, "OEBPS/s0001.xhtml")

    @Test
    fun `TAGX longer than its record`() = assertRefused(MobiFailure.Corrupt, hugeTagx(), "TAGX")

    @Test
    fun `TAGX of too many tags`() = assertRefused(MobiFailure.TooLarge, TestBooks.indexBomb(1, tags = MobiLimits.MAX_INDEX_TAGS), "tags")

    @Test
    fun `index entries sharing one offset`() = assertRefused(MobiFailure.TooLarge, tooManyEntries(), "Index")

    @Test
    fun `index values`() = assertRefused(MobiFailure.TooLarge, tooManyValues(), "Index")

    @Test
    fun `index strings`() = assertRefused(MobiFailure.TooLarge, TestBooks.indexBomb(1, cncxStrings = MobiLimits.MAX_INDEX_VALUES + 1), "Index")

    @Test
    fun `sections past the EPUB's file limit`() = assertRefused(MobiFailure.TooLarge, tooManySections(), "sections")

    @Test
    fun `files past the EPUB's file limit`() = assertRefused(MobiFailure.TooLarge, tooManyFiles(), "files")

    // Over 9,999 the numbers get wider: links to s10001 must live, and the ZIP's count must hold.
    @Test
    fun `ten thousand sections keep their links`() {
        val count = 10_001
        val head = "<html><body><a filepos=\"0000000000\">last</a>"
        val tail = "<mbp:pagebreak/><p>x</p>".repeat(count - 1)
        val last = head.length + tail.length - "<mbp:pagebreak/><p>x</p>".length
        val html = head.replace("0000000000", last.toString().padStart(10, '0')) + tail + "</body></html>"
        val book = epub(TestBooks.mobi6(html, TestBooks.Packing.None))
        assertContains(book.text("OEBPS/s0001.xhtml"), "href=\"s10001.xhtml#filepos$last\"")
        assertContains(book.names, "OEBPS/s10001.xhtml")
        assertEquals(book.names.size, book.directoryCount)
    }

    @Test
    fun `text moved while putting fragments together`() =
        assertRefused(MobiFailure.TooLarge, TestBooks.manyFragments(4 * 1024 * 1024, 1100), "Too many fragments")

    // convertToEpub, not convertMobi: an OutOfMemoryError must fail this, not become TooLarge.
    @Test
    fun `thirty MiB of paragraphs in one section is refused before any parsing`() {
        val e = assertFailsWith<MobiError> { convertToEpub(TestBooks.mobi6("<p>".repeat(10_000_000), TestBooks.Packing.None)) }
        assertEquals(MobiFailure.TooLarge, e.failure)
        assertContains(e.message.orEmpty(), "markup")
    }

    @Test
    fun `a book of many sections inside the markup limit is refused as a whole`() {
        val section = "<p>".repeat((MobiLimits.MAX_SECTION_MARKUP / 2).toInt()) + "<mbp:pagebreak/>"
        val html = section.repeat((MobiLimits.MAX_BOOK_MARKUP / (MobiLimits.MAX_SECTION_MARKUP / 2)).toInt() + 1)
        val e = assertFailsWith<MobiError> { convertToEpub(TestBooks.mobi6(html, TestBooks.Packing.None)) }
        assertEquals(MobiFailure.TooLarge, e.failure)
        assertContains(e.message.orEmpty(), "one book")
    }

    @Test
    fun `attributes without an equals sign count`() = assertRefused(MobiFailure.TooLarge, attributes("<p "), "markup")

    @Test
    fun `attributes behind a quoted bracket count`() = assertRefused(MobiFailure.TooLarge, attributes("<p x=\">\" "), "markup")

    @Test
    fun `a description of nothing but tags is refused`() {
        val exth = listOf(103 to "<p>".repeat(MobiLimits.MAX_SECTION_MARKUP.toInt() + 1).encodeToByteArray())
        assertRefused(MobiFailure.TooLarge, TestBooks.mobi6("<p>One</p>", exth = exth), "markup")
    }

    @Test
    fun `a section just inside the markup limit converts`() {
        val r = convertMobi(TestBooks.mobi6("<p>".repeat(MobiLimits.MAX_SECTION_MARKUP.toInt() - 8), TestBooks.Packing.None))
        assertIs<MobiConversion.Converted>(r)
    }

    @Test
    fun `EXTH records past the limit`() =
        assertRefused(MobiFailure.TooLarge, TestBooks.patched(TestBooks.mobi6("<p>One</p>"), "EXTH", 8, MobiLimits.MAX_EXTH_RECORDS + 1), "EXTH")

    @Test
    fun `filepos targets past the limit`() {
        val html = (1..MobiLimits.MAX_FILEPOS_TARGETS + 1).joinToString("") { "<a filepos=$it></a>" }
        assertRefused(MobiFailure.TooLarge, TestBooks.mobi6(html, TestBooks.Packing.None), "filepos")
    }

    @Test
    fun `a bracket counts wherever it stands`() {
        assertTrue(markupCount("<!a=\"" + "<p>".repeat(1000) + "\">") >= 1000)
    }

    // A formatting tag is built again in every block that follows: the markup says 203, the DOM holds 2,000.
    @Test
    fun `what the parser builds is counted and not only what the markup says`() {
        val report = Report()
        val html = "<div>" + (1..12).joinToString("") { "<b x=$it>" } + "</div>" + "<div>x</div>".repeat(150)
        val doc = parseSection(html, report)
        assertTrue(doc.getAllElements().size > 1500)
        assertTrue(report.markup >= doc.getAllElements().size, "${report.markup}")
    }

    @Test
    fun `record offsets out of order are corrupt`() {
        val file = TestBooks.mobi6("<p>One</p>")
        val second = file.copyOfRange(78 + 8, 78 + 12)
        second.copyInto(file, 78 + 16)
        file[78 + 8 + 3]++
        assertRefused(MobiFailure.Corrupt, file, "order")
    }

    @Test
    fun `a record past the end of the file is corrupt`() {
        val file = TestBooks.mobi6("<p>One</p>")
        W().u32(file.size + 1).array().copyInto(file, 78 + 8)
        assertRefused(MobiFailure.Corrupt, file, "end of file")
    }

    @Test
    fun `copies of records share one budget`() {
        val pdb = Pdb(TestBooks.pdb(listOf(ByteArray(1 shl 20))), Budget())
        val e = assertFailsWith<MobiError> { repeat((MobiLimits.MAX_READ_BYTES shr 20).toInt() + 2) { pdb.record(0) } }
        assertEquals(MobiFailure.TooLarge, e.failure)
    }

    @Test
    fun `everything the EPUB holds shares one budget`() {
        val e = assertFailsWith<MobiError> { Budget().output(MobiLimits.MAX_OUTPUT_BYTES + 1) }
        assertEquals(MobiFailure.TooLarge, e.failure)
        assertContains(e.message.orEmpty(), "EPUB")
    }

    @Test
    fun `a text record count past the file is refused before the text`() {
        val file = TestBooks.mobi6("<p>One</p>")
        val at = (file[78 + 2].toInt() and 255 shl 8) + (file[78 + 3].toInt() and 255) // where record 0 starts
        file[at + 8] = 0xfd.toByte()
        file[at + 9] = 0xe8.toByte()
        assertRefused(MobiFailure.Corrupt, file, "text records")
    }

    @Test
    fun `a long title is cut and the book stays`() {
        val exth = listOf(503 to "T".repeat(5000).encodeToByteArray())
        val c = convertToEpub(TestBooks.mobi6("<p>One</p>", exth = exth))
        assertEquals(MobiLimits.MAX_TITLE_CHARS, c.book.meta.title.length)
    }

    @Test
    fun `a long id is cut at both ends of a link`() {
        val id = fixId("x".repeat(100_000))
        assertTrue(id.length <= 6 * 1024)
        assertEquals(id, fixId("x".repeat(100_000)))
    }

    @Test
    fun `every checkpoint can stop the conversion`() {
        val font = TestBooks.font(TestBooks.FONT_BYTES, zlib = true, xorKey = null)
        val kf8 = TestBooks.kf8(
            List(40) { "<p>Chapter $it</p><link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/>" },
            flows = listOf("@font-face { src: url(kindle:embed:0001) }"),
            resources = listOf(font),
            toc = listOf("One" to 0),
        )
        for (file in listOf(kf8, TestBooks.dual("<p>Old</p>", TestBooks.records(kf8)), TestBooks.mobi6("<p>One</p><mbp:pagebreak/>".repeat(40)))) {
            var ticks = 0
            assertIs<MobiConversion.Converted>(convertMobi(file) { ticks++ })
            assertTrue(ticks >= 40, "$ticks")
            for (stop in 1..ticks) {
                var n = 0
                assertFailsWith<CancellationException> { convertMobi(file) { if (++n == stop) throw CancellationException("stop") } }
            }
        }
    }

    @Test
    fun `markup is counted as the parser would see it`() {
        assertEquals(1, markupCount("plain text, a < b and more words"))
        assertEquals(3, markupCount("<p>some words here</p>")) // a slash can separate attributes
        assertEquals(4, markupCount("<p a b c>"))
        assertEquals(5, markupCount("<p a=\">\" b c>")) // the quoted > does not end the tag
        assertTrue(markupCount("<p a=b=\" c d e>") >= 4) // an unquoted value: the parser sees c, d and e
        assertTrue(markupCount("<title><p a=\"</title><p b=\">\" w x y z") >= 6) // the two readings part at the title
    }

    private fun hugeDictionary() = TestBooks.sameSliceDictionary(1 shl 14, 0x7fff)
    private fun attributes(open: String) =
        TestBooks.mobi6((open + (0 until 100).joinToString(" ") { "a$it" } + ">").repeat((MobiLimits.MAX_SECTION_MARKUP / 100 + 1).toInt()))
    private fun kf8Book() = TestBooks.kf8(listOf("<p>One</p>", "<p>Two</p>"))
    private fun hugeFdst() = TestBooks.patched(kf8Book(), "FDST", 8, 0x7ffffff0)
    private fun hugeTagx() = TestBooks.patched(kf8Book(), "TAGX", 4, 0x7ffffff0)
    private fun tooManyEntries() = TestBooks.indexBomb(MobiLimits.MAX_INDEX_ENTRIES + 1)
    private fun tooManyValues() = TestBooks.indexBomb(MobiLimits.MAX_INDEX_VALUES / (254 * 255) + 2, count = 254, values = 255)
    private fun tooManySections() = TestBooks.mobi6("<mbp:pagebreak/>".repeat(MobiLimits.MAX_EPUB_FILES + 1), TestBooks.Packing.None)
    private fun tooManyFiles(): ByteArray {
        val names = (1..MobiLimits.MAX_EPUB_FILES + 1).joinToString("") { "url(kindle:flow:" + (it + 1).toString(32).uppercase().padStart(4, '0') + "?mime=text/css) " }
        return TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/>"), flows = listOf(names) + List(MobiLimits.MAX_EPUB_FILES + 1) { "" })
    }

    private fun fuzz(name: String, original: ByteArray, seeds: Int) {
        val outcomes = HashMap<String, Int>()
        for (seed in 0 until seeds) {
            val r = Random(seed)
            val b = original.copyOf()
            repeat(1 + r.nextInt(40)) { b[r.nextInt(if (seed % 2 == 0) minOf(2048, b.size) else b.size)] = r.nextInt().toByte() }
            val result = convertMobi(b) // anything but a Converted or a Failed is a crash of the test
            val key = if (result is MobiConversion.Failed) result.failure.name else "converted"
            outcomes[key] = (outcomes[key] ?: 0) + 1
        }
        assertEquals(seeds, outcomes.values.sum(), name)
    }

    @Test
    fun `random damage ends in a book or a refusal`() {
        val text = "<html><body>" + "<h1>Chapter</h1><p>The words of the book, with <a filepos=\"0\">a link</a>.</p>".repeat(30) + "</body></html>"
        fuzz("mobi6", TestBooks.mobi6(text, resources = listOf(TestBooks.JPEG)), 40)
        fuzz("huff", TestBooks.mobi6(text, TestBooks.Packing.Huff), 12)
        fuzz("kf8", TestBooks.kf8(listOf("<p>One</p>", "<p>Two</p>"), flows = listOf(TestBooks.CSS), resources = listOf(TestBooks.JPEG, TestBooks.font(TestBooks.FONT_BYTES, true, null)), toc = listOf("A" to 0, "B" to 1)), 40)
    }

    // Each file reaches its guard whole (the tests above), and random damage around a guard ends well too.
    @Test
    fun `random damage to files built to hit a guard ends in a book or a refusal`() {
        fuzz("dictionary", hugeDictionary(), 8)
        fuzz("fdst", hugeFdst(), 8)
        fuzz("tagx", hugeTagx(), 8)
        fuzz("entries", tooManyEntries(), 8)
        fuzz("values", tooManyValues(), 8)
        fuzz("sections", tooManySections(), 4)
        fuzz("files", tooManyFiles(), 2)
    }
}
