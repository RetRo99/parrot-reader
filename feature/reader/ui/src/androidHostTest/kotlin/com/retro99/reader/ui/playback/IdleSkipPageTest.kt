package com.retro99.reader.ui.playback

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * An idle skip (no player yet) takes no page mark, and needs none: with no service, narration
 * has no sentence to turn a page to, and a page event finds no clip to seek, so the chosen
 * position stays (AndroidAudioController.updatePositionForFragment returns on a null clip).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IdleSkipPageTest {

    @Test
    fun `with no player an idle skip turns no page and a page event cannot seek`() {
        val controller = MediaPlaybackController()
        controller.setInitialPosition(Any(), 35_947L)

        assertNull(controller.currentPlayer)
        assertNull(controller.currentLocator.value)
        assertNull(controller.findClipForFragment("ch1.xhtml-sentence0"))
        assertEquals(35_947L, controller.normalizedPosition.value)
    }
}
