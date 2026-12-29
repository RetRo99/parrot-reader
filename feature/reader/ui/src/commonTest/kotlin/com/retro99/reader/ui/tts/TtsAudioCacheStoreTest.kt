package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.Path
import okio.use

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the sentence audio cache's file logic: key composition, what counts as a hit, how a
 * hit ages the file, the eviction order and the WAV duration parse. The behaviour is the one
 * `TtsAudioCache` had before run 3a moved it into [TtsAudioCacheStore].
 */
class TtsAudioCacheStoreTest {

    private val directory: Path = createTestDirectory("tts-cache-store")

    private var nowMs: Long = 1_700_000_000_000L

    private val store = TtsAudioCacheStore(directory = directory, now = { nowMs })

    @AfterTest
    fun tearDown() {
        directory.deleteTestTree()
    }

    @Test
    fun `keys and file names are the ones cached audio already has`() {
        // Given the hashes the MessageDigest code wrote before tts-okio (2026-10-16)
        val kokoro = store.key(voiceId = "kokoro:af_heart", modelVersion = "v1", rate = 1.25f, pitch = 1f, text = "Ein Satz — mit Ümlaut.")
        val system = store.key(voiceId = "system", modelVersion = null, rate = 1f, pitch = 1f, text = "A sentence.")

        // Then the okio hash finds the same files, so nothing is prepared again
        assertEquals("b7167d6a2b8238f833803c7e672319628d588edd226531a8a3f90f130ab827a6", kokoro)
        assertEquals("a26f3b2f23653ec683d217d951bcd09c6276c52777beca297b521264255ddf57.wav", store.fileFor(system).name)
    }

    @Test
    fun `the key is the same for the same inputs`() {
        // Given / When
        val first = store.key(voiceId = "kokoro:0", modelVersion = "1", rate = 1f, pitch = 1f, text = "Hello.")
        val second = store.key(voiceId = "kokoro:0", modelVersion = "1", rate = 1f, pitch = 1f, text = "Hello.")

        // Then
        assertEquals(first, second)
    }

    @Test
    fun `the key differs when any input differs`() {
        // Given
        val base = store.key(voiceId = "kokoro:0", modelVersion = "1", rate = 1f, pitch = 1f, text = "Hello.")

        // When
        val otherVoice = store.key(voiceId = "kokoro:1", modelVersion = "1", rate = 1f, pitch = 1f, text = "Hello.")
        val otherVersion = store.key(voiceId = "kokoro:0", modelVersion = "2", rate = 1f, pitch = 1f, text = "Hello.")
        val otherRate = store.key(voiceId = "kokoro:0", modelVersion = "1", rate = 1.5f, pitch = 1f, text = "Hello.")
        val otherPitch = store.key(voiceId = "kokoro:0", modelVersion = "1", rate = 1f, pitch = 1.2f, text = "Hello.")
        val otherText = store.key(voiceId = "kokoro:0", modelVersion = "1", rate = 1f, pitch = 1f, text = "Goodbye.")

        // Then
        assertEquals(5, setOf(otherVoice, otherVersion, otherRate, otherPitch, otherText).size)
        listOf(otherVoice, otherVersion, otherRate, otherPitch, otherText).forEach { other ->
            assertNotEquals(base, other)
        }
    }

    @Test
    fun `get returns null for a missing file`() {
        // Given / When / Then
        assertNull(store.get("missing"))
    }

    @Test
    fun `get returns null for an empty file`() {
        // Given
        store.fileFor("empty").writeBytes(ByteArray(0))

        // When / Then
        assertNull(store.get("empty"))
    }

    @Test
    fun `get on a hit refreshes the last-modified time`() {
        // Given
        val file = store.fileFor("hit").apply { writeBytes(wavBytes(dataBytes = 100)) }
        file.setLastModified(nowMs - 60 * 60 * 1000L)

        // When
        val hit = store.get("hit")

        // Then
        assertEquals(file, hit)
        assertEquals(nowMs, file.lastModified())
    }

    @Test
    fun `trim deletes the oldest files first and stops once under the limit`() {
        // Given three 100-byte files, each a day older than the last
        val oldest = fileAged(name = "oldest.wav", sizeBytes = 100, ageMs = 3 * DAY_MS)
        val middle = fileAged(name = "middle.wav", sizeBytes = 100, ageMs = 2 * DAY_MS)
        val newest = fileAged(name = "newest.wav", sizeBytes = 100, ageMs = DAY_MS)

        // When
        store.trim(maxBytes = 150L)

        // Then
        assertFalse(oldest.exists(), "the oldest file should have been evicted")
        assertFalse(middle.exists(), "the second-oldest file should have been evicted")
        assertTrue(newest.exists(), "the trim should stop once it is under the limit")
    }

    /**
     * TTS-F12: files touched a moment ago are the ones a live playlist holds, so the trim
     * must leave them alone even when that keeps the cache over its limit.
     */
    @Test
    fun `trim keeps files that were used in the last minute`() {
        // Given four 100-byte files, every one touched within the last minute
        val recent = (1..4).map { index ->
            fileAged(name = "recent-$index.wav", sizeBytes = 100, ageMs = index * 10_000L)
        }

        // When
        store.trim(maxBytes = 150L)

        // Then
        recent.forEach { file ->
            assertTrue(file.exists(), "${file.name} was used a moment ago and must survive")
        }
    }

    @Test
    fun `trim still evicts files older than the keep window - oldest first`() {
        // Given three old files and one just used, all 100 bytes
        val oldest = fileAged(name = "old-3.wav", sizeBytes = 100, ageMs = 3 * DAY_MS)
        val middle = fileAged(name = "old-2.wav", sizeBytes = 100, ageMs = 2 * DAY_MS)
        val newerOld = fileAged(name = "old-1.wav", sizeBytes = 100, ageMs = DAY_MS)
        val justUsed = fileAged(name = "just-used.wav", sizeBytes = 100, ageMs = 5_000L)

        // When
        store.trim(maxBytes = 250L)

        // Then
        assertFalse(oldest.exists(), "the oldest file should have been evicted")
        assertFalse(middle.exists(), "the second-oldest file should have been evicted")
        assertTrue(newerOld.exists(), "the trim should stop once it is under the limit")
        assertTrue(justUsed.exists(), "a file used a moment ago must survive")
    }

    @Test
    fun `trim keeps admitted audio pinned until every queue owner releases it`() {
        val pinned = fileAged(name = "pinned.wav", sizeBytes = 100, ageMs = 24 * 60 * 60 * 1000L)
        store.pin(pinned)
        store.pin(pinned)

        store.trim(maxBytes = 0)
        store.unpin(pinned)
        store.trim(maxBytes = 0)
        assertTrue(pinned.exists(), "one remaining queue owner still pins the WAV")

        store.unpin(pinned)
        store.trim(maxBytes = 0)
        assertFalse(pinned.exists(), "the WAV becomes evictable after the last owner releases it")
    }

    @Test
    fun `releasing a recent WAV leaves eviction to the scheduled trim`() {
        val old = fullSizeOldFile()
        val played = fileAged(name = "played.wav", sizeBytes = 100, ageMs = 0)
        store.pin(played)
        store.unpin(played)
        assertTrue(old.exists(), "releasing a recent WAV should skip the directory scan")

        repeat(TtsAudioCacheStore.STORES_PER_TRIM) { store.onStored(played) }
        assertFalse(old.exists(), "the scheduled trim still enforces the cache limit")
        assertTrue(played.exists())
    }

    @Test
    fun `releasing an old WAV lets an overfull cache recover immediately`() {
        val old = fullSizeOldFile()
        val recent = fileAged(name = "recent.wav", sizeBytes = 100, ageMs = 0)
        store.pin(old)
        store.trim()
        assertTrue(old.exists())

        store.unpin(old)
        assertFalse(old.exists())
        assertTrue(recent.exists())
    }

    @Test
    fun `durationMs reads the duration from a PCM WAV header`() {
        // Given a 44.1 kHz 16-bit mono WAV with one second of audio
        val file = store.fileFor("duration").apply { writeBytes(wavBytes(dataBytes = 88_200)) }

        // When / Then
        assertEquals(1_000L, store.durationMs(file))
    }

    @Test
    fun `durationMs is null for a file shorter than the header`() {
        // Given
        val file = store.fileFor("short").apply { writeBytes(ByteArray(20)) }

        // When / Then
        assertNull(store.durationMs(file))
    }

    @Test
    fun `durationMs is null for a file that is not a WAV`() {
        // Given
        val file = store.fileFor("text").apply { writeBytes(ByteArray(200) { 'x'.code.toByte() }) }

        // When / Then
        assertNull(store.durationMs(file))
    }

    private fun fileAged(name: String, sizeBytes: Int, ageMs: Long): Path =
        (directory / name).apply {
            writeBytes(ByteArray(sizeBytes))
            setLastModified(nowMs - ageMs)
        }

    private fun fullSizeOldFile(): Path = store.fileFor("old").apply {
        // Write the last byte so the test filesystem can keep the file sparse.
        systemFileSystem.openReadWrite(this).use { file ->
            file.write(TtsAudioCacheStore.MAX_CACHE_BYTES - 1, byteArrayOf(1), arrayOffset = 0, byteCount = 1)
        }
        setLastModified(nowMs - DAY_MS)
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}

/** A canonical 44-byte-header 16-bit mono 44.1 kHz PCM WAV with [dataBytes] of silence. */
internal fun wavBytes(dataBytes: Int, sampleRate: Int = 44_100, channels: Int = 1): ByteArray =
    wavBytes(data = ByteArray(dataBytes), sampleRate = sampleRate, channels = channels)

/** A canonical 44-byte-header 16-bit PCM WAV wrapping [data]. */
internal fun wavBytes(data: ByteArray, sampleRate: Int = 44_100, channels: Int = 1): ByteArray {
    val byteRate = sampleRate * channels * 2
    val out = ByteArray(44 + data.size)
    out[0] = 'R'.code.toByte()
    out[1] = 'I'.code.toByte()
    out[2] = 'F'.code.toByte()
    out[3] = 'F'.code.toByte()
    putLe(out, 4, out.size - 8, 4)
    "WAVEfmt ".forEachIndexed { index, char -> out[8 + index] = char.code.toByte() }
    putLe(out, 16, 16, 4)
    putLe(out, 20, (1).toInt(), 2)
    putLe(out, 22, (channels.toShort()).toInt(), 2)
    putLe(out, 24, sampleRate, 4)
    putLe(out, 28, byteRate, 4)
    putLe(out, 32, ((channels * 2).toShort()).toInt(), 2)
    putLe(out, 34, (16).toInt(), 2)
    "data".forEachIndexed { index, char -> out[36 + index] = char.code.toByte() }
    putLe(out, 40, data.size, 4)
    data.copyInto(out, 44)
    return out
}
private fun putLe(out: ByteArray, offset: Int, value: Int, bytes: Int) {
    repeat(bytes) { out[offset + it] = (value ushr (8 * it)).toByte() }
}

