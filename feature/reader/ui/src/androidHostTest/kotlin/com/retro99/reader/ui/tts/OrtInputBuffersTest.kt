package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OrtInputBuffersTest {
    @Test
    fun `reuses direct storage and exposes only the current input`() {
        val inputs = OrtInputBuffers(2)
        val previous = inputs.floats(0, floatArrayOf(1f, 2f, 3f))
        val ids = inputs.longs(1, longArrayOf(0, Long.MAX_VALUE))
        val current = inputs.floats(0, floatArrayOf(-0.25f, 0.5f))

        assertTrue(previous.isDirect)
        assertTrue(current.isDirect)
        assertEquals(-0.25f, previous.get(0))
        assertEquals(2, current.remaining())
        assertContentEquals(floatArrayOf(-0.25f, 0.5f), FloatArray(2).also(current::get))
        assertTrue(ids.isDirect)
        assertContentEquals(longArrayOf(0, Long.MAX_VALUE), LongArray(2).also(ids::get))
    }

    @Test
    fun `bounds retained direct storage and falls back without changing input`() {
        val inputs = OrtInputBuffers(3)
        assertTrue(inputs.floats(0, FloatArray(65_536)).isDirect)
        assertTrue(inputs.longs(1, LongArray(32_768)).isDirect)

        val fallback = inputs.floats(2, floatArrayOf(-1f))
        assertFalse(fallback.isDirect)
        assertEquals(-1f, fallback.get())
        assertFalse(inputs.longs(1, LongArray(32_769)).isDirect)
        assertTrue(inputs.longs(1, longArrayOf(9)).isDirect)

        inputs.clear()
        assertTrue(inputs.floats(2, floatArrayOf(-1f)).isDirect)
    }

    @Test
    fun `reuses bytes for an immutable input until its slot is overwritten`() {
        val inputs = OrtInputBuffers(1)
        val data = floatArrayOf(1f, 2f)
        val key = Any()

        // A sentinel in the staged buffer makes an unnecessary copy observable.
        inputs.floats(0, data, key).put(0, -9f)
        val same = inputs.floats(0, data, key)
        assertEquals(2, same.remaining())
        assertEquals(-9f, same.get(0))

        assertEquals(1f, inputs.floats(0, data, Any()).get(0))
        inputs.floats(0, data, key)
        inputs.longs(0, longArrayOf(0L))
        assertContentEquals(data, FloatArray(2).also(inputs.floats(0, data, key)::get))

        inputs.floats(0, floatArrayOf(4f, 5f))
        assertContentEquals(data, FloatArray(2).also(inputs.floats(0, data, key)::get))
        inputs.clear()
        assertContentEquals(data, FloatArray(2).also(inputs.floats(0, data, key)::get))
    }
}
