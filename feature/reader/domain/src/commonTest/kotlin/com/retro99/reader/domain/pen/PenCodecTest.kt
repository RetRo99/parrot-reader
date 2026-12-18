package com.retro99.reader.domain.pen

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PenCodecTest {

    @Test
    fun `points round trip bit for bit`() {
        val points = floatArrayOf(0f, 1f, 0.123456789f, 0.987654321f, 1e-7f, 0.5f)
        val bytes = PenCodec.encode(points)
        assertEquals(24, bytes.size)
        assertContentEquals(points, PenCodec.decode(bytes))
    }

    @Test
    fun `an empty stroke and a single dot round trip`() {
        assertEquals(0, PenCodec.encode(floatArrayOf()).size)
        assertEquals(0, PenCodec.decode(ByteArray(0)).size)
        assertContentEquals(floatArrayOf(0.2f, 0.3f), PenCodec.decode(PenCodec.encode(floatArrayOf(0.2f, 0.3f))))
    }

    @Test
    fun `the bytes are big endian so every platform reads them the same`() {
        // 1.0f is 0x3F800000
        val bytes = PenCodec.encode(floatArrayOf(1f, 0f))
        assertContentEquals(byteArrayOf(0x3F, 0x80.toByte(), 0, 0, 0, 0, 0, 0), bytes)
    }

    @Test
    fun `damaged bytes lose the damaged tail and nothing else`() {
        val whole = PenCodec.encode(floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f))
        // a cut in the middle of the last float
        assertContentEquals(floatArrayOf(0.1f, 0.2f), PenCodec.decode(whole.copyOf(14)))
        // a lone x without its y
        assertContentEquals(floatArrayOf(0.1f, 0.2f), PenCodec.decode(whole.copyOf(12)))
        assertTrue(PenCodec.decode(whole.copyOf(3)).isEmpty())
    }

    @Test
    fun `two strokes with the same id and points are equal`() {
        val a = PenStroke("s", 2, 0xFF000000, 0.005f, floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f), 5)
        val b = PenStroke("s", 2, 0xFF000000, 0.005f, floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f), 5)
        val c = PenStroke("s", 2, 0xFF000000, 0.005f, floatArrayOf(0.1f, 0.2f), 5)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertTrue(a != c)
    }
}
