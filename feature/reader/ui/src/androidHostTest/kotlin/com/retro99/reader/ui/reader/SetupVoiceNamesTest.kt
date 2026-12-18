package com.retro99.reader.ui.reader

import com.retro99.onboarding.domain.SetupVoiceCatalog
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.kokoroSpeaker
import com.retro99.reader.ui.tts.KOKORO_VOICES
import com.retro99.reader.ui.tts.SUPERTONIC_VOICES
import com.retro99.reader.ui.tts.isSupertonicLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A voice picked in setup shows under the name and description the reader's voice picker gives the same Kokoro speaker. */
class SetupVoiceNamesTest {
    @Test
    fun `every setup voice is labelled as the reader picker labels it`() {
        VoiceId.entries.forEach { setup ->
            val picker = assertNotNull(KOKORO_VOICES.firstOrNull { it.id == "kokoro:${setup.kokoroSpeaker}" }, "no picker voice for ${setup.id}")
            assertEquals(picker.displayName(), setup.displayName, "name of ${setup.id}")
            assertEquals(picker.neuralVoiceDetails(), setup.details, "details of ${setup.id}")
        }
    }

    @Test
    fun `the catalogue is the reader's two voice lists with the reader's names`() {
        val reader = KOKORO_VOICES + SUPERTONIC_VOICES
        assertEquals(reader.map { it.id }.toSet(), SetupVoiceCatalog.all.map { it.id.readerId }.toSet())
        reader.forEach { voice ->
            val setup = assertNotNull(SetupVoiceCatalog.find(voice.id), voice.id)
            assertEquals(voice.displayName(), setup.name, voice.id)
            // Setup says the accent on every card (owner, 2026-11-30); the reader's Supertonic details carry none, and its English voices are US.
            val readerDetails = voice.neuralVoiceDetails().orEmpty()
            val expected = if (voice.id.startsWith("supertonic:")) "US · $readerDetails" else readerDetails
            assertEquals(expected, setup.details, voice.id)
        }
    }

    @Test
    fun `setup offers Supertonic in exactly the languages the reader speaks it`() {
        listOf("en", "de", "sl", "ja", "xx", "ar", "hr").forEach { language ->
            val offered = SetupVoiceCatalog.forLanguage(language, setOf(com.retro99.onboarding.domain.VoiceEngine.Supertonic)).isNotEmpty()
            assertEquals(isSupertonicLanguage(language, slovenian = false), offered, language)
        }
    }
}
