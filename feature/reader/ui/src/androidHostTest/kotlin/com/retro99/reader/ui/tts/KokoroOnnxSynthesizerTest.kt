package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TTS-F17: a stored `kokoro:<n>` voice id is handed to the native engine as a speaker index,
 * so it has to name a voice that exists. See the finding in `docs/tts-investigation.md`.
 */
class KokoroOnnxSynthesizerTest {

    @Test
    fun `a voice id past the end of the Kokoro list maps to a voice that exists`() {
        // Given / When
        val speakerId = parseKokoroSpeakerId("kokoro:99")

        // Then
        assertTrue(
            speakerId in KOKORO_VOICES.indices,
            "99 must be clamped into 0..${KOKORO_VOICES.lastIndex}, was $speakerId",
        )
    }

    @Test
    fun `a voice id inside the Kokoro list is used as it is`() {
        // Given / When / Then
        assertEquals(5, parseKokoroSpeakerId("kokoro:5"))
    }

    @Test
    fun `a negative, empty, unparseable or absent voice id falls back to Heart`() {
        // Given / When / Then
        assertEquals(3, parseKokoroSpeakerId("kokoro:-3"))
        assertEquals(3, parseKokoroSpeakerId("kokoro:"))
        assertEquals(3, parseKokoroSpeakerId("kokoro:abc"))
        assertEquals(3, parseKokoroSpeakerId(null))
        assertEquals(3, parseKokoroSpeakerId("supertonic:5"))
        assertEquals(3, parseKokoroSpeakerId("kokoro:28"))
    }

    @Test
    fun `v1 English voices retain upstream speaker IDs with Heart first`() {
        assertEquals("kokoro:3", KOKORO_VOICES.first().id)
        assertEquals(28, KOKORO_VOICES.size)
        assertEquals((0..27).toSet(), KOKORO_VOICES.map { parseKokoroSpeakerId(it.id) }.toSet())
        assertTrue(KOKORO_VOICES.first().name.startsWith("Heart"))
        assertTrue(KOKORO_VOICES.single { it.id == "kokoro:21" }.name.startsWith("Emma"))
        assertTrue(KOKORO_VOICES.single { it.id == "kokoro:27" }.name.startsWith("Lewis"))
    }

    @Test
    fun `v1 UK voices use the British front end and US voices the American one`() {
        for (voice in KOKORO_VOICES) {
            val expected = if (parseKokoroSpeakerId(voice.id) in 20..27) "en-GB" else "en-US"
            assertEquals(expected, voice.locale)
            assertEquals(expected, kokoroVoiceLocale(voice.id))
            assertEquals(expected == "en-GB", isBritishKokoroVoice(voice.id))
        }
        assertEquals("en-US", kokoroVoiceLocale(null))
        assertEquals(false, isBritishKokoroVoice(null))
    }
}
