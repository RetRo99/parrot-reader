package com.retro99.reader.ui.tts

import com.retro99.reader.domain.cast.CAST_MODE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HiddenSlovenianVoiceTest {
    private val supertonic = SUPERTONIC_VOICES.first().id
    private val system = TtsVoice(id = "sl-local", name = "sl", locale = "sl-SI")
    private val english = TtsVoice(id = "en-local", name = "en", locale = "en-US")

    @Test
    fun `both flags are off for 1 point 0`() {
        assertEquals(false, SLOVENIAN_NATURAL_VOICE)
        assertEquals(false, CAST_MODE)
    }

    @Test
    fun `Supertonic does not speak Slovenian while it is hidden`() {
        assertEquals(false, isSupertonicLanguage("sl"))
        assertEquals(false, isSupertonicLanguage("sl-SI"))
        assertEquals(true, isSupertonicLanguage("hr"))
        assertEquals(true, isSupertonicLanguage("en"))
    }

    @Test
    fun `the flag on restores Slovenian`() {
        assertEquals(true, isSupertonicLanguage("sl", slovenian = true))
        assertEquals("sl", supertonicLanguage("sl-SI", slovenian = true))
        assertEquals("sl", supertonicKeyLanguage(supertonic, "sl", slovenian = true))
    }

    @Test
    fun `a Slovenian book falls back to the device Slovenian voice`() {
        assertEquals("sl-local", voiceForBook(supertonic, "sl", { listOf(english, system) }, { "en-local" }, slovenian = false))
    }

    @Test
    fun `a Slovenian book without a device Slovenian voice falls back to the default voice`() {
        assertNull(voiceForBook(supertonic, "sl-SI", { listOf(english) }, { "en-local" }, slovenian = false))
    }

    @Test
    fun `an English book keeps its Supertonic voice and a device voice is never replaced`() {
        assertEquals(supertonic, voiceForBook(supertonic, "en", { listOf(system) }, { null }, slovenian = false))
        assertEquals(supertonic, voiceForBook(supertonic, null, { listOf(system) }, { null }, slovenian = false))
        assertEquals("en-local", voiceForBook("en-local", "sl", { listOf(system) }, { null }, slovenian = false))
    }

    @Test
    fun `the flag on keeps the Supertonic voice for a Slovenian book`() {
        assertEquals(supertonic, voiceForBook(supertonic, "sl", { listOf(system) }, { null }, slovenian = true))
    }
}
