package com.retro99.reader.ui.tts

import okio.Path
import okio.Path.Companion.toPath
import okio.FileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TtsPreparedAacPumpTest {
    @Test
    fun `feeds only PCM with sample based timestamps and separate end then measures muxed output`() = runTest {
        withInput { wav, pcm ->
            val codec = FakeCodec()
            assertEquals(317L, TtsPreparedAacPump().encode(wav, pcm, codec))
            assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6), codec.bytes.toByteArray())
            assertEquals(listOf(0L, 1_000L, 1_500L), codec.timestamps)
            assertEquals(listOf(false, false, true), codec.endFlags)
            assertTrue(codec.finished)
            assertTrue(codec.closed)
        }
    }

    @Test
    fun `a stalled codec times out and releases without publishing a duration`() = runTest {
        withInput { wav, pcm ->
            val codec = FakeCodec(stalled = true)
            var time = 0L
            assertFailsWith<IllegalStateException> {
                TtsPreparedAacPump { time.also { time += 11_000_000_000L } }.encode(wav, pcm, codec)
            }
            assertTrue(codec.closed)
            assertEquals(false, codec.finished)
        }
    }

    @Test
    fun `drains output to make room when the codec input queue fills up`() = runTest {
        withInput { wav, pcm ->
            var inputSlots = 1
            var fullQueueDrains = 0
            val delegate = FakeCodec()
            val codec = object : PreparedAacCodec by delegate {
                override fun inputBuffer(): Int? = if (inputSlots-- > 0) delegate.inputBuffer() else null

                override fun drainOutput(): PreparedAacOutput {
                    if (inputSlots < 0) {
                        fullQueueDrains++
                        inputSlots = 1
                        return PreparedAacOutput.PROGRESS
                    }
                    return delegate.drainOutput()
                }
            }
            assertEquals(317L, TtsPreparedAacPump().encode(wav, pcm, codec))
            assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6), delegate.bytes.toByteArray())
            assertEquals(listOf(0L, 1_000L, 1_500L), delegate.timestamps)
            assertEquals(listOf(false, false, true), delegate.endFlags)
            assertEquals(2, fullQueueDrains)
            assertTrue(delegate.closed)
        }
    }

    @Test
    fun `cancellation releases codec and propagates`() = runTest {
        withInput { wav, pcm ->
            val codec = FakeCodec(onInput = { throw CancellationException("cancelled") })
            assertFailsWith<CancellationException> { TtsPreparedAacPump().encode(wav, pcm, codec) }
            assertTrue(codec.closed)
            assertEquals(false, codec.finished)
        }
    }

    @Test
    fun `every queued buffer holds exactly the PCM it claims whatever the codec capacity`() = runTest {
        val directory = createTestDirectory("prepared-pump-large")
        try {
            // Larger than one okio segment (8192), odd-ish length, header before PCM.
            val pcmBytes = ByteArray(50_002) { (it * 31 + it / 7).toByte() }
            val wav = (directory / "large.wav").apply { writeBytes(ByteArray(44) { 7 } + pcmBytes) }
            for (capacity in listOf(16_384, 4_096, 3_000)) {
                val codec = FakeCodec(capacity = capacity)
                TtsPreparedAacPump().encode(wav, PreparedPcmWav(24_000, 44, pcmBytes.size.toLong()), codec)
                assertContentEquals(pcmBytes, codec.bytes.toByteArray(), "capacity $capacity")
            }
        } finally { directory.deleteRecursively() }
    }

    private suspend fun withInput(block: suspend (Path, PreparedPcmWav) -> Unit) {
        val directory = createTestDirectory("prepared-pump")
        val wav = directory / "input.wav"
        try {
            wav.writeBytes(byteArrayOf(99, 98, 1, 2, 3, 4, 5, 6, 97))
            block(wav, PreparedPcmWav(2_000, 2, 6))
        } finally { directory.deleteRecursively() }
    }

    private class FakeCodec(
        val stalled: Boolean = false,
        val capacity: Int = 4,
        val onInput: () -> Unit = {},
    ) : PreparedAacCodec {
        val bytes = mutableListOf<Byte>()
        val timestamps = mutableListOf<Long>()
        val endFlags = mutableListOf<Boolean>()
        var closed = false
        var finished = false
        private var drainCount = 0
        override fun inputBuffer(): Int? {
            onInput()
            return if (stalled) null else capacity
        }
        override fun queueInput(bytes: ByteArray, size: Int, presentationTimeUs: Long, endOfStream: Boolean) {
            this.bytes += bytes.take(size)
            timestamps += presentationTimeUs
            endFlags += endOfStream
        }
        override fun drainOutput(): PreparedAacOutput = when {
            stalled -> PreparedAacOutput.WAIT
            endFlags.lastOrNull() == true -> PreparedAacOutput.END
            drainCount++ == 0 -> PreparedAacOutput.PROGRESS // format before first sample
            else -> PreparedAacOutput.WAIT
        }
        override fun finish(): Long { finished = true; return 317 }
        override fun close() { closed = true }
    }
}
