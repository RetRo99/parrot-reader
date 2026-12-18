package com.retro99.reader.ui.anki

import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.saved.domain.anki.AnkiVoiceProblem
import kotlin.test.Test
import kotlin.test.assertEquals

class AnkiVoiceStatusTest {

    private val system = TtsVoice("sys:en-us", "English (US)", "en-US")
    private val kokoro = TtsVoice("kokoro:0", "Heart", "en", isNeural = true, isDownloaded = true)
    private val kokoroMissing = TtsVoice("kokoro:1", "Bella", "en", isNeural = true, isDownloaded = false)
    private val supertonic = TtsVoice("supertonic:0", "F1 (female)", "en", isNeural = true, isDownloaded = true)
    private val all = listOf(system, kokoro, kokoroMissing, supertonic)

    private fun status(id: String?, terms: Boolean = true, default: TtsVoice? = system) = ankiVoiceStatus(id, all, default, terms)

    @Test
    fun `a system voice is ready`() {
        assertEquals(AnkiVoiceStatus.Ready("sys:en-us", "English (US)"), status("sys:en-us"))
    }

    @Test
    fun `no chosen voice means the phone default voice`() {
        assertEquals(AnkiVoiceStatus.Ready(null, "English (US)"), status(null))
    }

    @Test
    fun `no chosen voice and no default is unavailable`() {
        assertEquals(AnkiVoiceStatus.Problem(null, AnkiVoiceProblem.Unavailable), status(null, default = null))
    }

    @Test
    fun `a downloaded natural voice is ready`() {
        assertEquals(AnkiVoiceStatus.Ready("kokoro:0", "Heart"), status("kokoro:0"))
    }

    @Test
    fun `a natural voice whose pack is not on the phone is not ready`() {
        assertEquals(AnkiVoiceStatus.Problem("Bella", AnkiVoiceProblem.NotDownloaded), status("kokoro:1"))
    }

    @Test
    fun `Supertonic needs its terms accepted`() {
        assertEquals(AnkiVoiceStatus.Problem("F1 (female)", AnkiVoiceProblem.TermsNotAccepted), status("supertonic:0", terms = false))
        assertEquals(AnkiVoiceStatus.Ready("supertonic:0", "F1 (female)"), status("supertonic:0", terms = true))
    }

    @Test
    fun `Kokoro does not need the Supertonic terms`() {
        assertEquals(AnkiVoiceStatus.Ready("kokoro:0", "Heart"), status("kokoro:0", terms = false))
    }

    @Test
    fun `a voice that is gone is unavailable`() {
        assertEquals(AnkiVoiceStatus.Problem(null, AnkiVoiceProblem.Unavailable), status("sys:removed"))
    }
}
