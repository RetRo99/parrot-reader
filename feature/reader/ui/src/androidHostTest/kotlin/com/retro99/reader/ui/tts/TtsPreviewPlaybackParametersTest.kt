package com.retro99.reader.ui.tts

import com.retro99.reader.ui.tts.TtsPreviewPlayer.Companion.previewPlaybackParameters
import kotlin.test.Test
import kotlin.test.assertEquals

/** F20b A: "Preview voice" sounds at the speed reading plays. */
class TtsPreviewPlaybackParametersTest {

    @Test
    fun `Supertonic at 2 point 0 previews its 1 point 5 clip at 2 point 0 over 1 point 5 - pitch kept`() {
        val parameters = previewPlaybackParameters("supertonic:9", rate = 2f, pitch = 1.2f)
        assertEquals(2f / 1.5f, parameters.speed, 0.001f)
        assertEquals(1.2f, parameters.pitch, 0.001f)
    }

    @Test
    fun `Kokoro and the system voice preview at 1 point 0 - unchanged`() {
        assertEquals(1f, previewPlaybackParameters("kokoro:heart", rate = 2f, pitch = 1f).speed)
        assertEquals(1f, previewPlaybackParameters("en-us-x-sfg-local", rate = 2f, pitch = 1.5f).speed)
        assertEquals(1f, previewPlaybackParameters("en-us-x-sfg-local", rate = 2f, pitch = 1.5f).pitch)
        assertEquals(1f, previewPlaybackParameters("supertonic:9", rate = 1.2f, pitch = 1f).speed)
    }
}
