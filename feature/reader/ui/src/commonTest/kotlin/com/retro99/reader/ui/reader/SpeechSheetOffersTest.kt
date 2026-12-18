package com.retro99.reader.ui.reader

import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0742: a server of a newer app's kind can be removed, not saved over, and the sheet says so. */
class SpeechSheetOffersTest {
    @Test
    fun `a server of a newer app's kind offers Remove and a note but no Save`() {
        assertEquals(SpeechSheetOffers(remove = true, save = false, newerAppNote = true), speechSheetOffers(SpeechEndpointConfig(fromNewerApp = true)))
    }

    @Test
    fun `no server offers Save only and a set up server offers Remove and Save`() {
        assertEquals(SpeechSheetOffers(remove = false, save = true, newerAppNote = false), speechSheetOffers(SpeechEndpointConfig()))
        assertEquals(SpeechSheetOffers(remove = true, save = true, newerAppNote = false), speechSheetOffers(SpeechEndpointConfig("https://tts.example.com/v1", "m", "v")))
    }
}
