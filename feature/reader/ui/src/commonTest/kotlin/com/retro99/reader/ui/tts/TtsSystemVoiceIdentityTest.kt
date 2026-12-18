package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtsSystemVoiceIdentityTest {
    @Test
    fun `same engine voice and locale can be validated independently of audio identity`() {
        val recorded = TtsSystemVoiceIdentity("engine.pkg", "en-us-x", "en-US")
        assertTrue(recorded.matches(TtsSystemVoiceIdentity("engine.pkg", "en-us-x", "en-US")))
        assertFalse(recorded.matches(TtsSystemVoiceIdentity("other.pkg", "en-us-x", "en-US")))
        assertFalse(recorded.matches(TtsSystemVoiceIdentity("engine.pkg", "en-gb-x", "en-GB")))
        assertFalse(recorded.matches(null))
    }

    @Test
    fun `incomplete system voice identity is not accepted`() {
        assertFalse(TtsSystemVoiceIdentity("", "voice", "en-US").isUsable)
        assertFalse(TtsSystemVoiceIdentity("engine", "", "en-US").isUsable)
        assertFalse(TtsSystemVoiceIdentity("engine", "voice", "").isUsable)
        assertTrue(TtsSystemVoiceIdentity("engine", "voice", "en-US").isUsable)
    }
}
