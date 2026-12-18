package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.KOKORO_VOICES
import com.retro99.reader.ui.tts.SUPERTONIC_VOICES
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** RA-3: LastSupertonicVoice is written only when a Supertonic voice is really selected. */
class LastSupertonicVoiceTest {

    private val downloaded = SUPERTONIC_VOICES[3].copy(isDownloaded = true)
    private val notDownloaded = SUPERTONIC_VOICES[3].copy(isDownloaded = false)

    @Test
    fun `a downloaded Supertonic voice with terms accepted is saved`() {
        assertEquals(downloaded.id, lastSupertonicVoiceToSave(downloaded.id, downloaded, hasAcceptedTerms = true))
    }

    @Test
    fun `a Supertonic voice still waiting for its pack is not saved`() {
        assertNull(
            lastSupertonicVoiceToSave(notDownloaded.id, notDownloaded, hasAcceptedTerms = true),
            "Saved a voice whose download has not finished",
        )
    }

    @Test
    fun `a Supertonic voice without accepted terms is not saved`() {
        assertNull(
            lastSupertonicVoiceToSave(downloaded.id, downloaded, hasAcceptedTerms = false),
            "Saved a voice the terms sheet still blocks",
        )
    }

    @Test
    fun `Kokoro and the system voice are not saved`() {
        val kokoro = KOKORO_VOICES.first().copy(isDownloaded = true)
        assertNull(lastSupertonicVoiceToSave(kokoro.id, kokoro, hasAcceptedTerms = true))
        assertNull(lastSupertonicVoiceToSave(null, null, hasAcceptedTerms = true))
    }
}
