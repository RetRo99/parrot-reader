package com.retro99.epub.implementation

import com.retro99.epub.implementation.narration.NarrationTrack
import com.retro99.epub.implementation.narration.UnitTime
import com.retro99.epub.implementation.narration.buildNarratedEpub
import com.retro99.epub.implementation.narration.testSplit
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** A huge book (3,000 chapters, 2 million words) must not be held in memory whole while the narrated EPUB is written. */
class NarratedEpubMemoryTest {
    private val directory: File = Files.createTempDirectory("narrated-memory").toFile()

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    private fun usedHeapMb(): Long {
        repeat(3) { System.gc(); Thread.sleep(50) }
        val runtime = Runtime.getRuntime()
        return (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
    }

    private fun hugeEpub(chapters: Int, wordsPerChapter: Int): File {
        val file = File(directory, "huge.epub")
        ZipOutputStream(file.outputStream().buffered()).use { out ->
            val mime = "application/epub+zip".toByteArray()
            out.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = mime.size.toLong(); compressedSize = size; crc = CRC32().apply { update(mime) }.value })
            out.write(mime)
            out.closeEntry()
            fun deflated(name: String, text: String) { out.putNextEntry(ZipEntry(name)); out.write(text.toByteArray()); out.closeEntry() }
            deflated("META-INF/container.xml", """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            val items = (1..chapters).joinToString("") { """<item id="c$it" href="t$it.xhtml" media-type="application/xhtml+xml"/>""" }
            val spine = (1..chapters).joinToString("") { """<itemref idref="c$it"/>""" }
            deflated("c.opf", """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">x</dc:identifier><dc:title>T</dc:title></metadata><manifest>$items</manifest><spine>$spine</spine></package>""")
            for (c in 1..chapters) {
                val text = (0 until wordsPerChapter).joinToString(" ") { i -> "w${(c * 31 + i) % 977}" + if (i % 12 == 11) "." else "" }
                deflated("t$c.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>$text</p></body></html>""")
            }
        }
        return file
    }

    @Test
    fun `writing a 3000 chapter book with 2 million words holds no copy of the chapters while it writes`() {
        val source = hugeEpub(3_000, 667)
        val audio = NarrationTrack(File(directory, "a.mp3").apply { writeBytes(ByteArray(1000)) }, "audio/a.mp3", "audio/mpeg", 100_000_000)
        val baseline = usedHeapMb()
        var atFirstWrite = -1L
        val output = File(directory, "huge-out.epub")
        buildNarratedEpub(
            source, output, listOf(audio), ::testSplit,
            timing = { chapters -> chapters.map { units -> units.map { UnitTime(0, 0, 1_000) } } },
            openOutput = { file ->
                val real = file.outputStream()
                object : OutputStream() {
                    override fun write(b: Int) { first(); real.write(b) }
                    override fun write(b: ByteArray, off: Int, len: Int) { first(); real.write(b, off, len) }
                    private fun first() { if (atFirstWrite < 0) atFirstWrite = usedHeapMb() - baseline }
                    override fun close() = real.close()
                }
            },
        )
        println("retained at the first write: $atFirstWrite MB (text about 13 MB)")
        assertTrue(output.length() > 0)
        // What the timing answered (200,000 clip times) stays; the chapters' text and markup must not.
        assertTrue(atFirstWrite < 25, "retained $atFirstWrite MB when the writing starts")
    }
}
