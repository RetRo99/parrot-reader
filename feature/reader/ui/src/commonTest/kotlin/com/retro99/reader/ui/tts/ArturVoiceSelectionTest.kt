package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArturVoiceSelectionTest {
    private val kokoro = KOKORO_VOICES.first().id
    private val artur = TtsVoice(id = ARTUR_VOICE_ID, name = "Artur", locale = "sl-SI", isNeural = true, isDownloaded = true)
    private val arturMissing = artur.copy(isDownloaded = false)
    private val systemSl = TtsVoice(id = "sl-local", name = "sl", locale = "sl-SI")
    private val systemEn = TtsVoice(id = "en-local", name = "en", locale = "en-US")

    private fun pick(saved: String?, language: String?, vararg voices: TtsVoice, flag: Boolean = true) =
        voiceForBook(saved, language, { voices.toList() }, { null }, artur = flag)

    @Test
    fun `the flag is off until the owner approves the sound`() {
        assertEquals(false, SLOVENIAN_ARTUR_VOICE)
    }

    @Test
    fun `a Slovenian book is read by artur when it is installed and the flag is on`() {
        assertEquals(ARTUR_VOICE_ID, pick(kokoro, "sl", artur, systemSl))
        assertEquals(ARTUR_VOICE_ID, pick("en-local", "sl-SI", artur, systemSl, systemEn))
    }

    @Test
    fun `a Slovenian book keeps the usual voice when artur is not installed`() {
        assertEquals(kokoro, pick(kokoro, "sl", arturMissing, systemSl))
        assertEquals("sl-local", pick(SUPERTONIC_VOICES.first().id, "sl", arturMissing, systemSl))
    }

    @Test
    fun `other languages keep the chosen voice`() {
        assertEquals(kokoro, pick(kokoro, "en", artur, systemSl))
        assertEquals(kokoro, pick(kokoro, null, artur, systemSl))
        assertEquals("en-local", pick("en-local", "de", artur, systemEn))
    }

    @Test
    fun `a saved artur never reads another language`() {
        assertEquals("en-local", pick(ARTUR_VOICE_ID, "en", artur, systemSl, systemEn))
        assertNull(pick(ARTUR_VOICE_ID, "de", artur, systemSl))
    }

    @Test
    fun `with the flag off nothing changes for a Slovenian book`() {
        assertEquals(kokoro, pick(kokoro, "sl", artur, systemSl, flag = false))
    }

    @Test
    fun `a saved artur on a Slovenian book falls back to the device voice when the pack is not installed`() {
        assertEquals("sl-local", pick(ARTUR_VOICE_ID, "sl", arturMissing, systemSl, systemEn))
    }

    @Test
    fun `a saved artur on a platform with no Piper engine falls back to the device voice`() {
        // artur is not listed at all (iPhone, web), e.g. a voice id synced from another device
        assertEquals("sl-local", pick(ARTUR_VOICE_ID, "sl", systemSl, systemEn))
        assertEquals("sl-local", pick(ARTUR_VOICE_ID, "sl-SI", systemSl))
    }

    @Test
    fun `a saved artur with the flag off falls back to the device voice`() {
        assertEquals("sl-local", pick(ARTUR_VOICE_ID, "sl", artur, systemSl, flag = false))
    }

    @Test
    fun `a saved artur with no device Slovenian voice falls back to the default voice`() {
        assertNull(pick(ARTUR_VOICE_ID, "sl", arturMissing, systemEn))
    }
}
