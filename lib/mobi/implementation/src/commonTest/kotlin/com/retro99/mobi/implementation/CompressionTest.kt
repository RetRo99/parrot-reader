package com.retro99.mobi.implementation

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CompressionTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun rawDeflate(a: ByteArray): ByteArray {
        val out = Bytes()
        Deflater(out).deflate(a, 0, a.size)
        return out.toByteArray()
    }

    private fun roundTrip(a: ByteArray) = assertContentEquals(a, inflate(rawDeflate(a)))

    // python3: zlib.compress(b"hello hello hello hello, parrot parrot parrot").hex()
    @Test
    fun `inflate reads a stream zlib wrote`() {
        val stream = hex("789ccb48cdc9c957c8402775140a128b8af24b50290081a71105")
        assertEquals("hello hello hello hello, parrot parrot parrot", unzlib(stream).decodeToString())
    }

    @Test
    fun `inflate refuses broken streams`() {
        assertFailsWith<MobiError> { unzlib(ByteArray(1)) }
        assertFailsWith<MobiError> { unzlib(hex("789ccb48cdc9c9")) }
        assertFailsWith<MobiError> { unzlib(hex("7801ff")) }
    }

    @Test
    fun `inflate refuses a bad zlib header`() {
        val good = hex("789ccb48cdc9c957c8402775140a128b8af24b50290081a71105")
        fun with(a: Int, b: Int) = good.copyOf().also { it[0] = a.toByte(); it[1] = b.toByte() }
        assertFailsWith<MobiError>("FCHECK") { unzlib(with(0x78, 0x9d)) }
        assertFailsWith<MobiError>("method") { unzlib(with(0x79, 0x8c)) }
        assertFailsWith<MobiError>("window") { unzlib(with(0x88, 0x98)) }
        assertFailsWith<MobiError>("preset dictionary") { unzlib(with(0x78, 0xbb)) }
    }

    @Test
    fun `inflate requires a correct Adler-32`() {
        val good = hex("789ccb48cdc9c957c8402775140a128b8af24b50290081a71105")
        assertFailsWith<MobiError>("wrong sum") { unzlib(good.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) }
        assertFailsWith<MobiError>("no trailer") { unzlib(good.copyOf(good.size - 4)) }
        assertFailsWith<MobiError>("half a trailer") { unzlib(good.copyOf(good.size - 1)) }
    }

    @Test
    fun `deflate round trips text`() = roundTrip(("<p>It is a truth universally acknowledged, that a single man.</p>\n").repeat(5000).encodeToByteArray())

    @Test
    fun `deflate round trips edge sizes`() {
        for (n in listOf(0, 1, 2, 3, 4, 257, 258, 259, 65535, 65536)) roundTrip(ByteArray(n) { 'a'.code.toByte() })
    }

    @Test
    fun `deflate round trips random data as stored blocks`() {
        val a = Random(1).nextBytes(200_000)
        roundTrip(a)
        assertTrue(rawDeflate(a).size < a.size + 200)
    }

    @Test
    fun `deflate round trips mixed data over many blocks`() {
        val r = Random(2)
        val a = ByteArray(1_000_000) { if (it % 5000 < 2500) ('a'.code + it % 3 + r.nextInt(2)).toByte() else r.nextInt().toByte() }
        roundTrip(a)
    }

    @Test
    fun `deflate shrinks text about as zlib level 6 does`() {
        val r = Random(3)
        val words = List(2000) { List(3 + r.nextInt(8)) { ('a' + r.nextInt(26)) }.joinToString("") }
        val a = buildString { repeat(40_000) { append(words[r.nextInt(2000)]).append(' ') } }.encodeToByteArray()
        roundTrip(a)
        assertTrue(rawDeflate(a).size < a.size * 45 / 100, "got ${rawDeflate(a).size} of ${a.size}")
    }

    @Test
    fun `stored blocks are a valid stream`() {
        val a = Random(4).nextBytes(140_000)
        val out = Bytes()
        Deflater(out).storedBlocks(a, 0, a.size)
        assertContentEquals(a, inflate(out.toByteArray()))
        val empty = Bytes()
        Deflater(empty).storedBlocks(a, 0, 0)
        assertEquals(0, inflate(empty.toByteArray()).size)
    }

    @Test
    fun `code lengths respect the limit on a skewed alphabet`() {
        // Fibonacci frequencies make the deepest tree there is.
        val freq = IntArray(40)
        var a = 1
        var b = 1
        for (i in freq.indices) { freq[i] = a; val c = a + b; a = b; b = minOf(c, 1 shl 29) }
        for (limit in listOf(7, 15)) {
            val lengths = codeLengths(freq, limit)
            assertTrue(lengths.all { it in 1..limit })
            assertEquals(1L shl limit, lengths.sumOf { 1L shl (limit - it) }, "a complete code")
        }
    }

    @Test
    fun `same input gives the same deflate bytes`() {
        val a = Random(5).nextBytes(50_000) + "repeat ".repeat(9000).encodeToByteArray()
        assertContentEquals(rawDeflate(a), rawDeflate(a.copyOf()))
    }

    // Pinned hash: if this moves, the same MOBI gives another EPUB than before on every platform.
    @Test
    fun `deflate output is pinned`() {
        val a = ("<p>The quick brown fox jumps over the lazy dog.</p>\n").repeat(300).encodeToByteArray()
        assertEquals(PINNED_CRC, crc32(rawDeflate(a)))
    }

    private companion object {
        const val PINNED_CRC = 709015936L
    }
}
