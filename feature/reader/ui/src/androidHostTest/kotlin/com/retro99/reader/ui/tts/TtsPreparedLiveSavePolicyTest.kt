package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtsPreparedLiveSavePolicyTest {
    private val savedSettings = PreparedVoiceSettings("saved", "v1", 1f, 1f)

    @Test fun `live save writes only when the chapter is empty or has the exact settings`() {
        assertTrue(liveAudioSaveAllowed(PreparedChapterState.NotPrepared))
        assertTrue(liveAudioSaveAllowed(PreparedChapterState.Partial(1, 2)))
        assertFalse(liveAudioSaveAllowed(PreparedChapterState.Ready(100)))
        assertFalse(liveAudioSaveAllowed(PreparedChapterState.OtherSettings(savedSettings, true, 2, 2, 100)))
        assertFalse(liveAudioSaveAllowed(PreparedChapterState.OtherSettings(savedSettings, false, 1, 2, 50)))
    }
}
