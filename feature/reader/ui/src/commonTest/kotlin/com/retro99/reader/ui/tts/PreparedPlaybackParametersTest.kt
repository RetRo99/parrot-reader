package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

class PreparedPlaybackParametersTest {

    @Test
    fun `saved 1 point 0 and current 1 point 5 use player speed 1 point 5`() {
        assertEquals(1.5f, preparedPlaybackSpeed(savedRate = 1f, currentRate = 1.5f))
    }

    @Test
    fun `saved 1 point 2 and current 1 point 0 use player speed 0 point 833`() {
        assertEquals(1f / 1.2f, preparedPlaybackSpeed(savedRate = 1.2f, currentRate = 1f))
    }

    @Test
    fun `speed and pitch ratios clamp to one quarter through four`() {
        assertEquals(4f, preparedPlaybackSpeed(savedRate = 0.5f, currentRate = 2f))
        assertEquals(0.25f, preparedPlaybackSpeed(savedRate = 2f, currentRate = 0.5f))
        assertEquals(4f, preparedPlaybackPitch(savedVoiceIsNeural = false, savedPitch = 0.5f, currentPitch = 4f))
        assertEquals(0.25f, preparedPlaybackPitch(savedVoiceIsNeural = false, savedPitch = 4f, currentPitch = 0.5f))
    }

    @Test
    fun `neural pitch follows current settings`() {
        assertEquals(1.2f, preparedPlaybackPitch(savedVoiceIsNeural = true, savedPitch = 1f, currentPitch = 1.2f))
    }

    @Test
    fun `system pitch is current divided by saved pitch`() {
        assertEquals(1f / 1.2f, preparedPlaybackPitch(savedVoiceIsNeural = false, savedPitch = 1.2f, currentPitch = 1f))
        assertEquals(1f, preparedPlaybackPitch(savedVoiceIsNeural = false, savedPitch = 1.2f, currentPitch = 1.2f))
    }
}
