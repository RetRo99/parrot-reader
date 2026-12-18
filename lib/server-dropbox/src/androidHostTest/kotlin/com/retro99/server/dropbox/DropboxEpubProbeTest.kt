package com.retro99.server.dropbox

import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The zip is read through Range reads only: the end of the file, then the few entries it needs. */
class DropboxEpubProbeTest {
    private fun be16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun be32(v: Int) = be16(v shr 16) + be16(v and 0xFFFF)
    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun le24(v: Int) = le16(v and 0xFFFF) + byteArrayOf((v shr 16).toByte())
    private fun filler(n: Int = 3000) = Random(1).nextBytes(n)

    /** A JPEG that starts as a real one: SOI, a JFIF segment, the frame header with the size, then noise. */
    private fun jpegOf(w: Int, h: Int) = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + be16(16) + "JFIF".toByteArray() +
        byteArrayOf(0, 1, 1, 0, 0, 1, 0, 1, 0, 0, 0xFF.toByte(), 0xC0.toByte()) + be16(17) + byteArrayOf(8) + be16(h) + be16(w) + byteArrayOf(3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1) + filler()
    private fun pngOf(w: Int, h: Int) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + be32(13) + "IHDR".toByteArray() + be32(w) + be32(h) + byteArrayOf(8, 6, 0, 0, 0, 0, 0, 0, 0) + filler()
    private fun gifOf(w: Int, h: Int) = "GIF89a".toByteArray() + le16(w) + le16(h) + byteArrayOf(0, 0, 0) + filler()
    private fun webpOf(w: Int, h: Int) = "RIFF".toByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBPVP8X".toByteArray() + byteArrayOf(10, 0, 0, 0, 0, 0, 0, 0) + le24(w - 1) + le24(h - 1) + filler()

    private val jpeg = jpegOf(600, 800)
    private val container = """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
    private fun opf(cover: String = """<item id="cover-img" href="images/cover%201.jpg" media-type="image/jpeg" properties="cover-image"/>""", extra: String = "") =
        """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
        <dc:title id="t">Tom &amp; Jerry</dc:title><dc:creator>Ann Author</dc:creator><dc:creator>Second</dc:creator>
        <dc:description>&lt;p&gt;A tale.&lt;/p&gt;</dc:description>$extra</metadata><manifest>$cover<item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>"""

    private class Part(val name: String, val bytes: ByteArray, val stored: Boolean)

    private fun zip(parts: List<Part>, comment: String? = null): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            comment?.let { z.setComment(it) }
            parts.forEach { p ->
                val entry = ZipEntry(p.name)
                if (p.stored) {
                    entry.method = ZipEntry.STORED
                    entry.size = p.bytes.size.toLong()
                    entry.compressedSize = p.bytes.size.toLong()
                    entry.crc = java.util.zip.CRC32().also { it.update(p.bytes) }.value
                }
                z.putNextEntry(entry)
                z.write(p.bytes)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun book(
        opf: String = opf(),
        coverStored: Boolean = true,
        cover: ByteArray? = jpeg,
        padding: Int = 400_000,
        comment: String? = null,
        extra: List<Part> = emptyList(),
    ): ByteArray = zip(
        buildList {
            add(Part("mimetype", "application/epub+zip".toByteArray(), true))
            add(Part("META-INF/container.xml", container.toByteArray(), false))
            add(Part("OEBPS/content.opf", opf.toByteArray(), false))
            if (cover != null) add(Part("OEBPS/images/cover 1.jpg", cover, coverStored))
            // the body of the book: never read
            add(Part("OEBPS/chapter.bin", Random(2).nextBytes(padding), true))
            addAll(extra)
        },
        comment,
    )

    /** Serves slices of [bytes] and remembers every ask. */
    private class Ranges(val bytes: ByteArray) : DropboxRangeReader {
        val asks = mutableListOf<LongRange>()
        var shortBy = 0
        var fail: Throwable? = null
        override suspend fun read(first: Long, last: Long): ByteArray {
            fail?.let { throw it }
            asks += first..last
            val end = minOf(last, bytes.size - 1L)
            return bytes.copyOfRange(first.toInt(), end.toInt() + 1).let { it.copyOf(it.size - shortBy) }
        }
        val total get() = asks.sumOf { it.last - it.first + 1 }
    }

    private suspend fun probe(bytes: ByteArray, ranges: Ranges = Ranges(bytes)) = DropboxEpubProbe(bytes.size.toLong(), ranges).read()

    @Test
    fun `title author description and a stored cover come from a few small reads`() = runTest {
        val bytes = book()
        val ranges = Ranges(bytes)
        val found = assertIs<DropboxProbeResult.Found>(probe(bytes, ranges))
        assertEquals("Tom & Jerry", found.title)
        assertEquals("Ann Author", found.author)
        assertEquals("A tale.", found.description)
        assertContentEquals(jpeg, found.cover)
        assertTrue(ranges.asks.size <= 5, "requests: ${ranges.asks.size}")
        assertTrue(ranges.total < bytes.size / 4, "read ${ranges.total} of ${bytes.size}")
    }

    @Test
    fun `a deflated cover is unpacked`() = runTest {
        val png = pngOf(600, 800) + ByteArray(5000) { 7 }
        val found = assertIs<DropboxProbeResult.Found>(probe(book(coverStored = false, cover = png)))
        assertContentEquals(png, found.cover)
    }

    @Test
    fun `an old style cover meta points at the manifest item`() = runTest {
        val old = opf(cover = """<item id="img" href="images/cover%201.jpg" media-type="image/jpeg"/>""", extra = """<meta name="cover" content="img"/>""")
        assertContentEquals(jpeg, assertIs<DropboxProbeResult.Found>(probe(book(opf = old))).cover)
    }

    @Test
    fun `no cover in the package gives the title and no cover`() = runTest {
        val none = opf(cover = "")
        val found = assertIs<DropboxProbeResult.Found>(probe(book(opf = none, cover = null)))
        assertEquals("Tom & Jerry", found.title)
        assertNull(found.cover)
    }

    @Test
    fun `a cover entry the package names but the zip lacks gives the title and no cover`() = runTest {
        val found = assertIs<DropboxProbeResult.Found>(probe(book(cover = null)))
        assertNull(found.cover)
    }

    @Test
    fun `a cover over 5 MB is not read`() = runTest {
        val big = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + Random(3).nextBytes(5 * 1024 * 1024 + 10)
        val bytes = book(cover = big, padding = 10)
        val ranges = Ranges(bytes)
        val found = assertIs<DropboxProbeResult.Found>(probe(bytes, ranges))
        assertNull(found.cover)
        assertEquals("Tom & Jerry", found.title)
        assertTrue(ranges.total < 1_000_000, "read ${ranges.total}")
    }

    @Test
    fun `a cover that is not a picture is dropped`() = runTest {
        val found = assertIs<DropboxProbeResult.Found>(probe(book(cover = Random(4).nextBytes(500).also { it[0] = 1 })))
        assertNull(found.cover)
    }

    @Test
    fun `a comment after the directory does not hide the end record`() = runTest {
        val found = assertIs<DropboxProbeResult.Found>(probe(book(comment = "x".repeat(3000))))
        assertEquals("Ann Author", found.author)
    }

    @Test
    fun `a ZIP64 archive is refused`() = runTest {
        val plain = book(padding = 100)
        val endAt = plain.size - 22
        val zip64End = ByteArray(56).also {
            it[0] = 0x50; it[1] = 0x4b; it[2] = 0x06; it[3] = 0x06
        }
        val locator = ByteArray(20).also {
            it[0] = 0x50; it[1] = 0x4b; it[2] = 0x06; it[3] = 0x07
            var at = endAt.toLong()
            for (i in 0 until 8) { it[8 + i] = (at and 0xFF).toByte(); at = at shr 8 }
        }
        val bytes = plain.copyOf(endAt) + zip64End + locator + plain.copyOfRange(endAt, plain.size)
        val result = probe(bytes)
        assertEquals(DropboxProbeSkip.Zip64, assertIs<DropboxProbeResult.Skip>(result).reason)
    }

    @Test
    fun `a directory that does not fit the capped tail is refused without reading more`() = runTest {
        val many = (0 until 3000).map { Part("OEBPS/text/part-number-$it.xhtml", ByteArray(2), true) }
        val bytes = book(padding = 10, extra = many)
        val ranges = Ranges(bytes)
        val result = probe(bytes, ranges)
        assertEquals(DropboxProbeSkip.DirectoryOutsideTail, assertIs<DropboxProbeResult.Skip>(result).reason)
        assertTrue(ranges.asks.all { it.last - it.first + 1 <= 65_558 })
    }

    @Test
    fun `bytes that are not a zip are skipped`() = runTest {
        val result = probe(Random(5).nextBytes(200_000))
        assertIs<DropboxProbeResult.Skip>(result)
    }

    @Test
    fun `a zip without a package is skipped`() = runTest {
        val bytes = zip(listOf(Part("readme.txt", "hi".toByteArray(), false)))
        assertEquals(DropboxProbeSkip.NoPackage, assertIs<DropboxProbeResult.Skip>(probe(bytes)).reason)
    }

    @Test
    fun `a short answer is an error of the read and not a quiet skip`() = runTest {
        val bytes = book()
        val ranges = Ranges(bytes).also { it.shortBy = 5 }
        assertFailsWith<DropboxException.Http> { probe(bytes, ranges) }
    }

    @Test
    fun `an error of Dropbox is passed on`() = runTest {
        val bytes = book()
        val ranges = Ranges(bytes).also { it.fail = DropboxException.Network() }
        assertFailsWith<DropboxException.Network> { probe(bytes, ranges) }
    }

    @Test
    fun `cancellation is never swallowed`() = runTest {
        val bytes = book()
        val ranges = Ranges(bytes).also { it.fail = CancellationException("stop") }
        assertFailsWith<CancellationException> { probe(bytes, ranges) }
    }

    @Test
    fun `a small file is read in one go`() = runTest {
        val bytes = book(padding = 10, cover = jpeg.copyOf(500))
        val ranges = Ranges(bytes)
        probe(bytes, ranges)
        assertEquals(1, ranges.asks.size)
    }

    private suspend fun coverOf(picture: ByteArray) = assertIs<DropboxProbeResult.Found>(probe(book(cover = picture, padding = 10)))

    @Test
    fun `real sized covers of every accepted format pass`() = runTest {
        listOf(jpegOf(4000, 6000), pngOf(3000, 4500), gifOf(600, 800), webpOf(2000, 3000), jpegOf(10_000, 5_000)).forEach {
            assertContentEquals(it, coverOf(it).cover)
        }
    }

    @Test
    fun `a small picture declaring a huge size is refused and the book keeps its title`() = runTest {
        listOf(jpegOf(30_000, 30_000), pngOf(60_000, 40_000), pngOf(Int.MAX_VALUE, 1), gifOf(60_000, 60_000), webpOf(16_000_000, 16_000_000)).forEach {
            val found = coverOf(it)
            assertNull(found.cover)
            assertEquals("Tom & Jerry", found.title)
        }
    }

    @Test
    fun `a cover over the pixel limit is refused even when each side is modest`() = runTest {
        assertNull(coverOf(pngOf(9_000, 9_000)).cover)
        assertNull(coverOf(jpegOf(9_000, 9_000)).cover)
    }

    @Test
    fun `a picture with a missing or truncated header is refused`() = runTest {
        val png = pngOf(600, 800)
        val jpg = jpegOf(600, 800)
        listOf(
            png.copyOf(14), png.copyOf(20), png.copyOfRange(0, 12) + "XXXX".toByteArray() + png.copyOfRange(16, png.size),
            jpg.copyOf(13), jpg.copyOf(24), byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + filler(),
            gifOf(1, 1).copyOf(8), webpOf(1, 1).copyOf(20),
            pngOf(0, 800), jpegOf(600, 0),
        ).forEach { assertNull(coverOf(it).cover) }
    }
}
