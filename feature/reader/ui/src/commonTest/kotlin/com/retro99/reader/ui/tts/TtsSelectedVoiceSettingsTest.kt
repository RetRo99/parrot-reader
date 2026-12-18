package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtsSelectedVoiceSettingsTest {

    @Test
    fun `the saved speed is in force before anything is played`() {
        // Given a book opened with the speed saved at 1,1x
        val selected = TtsSelectedVoiceSettings(TtsSpeechRate::coerce)

        // When the saved settings are seeded, as opening the reader does
        val seeded = selected.seedFromSaved(voiceId = "kokoro-en-1", rate = 1.1f, pitch = 1f)

        // Then the row compares against 1,1x and not against the 1x default
        assertTrue(seeded)
        assertEquals(1.1f, selected.rate)
        assertEquals("kokoro-en-1", selected.voiceId)
    }

    @Test
    fun `the saved voice and pitch are in force before anything is played`() {
        // Given
        val selected = TtsSelectedVoiceSettings(TtsSpeechRate::coerce)

        // When
        selected.seedFromSaved(voiceId = "supertonic-en-2", rate = 1f, pitch = 1.4f)

        // Then
        assertEquals("supertonic-en-2", selected.voiceId)
        assertEquals(1.4f, selected.pitch)
    }

    @Test
    fun `a seed that arrives after the user changed the speed is ignored`() {
        // Given the user moved the speed before the saved settings were read
        val selected = TtsSelectedVoiceSettings(TtsSpeechRate::coerce)
        selected.chooseRate(1.5f)

        // When
        val seeded = selected.seedFromSaved(voiceId = null, rate = 1f, pitch = 1f)

        // Then the user's choice stands
        assertFalse(seeded)
        assertEquals(1.5f, selected.rate)
    }

    @Test
    fun `a seed that arrives after the user changed the voice is ignored`() {
        // Given
        val selected = TtsSelectedVoiceSettings(TtsSpeechRate::coerce)
        selected.chooseVoice("kokoro-en-9")

        // When
        val seeded = selected.seedFromSaved(voiceId = "supertonic-en-2", rate = 1f, pitch = 1f)

        // Then
        assertFalse(seeded)
        assertEquals("kokoro-en-9", selected.voiceId)
    }

    @Test
    fun `a seed that arrives after the user changed the pitch is ignored`() {
        // Given
        val selected = TtsSelectedVoiceSettings(TtsSpeechRate::coerce)
        selected.choosePitch(0.8f)

        // When
        val seeded = selected.seedFromSaved(voiceId = null, rate = 1f, pitch = 1f)

        // Then
        assertFalse(seeded)
        assertEquals(0.8f, selected.pitch)
    }

    @Test
    fun `a seeded speed outside the allowed range is coerced`() {
        // Given
        val selected = TtsSelectedVoiceSettings(TtsSpeechRate::coerce)

        // When
        selected.seedFromSaved(voiceId = null, rate = 9f, pitch = 1f)

        // Then
        assertEquals(TtsSpeechRate.MAX, selected.rate)
    }
}
