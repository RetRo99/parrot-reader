package com.retro99.epub.implementation

import com.retro99.epub.implementation.zip.ZipArchive
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.Random

class ZipArchiveTest {

    private val directory: File = Files.createTempDirectory("zip-archive").toFile()

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `reads deflated entries by name`() = runTest {
        // Given
        val text = "Some chapter text ".repeat(200).toByteArray()
        val file = zip("plain.zip", entryCount = 1, extra = "chapter.xhtml" to text)

        // When
        val bytes = ZipArchive.open(RecordingSource(file.path)).use { archive ->
            archive.read("chapter.xhtml", maxBytes = 1_000_000)
        }

        // Then
        assertContentEquals(text, bytes)
    }

    @Test
    fun `skips entries over the size limit`() = runTest {
        // Given
        val file = zip("big.zip", entryCount = 1, extra = "big.xhtml" to ByteArray(2_000))

        // When
        val bytes = ZipArchive.open(RecordingSource(file.path)).use { archive ->
            archive.read("big.xhtml", maxBytes = 1_000)
        }

        // Then
        assertNull(bytes)
    }

    @Test
    fun `reads a ZIP64 archive`() = runTest {
        // Given: more than 65535 entries makes the JDK write ZIP64 end records.
        val file = zip("many.zip", entryCount = 70_000, extra = "last.xhtml" to "end".toByteArray())

        // When
        val (count, bytes) = ZipArchive.open(RecordingSource(file.path)).use { archive ->
            archive.entries.size to archive.read("last.xhtml", maxBytes = 100)
        }

        // Then
        assertEquals(70_001, count)
        assertContentEquals("end".toByteArray(), bytes)
    }

    @Test
    fun `a prefix of a 10 MB stored entry reads at most the prefix`() = readsOnlyThePrefix(ZipEntry.STORED)

    @Test
    fun `a prefix of a 10 MB deflated entry reads at most the prefix and inflates it`() = readsOnlyThePrefix(ZipEntry.DEFLATED)

    // QA-BUG-2924: an own book's first lines take 512 KB of a chapter, not all of it.
    private fun readsOnlyThePrefix(method: Int) = runTest {
        val words = Random(7).let { r -> List(800) { "w" + r.nextInt(1_000_000) } }
        val r = Random(11)
        val text = buildString { while (length < 10 * 1024 * 1024) append(words[r.nextInt(words.size)]).append(' ') }.substring(0, 10 * 1024 * 1024).toByteArray()
        val file = File(directory, "ten.zip")
        ZipOutputStream(file.outputStream().buffered()).use { output ->
            val entry = ZipEntry("ch.xhtml")
            if (method == ZipEntry.STORED) { entry.method = ZipEntry.STORED; entry.size = text.size.toLong(); entry.compressedSize = text.size.toLong(); entry.crc = java.util.zip.CRC32().also { it.update(text) }.value }
            output.putNextEntry(entry)
            output.write(text)
            output.closeEntry()
        }
        val limit = 512 * 1024
        val source = RecordingSource(file.path)
        val prefix = ZipArchive.open(source).use { archive ->
            val before = source.reads.size
            val bytes = archive.readPrefix("ch.xhtml", limit)
            val readNow = source.reads.drop(before).sumOf { it.last - it.first + 1 }
            assertTrue(readNow <= limit + 30, "read $readNow bytes of the 10 MB entry, limit $limit plus its 30-byte local header")
            bytes
        }
        assertContentEquals(text.copyOf(limit), prefix)
    }

    private fun zip(name: String, entryCount: Int, extra: Pair<String, ByteArray>): File {
        val file = File(directory, name)
        ZipOutputStream(file.outputStream().buffered()).use { output ->
            repeat(entryCount) { index ->
                output.putNextEntry(ZipEntry("filler/$index.txt"))
                output.closeEntry()
            }
            output.putNextEntry(ZipEntry(extra.first))
            output.write(extra.second)
            output.closeEntry()
        }
        return file
    }
}
