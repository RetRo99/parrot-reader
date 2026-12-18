package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class OwnVoiceAudioSheetTest {
    @Test
    fun `the charging notice is never shown with the own voice chosen`() {
        assertEquals(false, showsPrepareAutoOnNotice(show = true, voiceId = "ownvoice:me"))
        assertEquals(false, showsPrepareAutoOnNotice(show = false, voiceId = "ownvoice:me"))
    }

    @Test
    fun `the charging notice is unchanged for other voices`() {
        assertEquals(true, showsPrepareAutoOnNotice(show = true, voiceId = "kokoro:af_heart"))
        assertEquals(true, showsPrepareAutoOnNotice(show = true, voiceId = null))
        assertEquals(false, showsPrepareAutoOnNotice(show = false, voiceId = null))
    }
}
