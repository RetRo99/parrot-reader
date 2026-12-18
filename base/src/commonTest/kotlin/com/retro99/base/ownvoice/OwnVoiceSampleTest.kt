package com.retro99.base.ownvoice

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OwnVoiceSampleTest {
    private fun tone(seconds: Double, amplitude: Int = 8000, rate: Int = OWN_VOICE_SAMPLE_RATE): ShortArray =
        ShortArray((seconds * rate).toInt()) { i -> (amplitude * sin(2 * PI * 220 * i / rate)).toInt().toShort() }

    @Test
    fun `a seven second clip is fine`() = assertEquals(OwnVoiceSampleCheck.Ok, checkOwnVoiceSample(tone(7.0)))

    @Test
    fun `under four seconds is too short`() = assertEquals(OwnVoiceSampleCheck.TooShort, checkOwnVoiceSample(tone(3.5)))

    @Test
    fun `over fifteen seconds is too long`() = assertEquals(OwnVoiceSampleCheck.TooLong, checkOwnVoiceSample(tone(15.5)))

    @Test
    fun `silence is rejected`() = assertEquals(OwnVoiceSampleCheck.Silent, checkOwnVoiceSample(ShortArray(7 * OWN_VOICE_SAMPLE_RATE)))

    @Test
    fun `a very quiet clip is rejected as silent`() = assertEquals(OwnVoiceSampleCheck.Silent, checkOwnVoiceSample(tone(7.0, amplitude = 20)))

    @Test
    fun `speech with a pause is still fine`() {
        val clip = tone(7.0)
        for (i in 0 until 16_000 * 2) clip[i] = 0
        assertEquals(OwnVoiceSampleCheck.Ok, checkOwnVoiceSample(clip))
    }

    @Test
    fun `a clip that is mostly silent is rejected`() {
        val clip = ShortArray(7 * OWN_VOICE_SAMPLE_RATE)
        tone(0.5).copyInto(clip)
        assertEquals(OwnVoiceSampleCheck.Silent, checkOwnVoiceSample(clip))
    }

    @Test
    fun `a clipped clip is rejected`() = assertEquals(OwnVoiceSampleCheck.Clipped, checkOwnVoiceSample(tone(7.0, amplitude = 32767).also { clip -> clip.indices.forEach { clip[it] = if (clip[it] >= 0) 32767 else (-32768).toShort() } }))

    @Test
    fun `wav round trip keeps samples and rate`() {
        val pcm = tone(1.0)
        val wav = pcm16ToWav(pcm, 16_000)
        assertEquals(44 + pcm.size * 2, wav.size)
        val back = assertNotNull(wavToPcm16(wav))
        assertEquals(16_000, back.sampleRate)
        assertContentEquals(pcm, back.pcm)
    }

    @Test
    fun `wav header is a mono 16 bit riff file`() {
        val wav = pcm16ToWav(tone(0.1))
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals("WAVE", wav.decodeToString(8, 12))
        assertEquals(1, wav[22].toInt()) // channels
        assertEquals(16, wav[34].toInt()) // bits per sample
    }

    @Test
    fun `things that are not a mono 16 bit wav are rejected`() {
        assertNull(wavToPcm16(ByteArray(10)))
        assertNull(wavToPcm16("not a wav file at all, just text, long enough to have a header....".encodeToByteArray()))
        val stereo = pcm16ToWav(tone(0.1)).also { it[22] = 2 }
        assertNull(wavToPcm16(stereo))
        val truncated = pcm16ToWav(tone(0.1)).copyOf(60)
        assertNull(wavToPcm16(truncated))
    }
}
