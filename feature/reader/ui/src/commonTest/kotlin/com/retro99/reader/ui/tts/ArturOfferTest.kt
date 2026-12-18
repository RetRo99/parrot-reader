package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArturOfferTest {
    private val missing = ARTUR_VOICE.copy(isDownloaded = false, downloadSizeBytes = 63_000_000)
    private val installed = missing.copy(isDownloaded = true)

    private fun offer(language: String?, vararg voices: TtsVoice, answered: Boolean = false, enabled: Boolean = true) =
        arturToOffer(language, voices.toList(), answered, enabled)

    @Test
    fun `a Slovenian book offers artur once when it is not installed`() {
        assertEquals(missing, offer("sl", missing))
        assertEquals(missing, offer("sl-SI", missing))
        assertEquals(missing, offer("SL", missing))
    }

    @Test
    fun `an answered language is not offered again`() {
        assertNull(offer("sl", missing, answered = true))
    }

    @Test
    fun `no offer while the voice is switched off or for another language`() {
        assertNull(offer("sl", missing, enabled = false))
        assertNull(offer("en", missing))
        assertNull(offer(null, missing))
    }

    @Test
    fun `no offer when artur is installed or not listed`() {
        assertNull(offer("sl", installed))
        assertNull(offer("sl"))
        assertNull(offer("sl", KOKORO_VOICES.first()))
    }

    @Test
    fun `the offer is off while the switch is off`() {
        assertNull(arturToOffer("sl", listOf(missing), answered = false))
    }

    @Test
    fun `only a button answers the offer and a scrim tap or back press keeps it`() {
        assertEquals(true, ArturOfferAnswer.Download.endsOffer())
        assertEquals(true, ArturOfferAnswer.Decline.endsOffer())
        assertEquals(false, ArturOfferAnswer.Dismiss.endsOffer())
    }
}
