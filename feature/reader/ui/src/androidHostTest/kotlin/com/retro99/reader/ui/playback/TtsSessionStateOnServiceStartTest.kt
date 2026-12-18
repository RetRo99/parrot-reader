package com.retro99.reader.ui.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The engine sends its state only when it changes. A playback service that starts (or is
 * recreated) in the middle of a wait must take the state the engine already has, or it shows
 * no buffering and holds no wake lock until the next change.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsSessionStateOnServiceStartTest {

    @Test
    fun `a service started mid-wait takes the engine's state and holds the wake lock`() {
        val controller = MediaPlaybackController()
        controller.updateTtsSessionState(running = true, audible = false, holdsSentence = true)

        // Attached but not created: onCreate needs the app's Koin graph.
        val service = Robolectric.buildService(MediaPlaybackService::class.java).get()
        val player = ExoPlayer.Builder(service).build()
        val session = MediaLibrarySession.Builder(service, player, object : MediaLibrarySession.Callback {}).build()
        try {
            controller.onServiceCreated(service, player, session)
            shadowOf(Looper.getMainLooper()).idle()

            val wakeLock = assertNotNull(ShadowPowerManager.getLatestWakeLock(), "no wake lock taken")
            assertTrue(wakeLock.isHeld, "the wait's wake lock is not held")
        } finally {
            controller.onServiceDestroyed()
            session.release()
            player.release()
        }
    }

    @Test
    fun `after read-aloud stops a service created next takes no wake lock`() {
        val controller = MediaPlaybackController()
        controller.updateTtsSessionState(running = true, audible = false, holdsSentence = true)
        controller.stop()

        val service = Robolectric.buildService(MediaPlaybackService::class.java).get()
        val player = ExoPlayer.Builder(service).build()
        val session = MediaLibrarySession.Builder(service, player, object : MediaLibrarySession.Callback {}).build()
        try {
            controller.onServiceCreated(service, player, session)
            shadowOf(Looper.getMainLooper()).idle()

            assertNull(ShadowPowerManager.getLatestWakeLock()?.takeIf { it.isHeld }, "a stale read-aloud wait took the wake lock")
        } finally {
            controller.onServiceDestroyed()
            session.release()
            player.release()
        }
    }
}
