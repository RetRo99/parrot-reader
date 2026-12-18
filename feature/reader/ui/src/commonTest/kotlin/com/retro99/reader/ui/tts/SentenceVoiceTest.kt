package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SentenceVoiceTest {
    private fun voice(id: String, locale: String, quality: Int = 0, latency: Int = 0, network: Boolean = false, neural: Boolean = false) =
        TtsVoice(id = id, name = id, locale = locale, quality = quality, latency = latency, requiresNetwork = network, isNeural = neural)

    private val voices = listOf(
        voice("en", "en-US"),
        voice("de-a", "de-DE", quality = 300),
        voice("de-b", "de-AT", quality = 500),
        voice("sl", "sl-SI"),
    )

    @Test fun `a voice of the language is found for a base tag`() {
        assertEquals("sl", resolveSentenceVoice("sl", null, voices, null)?.id)
    }

    @Test fun `a regional tag matches the same language`() {
        assertEquals("de-b", resolveSentenceVoice("de-CH", null, voices, null)?.id)
    }

    @Test fun `no voice of the language gives null`() {
        assertNull(resolveSentenceVoice("fr", null, voices, null))
    }

    @Test fun `voices that need the network are not used`() {
        assertNull(resolveSentenceVoice("sl", null, listOf(voice("sl", "sl-SI", network = true)), null))
    }

    @Test fun `neural voices are never chosen so no pack download can start`() {
        assertNull(resolveSentenceVoice("de", null, listOf(voice("kokoro:de", "de-DE", neural = true)), null))
    }

    @Test fun `the selected voice wins when it speaks the language`() {
        assertEquals("de-a", resolveSentenceVoice("de", "de-a", voices, "de-b")?.id)
    }

    @Test fun `the engine default wins over a better voice`() {
        assertEquals("de-a", resolveSentenceVoice("de", "en", voices, "de-a")?.id)
    }

    @Test fun `otherwise the highest quality voice then the lowest latency`() {
        assertEquals("de-b", resolveSentenceVoice("de", null, voices, null)?.id)
        val tie = listOf(voice("x", "it-IT", latency = 300), voice("y", "it-IT", latency = 100))
        assertEquals("y", resolveSentenceVoice("it", null, tie, null)?.id)
    }
}
