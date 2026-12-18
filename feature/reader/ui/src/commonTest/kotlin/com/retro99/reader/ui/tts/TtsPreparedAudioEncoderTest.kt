package com.retro99.reader.ui.tts

import okio.Path
import okio.Path.Companion.toPath
import okio.FileSystem
import okio.Buffer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.assertFailsWith

class TtsPreparedAudioEncoderTest {
    private val root = createTestDirectory("prepared-encoder")
    private val input = (root / "input.wav")
    private val output = (root / "output.m4a")

    @AfterTest
    fun cleanUp() { root.deleteRecursively() }

    @Test
    fun `mono PCM gives its sample rate data range and duration`() {
        wav()
        val pcm = PreparedPcmWav.read(input)!!
        assertEquals(24_000, pcm.sampleRate)
        assertEquals(44L, pcm.dataOffset)
        assertEquals(48_000L, pcm.dataBytes)
        assertEquals(1_000L, pcm.durationMs)
    }

    @Test
    fun `unknown chunks and their odd padding are skipped`() {
        wav(extraChunk = true)
        assertEquals(54L, PreparedPcmWav.read(input)!!.dataOffset)
    }

    @Test
    fun `stereo and non PCM are rejected`() {
        wav(channels = 2)
        assertNull(PreparedPcmWav.read(input))
        wav(format = 3)
        assertNull(PreparedPcmWav.read(input))
    }

    @Test
    fun `unsupported bit depth and inconsistent byte rate are rejected`() {
        wav(bits = 8)
        assertNull(PreparedPcmWav.read(input))
        wav(byteRate = 123)
        assertNull(PreparedPcmWav.read(input))
    }

    @Test
    fun `truncated or empty PCM and invalid RIFF are rejected`() {
        wav()
        input.writeBytes(input.readBytes().dropLast(1).toByteArray())
        assertNull(PreparedPcmWav.read(input))
        wav(dataSize = 0)
        assertNull(PreparedPcmWav.read(input))
        input.writeText("not a WAV")
        assertNull(PreparedPcmWav.read(input))
    }

    @Test
    fun `malicious unsigned chunk length is rejected without allocation`() {
        wav()
        val bytes = input.readBytes()
        bytes.fill(0xFF.toByte(), 40, 44)
        input.writeBytes(bytes)
        assertNull(PreparedPcmWav.read(input))
    }

    @Test
    fun `successful encode publishes a nonempty file and measured duration`() = runTest {
        wav()
        val original = input.readBytes()
        val encoder = TtsPreparedAudioEncoderCore { source, pcm, temporary ->
            assertEquals(input, source)
            assertEquals(24_000, pcm.sampleRate)
            assertFalse(output.exists(), "Never expose an unfinished output")
            assertTrue(temporary != output)
            temporary.writeBytes(byteArrayOf(1, 2, 3))
            1_021L
        }
        val result = assertIs<PreparedAudioEncoding.Success>(encoder.encode(input, output))
        assertEquals(output, result.file)
        assertEquals(1_021L, result.durationMs)
        assertTrue(original.contentEquals(input.readBytes()), "The cache WAV is untouched")
        assertEquals(setOf("input.wav", "output.m4a"), root.listNames().toSet())
    }

    @Test
    fun `a failed encode leaves no final or temporary output`() = runTest {
        wav()
        val encoder = TtsPreparedAudioEncoderCore { _, _, temporary ->
            temporary.writeText("partial")
            error("codec failed")
        }
        assertEquals(PreparedAudioEncoding.Failure, encoder.encode(input, output))
        assertEquals(setOf("input.wav"), root.listNames().toSet())
    }

    @Test
    fun `cancellation cleans up and propagates`() = runTest {
        wav()
        val encoder = TtsPreparedAudioEncoderCore { _, _, temporary ->
            temporary.writeText("partial")
            throw CancellationException("cancelled")
        }
        assertFailsWith<CancellationException> { encoder.encode(input, output) }
        assertEquals(setOf("input.wav"), root.listNames().toSet())
    }

    @Test
    fun `empty output and invalid duration never become success`() = runTest {
        wav()
        val empty = TtsPreparedAudioEncoderCore { _, _, _ -> 1_000L }
        assertEquals(PreparedAudioEncoding.Failure, empty.encode(input, output))
        val invalid = TtsPreparedAudioEncoderCore { _, _, temporary ->
            temporary.writeText("encoded")
            0L
        }
        assertEquals(PreparedAudioEncoding.Failure, invalid.encode(input, output))
        assertEquals(setOf("input.wav"), root.listNames().toSet())
    }

    @Test
    fun `invalid WAV never calls codec`() = runTest {
        input.writeText("bad")
        val encoder = TtsPreparedAudioEncoderCore { _, _, _ -> error("must not encode") }
        assertEquals(PreparedAudioEncoding.Failure, encoder.encode(input, output))
        assertFalse(output.exists())
    }

    @Test
    fun `existing output and input aliased as output are never overwritten`() = runTest {
        wav()
        output.writeText("existing")
        val original = input.readBytes()
        val encoder = TtsPreparedAudioEncoderCore { _, _, _ -> error("must not encode") }
        assertEquals(PreparedAudioEncoding.Failure, encoder.encode(input, output))
        assertEquals("existing", output.readText())
        assertEquals(PreparedAudioEncoding.Failure, encoder.encode(input, input))
        assertTrue(original.contentEquals(input.readBytes()))
    }

    private fun wav(
        format: Int = 1, channels: Int = 1, bits: Int = 16,
        byteRate: Int = 48_000, dataSize: Int = 48_000, extraChunk: Boolean = false,
    ) {
        val size = 44 + dataSize + if (extraChunk) 10 else 0
        val b = Buffer()
        b.writeUtf8("RIFF").writeIntLe(size - 8).writeUtf8("WAVE")
        b.writeUtf8("fmt ").writeIntLe(16)
        b.writeShortLe(format).writeShortLe(channels).writeIntLe(24_000)
        b.writeIntLe(byteRate).writeShortLe(2).writeShortLe(bits)
        if (extraChunk) b.writeUtf8("JUNK").writeIntLe(1).writeByte(42).writeByte(0)
        b.writeUtf8("data").writeIntLe(dataSize)
        b.write(ByteArray(dataSize))
        input.writeBytes(b.readByteArray())
    }
}
