package com.retro99.reader.ui.tts

import com.retro99.base.ownvoice.OwnVoiceAvailability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A saved "ownvoice:me" (it syncs with the settings) on a phone that cannot run it. */
class OwnVoiceFallbackTest {
    private val device = TtsVoice(id = "en-local", name = "en", locale = "en-US")
    private val own = OWN_VOICE_ENTRY.copy(isDownloaded = true)

    @Test
    fun `every reason a phone cannot run the own voice leaves it out of the voice list`() {
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.Hidden, modelInstalled = true, hasSample = true)) // the flag off
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.TooLittleMemory, modelInstalled = true, hasSample = true))
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.Unsupported, modelInstalled = true, hasSample = true))
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.CrashedOnLoad, modelInstalled = true, hasSample = true))
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.Available, modelInstalled = false, hasSample = true))
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.Available, modelInstalled = true, hasSample = false))
    }

    @Test
    fun `a saved own voice that is not in the list reads in the device voice for the book`() =
        assertEquals("en-local", voiceForBook(OWN_VOICE_ID, "en", { listOf(device) }, { "en-local" }))

    @Test
    fun `with no device voice for the book it is the device default and never the own voice`() =
        assertNull(voiceForBook(OWN_VOICE_ID, "en", { emptyList() }, { null }))

    @Test
    fun `the own voice reads where the phone can run it`() =
        assertEquals(OWN_VOICE_ID, voiceForBook(OWN_VOICE_ID, "en", { listOf(device, own) }, { "en-local" }))

    @Test
    fun `the saved choice is not stuck on the fallback - the voice is back once the phone can run it`() {
        var voices = listOf(device)
        val read = { voiceForBook(OWN_VOICE_ID, "en", { voices }, { "en-local" }) }
        assertEquals("en-local", read())
        voices = listOf(device, own) // the model was downloaded, or the recording arrived from Parrot Cloud
        assertEquals(OWN_VOICE_ID, read())
    }
}
