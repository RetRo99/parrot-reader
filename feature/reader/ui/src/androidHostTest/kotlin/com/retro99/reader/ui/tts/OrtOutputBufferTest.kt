package com.retro99.reader.ui.tts

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertSame

class OrtOutputBufferTest {
    @Test
    fun `takes the already copied array from a complete float buffer`() {
        val samples = floatArrayOf(0.125f, -0.5f, -0f)

        assertSame(samples, FloatBuffer.wrap(samples).takeFloatArray())
    }

    @Test
    fun `copies just the samples of a slice or a direct buffer`() {
        val samples = floatArrayOf(0.125f, -0.5f)
        val slice = FloatBuffer.wrap(floatArrayOf(1f, 0.125f, -0.5f, 1f), 1, 2).slice()
        val direct = ByteBuffer.allocateDirect(samples.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().put(0, samples)

        assertContentEquals(samples, slice.takeFloatArray())
        assertContentEquals(samples, direct.takeFloatArray())
    }
}
