package com.retro99.reader.ui.media

import kotlin.test.Test
import kotlin.test.assertEquals

class MediaOverlayPlaybackSpeedTest {

    @Test
    fun `recorded narration restores its own speed after shared read aloud changes the player`() {
        var sharedPlayerSpeed = 1f
        val narrationSpeed = MediaOverlayPlaybackSpeed { speed -> sharedPlayerSpeed = speed }
        narrationSpeed.select(1.5f)

        sharedPlayerSpeed = 0.833f
        narrationSpeed.restoreForPlayback()

        assertEquals(1.5f, sharedPlayerSpeed)
    }
}
