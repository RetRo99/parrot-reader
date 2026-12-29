package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Sink
import okio.Source
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins [trimWavSilence]: what it removes, what it leaves alone and that it never leaves a
 * `.trim` file behind. Written for TTS-F21, which is about *which* file the word path trims.
 */
class WavSilenceTrimmerTest {

    private val directory: Path = createTestDirectory("tts-trimmer")

    @AfterTest
    fun tearDown() {
        directory.deleteTestTree()
    }

    @Test
    fun `leading and trailing silence is removed with a margin kept`() {
        // Given one second of silence, one of speech and one of silence at 16 kHz
        val frames = silence(SAMPLE_RATE) + tone(SAMPLE_RATE) + silence(SAMPLE_RATE)
        val file = writeWav("padded.wav", frames)

        // When
        val trimmed = trimWavSilence(file)

        // Then the speech plus a 40 ms margin at each end is left
        val marginFrames = 40 * SAMPLE_RATE / 1000
        val expectedFrames = SAMPLE_RATE + 2 * marginFrames
        assertSame(file, trimmed, "the trim replaces the file it was given")
        assertEquals(expectedFrames * 2, dataSizeOf(trimmed))
        assertEquals(44 + expectedFrames * 2, trimmed.length().toInt())
        assertNoTemporaryFiles()
    }

    @Test
    fun `an all-silent file is returned untouched`() {
        // Given
        val original = wavBytes(data = silence(SAMPLE_RATE))
        val file = writeBytes("silent.wav", original)

        // When
        val trimmed = trimWavSilence(file)

        // Then
        assertSame(file, trimmed)
        assertContentEquals(original, trimmed.readBytes())
        assertNoTemporaryFiles()
    }

    @Test
    fun `a file with no silence is returned untouched`() {
        // Given
        val original = wavBytes(data = tone(SAMPLE_RATE))
        val file = writeBytes("loud.wav", original)

        // When
        val trimmed = trimWavSilence(file)

        // Then
        assertSame(file, trimmed)
        assertContentEquals(original, trimmed.readBytes())
        assertNoTemporaryFiles()
    }

    @Test
    fun `a file that is not a WAV is returned untouched`() {
        // Given
        val original = ByteArray(200) { 'x'.code.toByte() }
        val file = writeBytes("notes.txt", original)

        // When
        val trimmed = trimWavSilence(file)

        // Then
        assertSame(file, trimmed)
        assertContentEquals(original, trimmed.readBytes())
        assertNoTemporaryFiles()
    }

    @Test
    fun `a malformed WAV is returned untouched`() {
        // Given a RIFF/WAVE header with no parseable fmt or data chunk
        val original = wavBytes(data = tone(100)).copyOf(60).also { bytes ->
            bytes.fill(0, 12, 60)
        }
        val file = writeBytes("malformed.wav", original)

        // When
        val trimmed = trimWavSilence(file)

        // Then
        assertSame(file, trimmed)
        assertContentEquals(original, trimmed.readBytes())
        assertNoTemporaryFiles()
    }

    @Test
    fun `word preview reads the cache once and writes only the final trimmed audio`() {
        val original = wavBytes(data = silence(SAMPLE_RATE) + tone(SAMPLE_RATE) + silence(SAMPLE_RATE))
        val cache = writeBytes("cached.wav", original)
        val reference = trimWavSilence(writeBytes("reference.wav", original)).readBytes()
        val reads = mutableListOf<Path>()
        val writes = mutableListOf<Path>()
        val recording = object : ForwardingFileSystem(systemFileSystem) {
            override fun source(file: Path): Source = super.source(file).also { reads += file }
            override fun sink(file: Path, mustCreate: Boolean): Sink =
                super.sink(file, mustCreate).also { writes += file }
        }

        val clip = prepareWordClipFile(cache, recording)

        assertEquals(directory / "cached-word.wav", clip)
        assertEquals(listOf(cache), reads)
        assertEquals(1, writes.size)
        assertTrue(writes.single() != clip, "the published preview must be replaced atomically")
        assertContentEquals(reference, clip.readBytes())
        assertContentEquals(original, cache.readBytes())
        assertNoTemporaryFiles()
    }

    @Test
    fun `word preview keeps untrimmed WAV bytes when the clip has no silence`() {
        val original = wavBytes(data = tone(SAMPLE_RATE))
        val cache = writeBytes("loud.wav", original)

        val clip = prepareWordClipFile(cache)

        assertEquals(directory / "loud-word.wav", clip)
        assertContentEquals(original, clip.readBytes())
        assertNoTemporaryFiles()
    }

    @Test
    fun `word preview falls back to the original audio when publishing fails`() {
        val original = wavBytes(data = silence(SAMPLE_RATE) + tone(SAMPLE_RATE))
        val cache = writeBytes("cached.wav", original)
        val previousClip = prepareWordClipFile(cache)
        val previousBytes = previousClip.readBytes()
        val failing = object : ForwardingFileSystem(systemFileSystem) {
            override fun atomicMove(source: Path, target: Path) {
                throw IOException("cannot publish preview")
            }
        }

        assertEquals(cache, prepareWordClipFile(cache, failing))
        assertContentEquals(original, cache.readBytes())
        assertContentEquals(previousBytes, previousClip.readBytes())
        assertNoTemporaryFiles()
    }

    private fun assertNoTemporaryFiles() {
        val leftovers = directory.listNames().filter { it.endsWith(".trim") }
        assertTrue(leftovers.isEmpty(), "no .trim file may be left behind, found $leftovers")
    }

    private fun writeWav(name: String, data: ByteArray): Path =
        writeBytes(name, wavBytes(data = data, sampleRate = SAMPLE_RATE))

    private fun writeBytes(name: String, bytes: ByteArray): Path =
        (directory / name).also { it.writeBytes(bytes) }

    private fun dataSizeOf(file: Path): Int =
        file.readBytes().readLittleEndianInt(40)

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val AMPLITUDE: Short = 10_000

        fun silence(frames: Int): ByteArray = ByteArray(frames * 2)

        fun tone(frames: Int): ByteArray = ByteArray(frames * 2).also { bytes ->
            repeat(frames) { frame ->
                bytes[frame * 2] = AMPLITUDE.toByte()
                bytes[frame * 2 + 1] = (AMPLITUDE.toInt() shr 8).toByte()
            }
        }
    }
}
