@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.pointed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.FileSystem
import okio.Path
import platform.AVFAudio.AVAudioFile
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.Foundation.NSURL
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class IosTtsPreparedAacEncoderTest {
    private val encoder = IosTtsPreparedAacEncoder()
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "ios-aac-test-${Random.nextLong().toULong()}"

    init {
        FileSystem.SYSTEM.createDirectories(dir)
    }

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    @Test
    fun `a 24 kHz sine encodes to mono AAC at the same rate and length`() = checkRate(24_000, 3_000)

    @Test
    fun `a 22050 Hz sine encodes to mono AAC at the same rate and length`() = checkRate(22_050, 2_000)

    private fun checkRate(rate: Int, ms: Int) = runBlocking {
        val wav = sineWav(dir / "in-$rate.wav", rate, ms)
        val out = dir / "out-$rate.m4a"
        val result = encoder.encode(wav, out)
        assertIs<PreparedAudioEncoding.Success>(result)
        assertEquals(out, result.file)

        val file = AVAudioFile(forReading = NSURL.fileURLWithPath(out.toString()), error = null)!!
        val format = file.fileFormat.streamDescription!!.pointed
        assertEquals(kAudioFormatMPEG4AAC, format.mFormatID)
        assertEquals(1u, file.fileFormat.channelCount)
        assertEquals(rate.toDouble(), file.fileFormat.sampleRate)
        val readMs = file.length * 1_000 / rate
        assertTrue(abs(readMs - ms) <= 50, "read back $readMs ms for $ms ms")
        assertTrue(abs(result.durationMs - ms) <= 50, "reported ${result.durationMs} ms for $ms ms")
        val bytes = FileSystem.SYSTEM.read(out) { readByteArray() }
        val audioBitRate = mdatSize(bytes) * 8 * 1_000 / ms
        assertTrue(audioBitRate in 43_000..53_000, "audio at $audioBitRate bit/s")
        // The header must stay small next to a sentence (unreserved, Core Audio pads it by 30 KB).
        assertTrue(bytes.size - mdatSize(bytes) < 8_000, "${bytes.size - mdatSize(bytes)} header bytes")
        println("R15 sample: $rate Hz $ms ms -> ${result.durationMs} ms reported, $readMs ms read, audio $audioBitRate bit/s, file ${bytes.size} bytes")
    }

    @Test
    fun `an encode cancelled midway leaves no file`() = runBlocking {
        val wav = sineWav(dir / "in.wav", 24_000, 120_000)
        val job = launch(Dispatchers.Default) { encoder.encode(wav, dir / "cancelled.m4a") }
        // Cancel only once the staging file exists, so the cancel lands inside the encode loop.
        withTimeout(10_000) {
            while (job.isActive && FileSystem.SYSTEM.list(dir).none { it.name.endsWith(".part") }) delay(1)
        }
        assertTrue(job.isActive, "encode ended before the cancel: ${FileSystem.SYSTEM.list(dir)}")
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(listOf(wav), FileSystem.SYSTEM.list(dir))
    }

    @Test
    fun `a truncated WAV fails and leaves no file`() = runBlocking {
        val wav = sineWav(dir / "in.wav", 24_000, 1_000)
        val bytes = FileSystem.SYSTEM.read(wav) { readByteArray() }
        FileSystem.SYSTEM.write(wav) { write(bytes, 0, bytes.size / 2) }
        assertEquals(PreparedAudioEncoding.Failure, encoder.encode(wav, dir / "bad.m4a"))
        assertEquals(listOf(wav), FileSystem.SYSTEM.list(dir))
    }

    @Test
    fun `an empty WAV fails and leaves no file`() = runBlocking {
        val wav = dir / "empty.wav"
        FileSystem.SYSTEM.write(wav) {}
        assertEquals(PreparedAudioEncoding.Failure, encoder.encode(wav, dir / "bad.m4a"))
        assertFalse(FileSystem.SYSTEM.exists(dir / "bad.m4a"))
        assertEquals(listOf(wav), FileSystem.SYSTEM.list(dir))
    }

    /** Size of the top-level `mdat` atom, the encoded audio. */
    private fun mdatSize(bytes: ByteArray): Long {
        var at = 0
        while (at + 8 <= bytes.size) {
            val size = (0..3).fold(0L) { value, i -> value shl 8 or (bytes[at + i].toLong() and 0xff) }
            if (bytes.decodeToString(at + 4, at + 8) == "mdat") return size - 8
            check(size >= 8) { "bad atom at $at" }
            at += size.toInt()
        }
        error("no mdat")
    }

    private fun sineWav(path: Path, rate: Int, ms: Int): Path {
        val frames = (rate.toLong() * ms / 1_000).toInt()
        val data = Buffer()
        repeat(frames) { data.writeShortLe((sin(2 * PI * 440 * it / rate) * 12_000).roundToInt()) }
        FileSystem.SYSTEM.write(path) {
            writeUtf8("RIFF").writeIntLe(36 + frames * 2).writeUtf8("WAVE")
            writeUtf8("fmt ").writeIntLe(16).writeShortLe(1).writeShortLe(1)
                .writeIntLe(rate).writeIntLe(rate * 2).writeShortLe(2).writeShortLe(16)
            writeUtf8("data").writeIntLe(frames * 2)
            writeAll(data)
        }
        return path
    }
}
