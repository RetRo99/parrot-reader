package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CastAudioTest {
    private fun wav(rate: Int, samples: ShortArray, channels: Int = 1, format: Int = 1): ByteArray {
        val data = ByteArray(samples.size * 2)
        samples.forEachIndexed { i, s -> data[2 * i] = (s.toInt() and 0xff).toByte(); data[2 * i + 1] = (s.toInt() shr 8).toByte() }
        fun le(v: Int, n: Int) = ByteArray(n) { ((v shr (8 * it)) and 0xff).toByte() }
        return "RIFF".encodeToByteArray() + le(36 + data.size, 4) + "WAVEfmt ".encodeToByteArray() + le(16, 4) + le(format, 2) + le(channels, 2) +
            le(rate, 4) + le(rate * 2, 4) + le(2, 2) + le(16, 2) + "data".encodeToByteArray() + le(data.size, 4) + data
    }

    @Test fun `a 16 bit mono wav is read back sample for sample`() {
        val pcm = WavJoiner.parse(wav(24000, shortArrayOf(0, 16384, -16384)))!!
        assertEquals(24000, pcm.rate)
        assertEquals(listOf(0f, 0.5f, -0.5f), pcm.samples.toList())
    }

    @Test fun `stereo float and junk are refused`() {
        assertNull(WavJoiner.parse(wav(24000, shortArrayOf(1, 2), channels = 2)))
        assertNull(WavJoiner.parse(wav(24000, shortArrayOf(1, 2), format = 3)))
        assertNull(WavJoiner.parse(ByteArray(10)))
    }

    @Test fun `pieces are joined with silence only where the voice changes`() {
        val a = WavJoiner.Pcm(1000, FloatArray(100) { 0.1f })
        val b = WavJoiner.Pcm(1000, FloatArray(50) { 0.2f })
        val joined = WavJoiner.join(listOf(a, b, b), listOf("n", "x", "x"), gapMs = 200)!!
        // 100 + 200 gap + 50 + 50: no gap between two pieces of one voice.
        assertEquals(400, joined.samples.size)
        assertEquals(0f, joined.samples[150])
    }

    @Test fun `a piece at another rate is resampled to the first one`() {
        val a = WavJoiner.Pcm(24000, FloatArray(240))
        val b = WavJoiner.Pcm(48000, FloatArray(480))
        assertEquals(480, WavJoiner.join(listOf(a, b), listOf("n", "n"), 0)!!.samples.size)
        assertNotNull(WavJoiner.join(listOf(b, a), listOf("n", "n"), 0))
    }

    private fun kokoro(id: Int, name: String, downloaded: Boolean = true) =
        TtsVoice("kokoro:$id", name, "en-US", isNeural = true, isDownloaded = downloaded)

    @Test fun `the pool is the narrator's engine without the narrator split by the gender in the names`() {
        val voices = listOf(kokoro(3, "Heart (US female)"), kokoro(11, "Adam (US male)"), kokoro(12, "Echo (US male)"), kokoro(4, "Jessica (US female)"),
            TtsVoice("sys:1", "System", "en-US"))
        val pool = CastVoicePools.forNarrator("kokoro:3", voices)!!
        assertEquals(listOf("kokoro:4"), pool.female)
        assertEquals(listOf("kokoro:11", "kokoro:12"), pool.male)
        assertTrue(pool.generic != "kokoro:3")
    }

    @Test fun `system voices pool by language when the narrator is a system voice and a lone voice has no pool`() {
        val voices = listOf(TtsVoice("a", "A", "en-GB"), TtsVoice("b", "B", "en-US"), TtsVoice("c", "C", "de-DE"), kokoro(3, "Heart (US female)"))
        assertEquals(listOf("b"), CastVoicePools.forNarrator("a", voices)!!.female)
        assertNull(CastVoicePools.forNarrator("c", voices))
        assertNull(CastVoicePools.forNarrator("kokoro:3", listOf(kokoro(3, "Heart (US female)"))))
        assertNull(CastVoicePools.forNarrator(null, voices))
    }
}
