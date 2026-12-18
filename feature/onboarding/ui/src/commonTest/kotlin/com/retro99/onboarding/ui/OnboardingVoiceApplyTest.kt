package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.VoiceId
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals

class OnboardingVoiceApplyTest {
    @Test
    fun `an untouched reader gets the chosen voice and speed`() {
        val out = applyOnboardingVoice(ReaderSettingsDomainModel(), VoiceId.Theo, 1.5f)
        assertEquals("kokoro:16", out.ttsVoiceId)
        assertEquals(1.5f, out.ttsRate)
    }

    @Test
    fun `a reader voice the person chose by hand is left alone`() {
        val mine = ReaderSettingsDomainModel(ttsVoiceId = "supertonic:F1", ttsRate = 1.25f)
        assertEquals(mine, applyOnboardingVoice(mine, VoiceId.Theo, 1.5f))
    }

    @Test
    fun `a reader that already has a voice gets nothing written and the chosen speed is dropped`() {
        val mine = ReaderSettingsDomainModel(ttsVoiceId = "kokoro:3")
        assertEquals(mine, applyOnboardingVoice(mine, VoiceId.Theo, 2.5f))
    }

    @Test
    fun `a speed set by hand with no voice is kept and the voice is still set`() {
        val out = applyOnboardingVoice(ReaderSettingsDomainModel(ttsRate = 2f), VoiceId.Mira, 1.5f)
        assertEquals("kokoro:7", out.ttsVoiceId)
        assertEquals(2f, out.ttsRate)
    }

    @Test
    fun `the voice card is hidden until the library has a book`() {
        assertEquals(false, showsVoiceCard(null))
        assertEquals(true, showsVoiceCard("Moby-Dick"))
    }

    @Test
    fun `a Supertonic setup voice reaches the reader under its own id`() {
        val out = applyOnboardingVoice(ReaderSettingsDomainModel(), VoiceId("supertonic:9"), 1.0f)
        assertEquals("supertonic:9", out.ttsVoiceId)
    }
}
