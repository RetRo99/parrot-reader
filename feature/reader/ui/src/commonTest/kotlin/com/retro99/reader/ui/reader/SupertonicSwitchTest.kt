package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.KOKORO_VOICES
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.SUPERTONIC_VOICES
import com.retro99.reader.ui.tts.TtsVoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** RA-3 (Rok, 2026-10-18 "Just suggest"): the falling-behind line offers Supertonic for a Kokoro voice. */
class SupertonicSwitchTest {

    private val kokoro = KOKORO_VOICES.first().copy(isDownloaded = true)
    private val supertonic = SUPERTONIC_VOICES.map { voice -> voice.copy(isDownloaded = true, downloadSizeBytes = 66_000_000) }
    private val system = TtsVoice(id = "en-us-x-sfg-local", name = "System", locale = "en-US")
    private val voices = listOf(system, kokoro) + supertonic

    private fun switch(
        selected: String?,
        voices: List<TtsVoice> = this.voices,
        last: String? = null,
        terms: Boolean = true,
        preparing: NeuralVoicePackage? = null,
    ) = supertonicSwitch(selected, voices, last, terms, preparing)

    @Test
    fun `a Kokoro voice gets the button with the picker's first Supertonic voice`() {
        assertEquals(SupertonicSwitch(supertonic.first().id, needsTerms = false, downloadMb = null), switch(kokoro.id))
    }

    @Test
    fun `the Supertonic voice used last on this device wins`() {
        assertEquals(supertonic[6].id, switch(kokoro.id, last = supertonic[6].id)?.voiceId)
    }

    @Test
    fun `a last voice that is not a Supertonic voice here falls back to the first`() {
        assertEquals(supertonic.first().id, switch(kokoro.id, last = "supertonic:99")?.voiceId)
        assertEquals(supertonic.first().id, switch(kokoro.id, last = kokoro.id)?.voiceId)
    }

    @Test
    fun `no button for a Supertonic or a system voice`() {
        assertNull(switch(supertonic.first().id))
        assertNull(switch(system.id))
        assertNull(switch(null))
    }

    @Test
    fun `no button where there is no Supertonic voice`() {
        assertNull(switch(kokoro.id, voices = listOf(system, kokoro)))
    }

    @Test
    fun `no button while the Supertonic pack is downloading`() {
        assertNull(switch(kokoro.id, preparing = NeuralVoicePackage.SUPERTONIC))
    }

    @Test
    fun `a pack not on the phone carries the picker's size`() {
        val notHere = listOf(kokoro) + supertonic.map { voice -> voice.copy(isDownloaded = false) }
        assertEquals(66, switch(kokoro.id, voices = notHere)?.downloadMb)
    }

    @Test
    fun `the tap sends the voice picker's select intent once the terms are accepted`() {
        assertEquals(ReaderIntent.SelectTtsVoice(supertonic.first().id), switch(kokoro.id)?.intent)
    }

    @Test
    fun `terms first when not accepted and then the picker's accept-and-select intent`() {
        val result = switch(kokoro.id, terms = false)
        assertEquals(true, result?.needsTerms)
        assertEquals(ReaderIntent.AcceptSupertonicTermsAndSelect(supertonic.first().id), result?.intent)
    }
}
