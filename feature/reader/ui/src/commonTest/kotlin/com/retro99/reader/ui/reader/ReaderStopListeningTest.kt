package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class ReaderStopListeningTest {

    @Test
    fun `stopping narration dispatches to its stop action`() {
        var narrationStops = 0
        var deviceVoiceStops = 0

        dispatchStopListening(
            source = ListenSource.NARRATION,
            stopNarration = { narrationStops++ },
            stopDeviceVoice = { deviceVoiceStops++ },
        )

        assertEquals(1, narrationStops)
        assertEquals(0, deviceVoiceStops)
    }
}
