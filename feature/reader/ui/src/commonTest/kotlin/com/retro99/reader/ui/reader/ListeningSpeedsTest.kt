package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsSpeechRate
import kotlin.test.Test
import kotlin.test.assertEquals

class ListeningSpeedsTest {

    @Test
    fun halfSpeedIsOfferedAndTheVoicesCanSpeakAtEverySpeed() {
        assertEquals(listOf(0.5f, 0.8f, 1f, 1.25f, 1.5f, 2f), LISTENING_SPEEDS)
        assertEquals(LISTENING_SPEEDS, LISTENING_SPEEDS.map(TtsSpeechRate::coerce))
    }
}
