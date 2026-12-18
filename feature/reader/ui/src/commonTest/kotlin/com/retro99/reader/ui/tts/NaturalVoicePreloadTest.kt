package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NaturalVoicePreloadTest {

    private fun decide(
        on: Boolean = true,
        idle: Boolean = true,
        voice: String? = "kokoro:0",
        installed: Boolean = true,
        terms: Boolean = true,
    ) = naturalVoiceToPreload(on, idle, voice, installed, terms)

    @Test
    fun `an installed Kokoro voice is preloaded`() = assertEquals(NeuralVoicePackage.KOKORO, decide())

    @Test
    fun `an installed Supertonic voice with accepted terms is preloaded`() =
        assertEquals(NeuralVoicePackage.SUPERTONIC, decide(voice = "supertonic:F1"))

    @Test
    fun `Supertonic without accepted terms is not preloaded`() = assertNull(decide(voice = "supertonic:F1", terms = false))

    @Test
    fun `Kokoro needs no terms`() = assertEquals(NeuralVoicePackage.KOKORO, decide(terms = false))

    @Test
    fun `a pack that is not installed is not preloaded`() {
        assertNull(decide(installed = false))
        assertNull(decide(voice = "supertonic:F1", installed = false))
    }

    @Test
    fun `the browser voice or no voice preloads nothing`() {
        assertNull(decide(voice = "com.android.voice"))
        assertNull(decide(voice = null))
    }

    @Test
    fun `read-aloud off or a preview open preloads nothing`() {
        assertNull(decide(on = false))
        assertNull(decide(idle = false))
    }
}
