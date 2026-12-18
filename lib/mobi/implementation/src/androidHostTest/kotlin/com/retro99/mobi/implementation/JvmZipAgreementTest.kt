package com.retro99.mobi.implementation

import java.io.ByteArrayInputStream
import java.util.zip.CRC32
import java.util.zip.Deflater as JvmDeflater
import java.util.zip.Inflater
import java.util.zip.ZipInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A second opinion from code that is not ours: the JVM's zlib on what the shared Kotlin writes and reads. */
class JvmZipAgreementTest {
    private fun inflate(raw: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        val inflater = Inflater(true).apply { setInput(raw) }
        var at = 0
        while (at < size && !inflater.finished()) at += inflater.inflate(out, at, size - at)
        assertEquals(size, at)
        return out
    }

    private val samples = listOf(
        ByteArray(0),
        "a".encodeToByteArray(),
        "<p>Some text, some more text, and then some.</p>\n".repeat(20_000).encodeToByteArray(),
        Random(7).nextBytes(300_000),
        ByteArray(300_000) { (it % 251 and it % 7).toByte() },
    )

    @Test
    fun `zlib reads what Deflater writes`() {
        for (a in samples) {
            val out = Bytes()
            Deflater(out).deflate(a, 0, a.size)
            assertContentEquals(a, inflate(out.toByteArray(), a.size))
        }
    }

    @Test
    fun `unzlib reads what zlib writes at every level`() {
        for (a in samples) for (level in listOf(0, 1, 6, 9)) {
            val d = JvmDeflater(level).apply { setInput(a); finish() }
            val buffer = ByteArray(a.size * 2 + 1024)
            val n = d.deflate(buffer)
            assertContentEquals(a, unzlib(buffer.copyOf(n)))
        }
    }

    @Test
    fun `size is near zlib level 6 on book-like text`() {
        val r = Random(1)
        val words = List(3000) { List(2 + r.nextInt(9)) { 'a' + r.nextInt(26) }.joinToString("") }
        val a = buildString { repeat(200_000) { append(words[r.nextInt(3000)]).append(if (it % 12 == 0) ".\n" else " ") } }.encodeToByteArray()
        val out = Bytes()
        Deflater(out).deflate(a, 0, a.size)
        val d = JvmDeflater(6, true).apply { setInput(a); finish() }
        val zlib = d.deflate(ByteArray(a.size))
        assertTrue(out.size < zlib * 102 / 100, "ours ${out.size}, zlib $zlib")
    }

    @Test
    fun `the JVM's ZIP reader opens the EPUB and every CRC holds`() {
        val book = TestBooks.kf8(listOf("<p>Alpha</p>", "<p>Beta</p>"), flows = listOf(TestBooks.CSS), resources = listOf(TestBooks.JPEG))
        var count = 0
        ZipInputStream(ByteArrayInputStream(converted(book).epub)).use { z ->
            while (true) {
                z.nextEntry ?: break
                z.readAllBytes()
                count++
            }
        }
        assertTrue(count >= 6)
    }

    @Test
    fun `crc matches the JVM's`() {
        for (a in samples) assertEquals(CRC32().apply { update(a) }.value, crc32(a))
    }
}
