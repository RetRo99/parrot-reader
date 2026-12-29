package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EndpointAutomaticPreparationTest {
    @Test
    fun `unattended preparation never uses the speech server but every other voice may`() {
        assertFalse(automaticPreparationAllowed(ENDPOINT_VOICE_ID))
        assertTrue(automaticPreparationAllowed(null))
        assertTrue(automaticPreparationAllowed("kokoro:heart"))
        assertTrue(automaticPreparationAllowed("supertonic:1"))
        assertTrue(automaticPreparationAllowed("com.google.android.tts:en-us-x-iom-network"))
    }

    @Test
    fun `an automatic job is never installed for the speech server voice even while the server is set up`() {
        val all = { true }
        assertFalse(automaticPackInstalled(NeuralVoicePackage.ENDPOINT, all, all, all))
        assertTrue(automaticPackInstalled(NeuralVoicePackage.KOKORO, all, { false }, { false }))
        assertTrue(automaticPackInstalled(NeuralVoicePackage.SUPERTONIC, { false }, all, { false }))
        assertTrue(automaticPackInstalled(NeuralVoicePackage.PIPER_SL_ARTUR, { false }, { false }, all))
        assertFalse(automaticPackInstalled(NeuralVoicePackage.KOKORO, { false }, all, all))
        assertFalse(automaticPackInstalled(null, all, all, all))
    }
}
