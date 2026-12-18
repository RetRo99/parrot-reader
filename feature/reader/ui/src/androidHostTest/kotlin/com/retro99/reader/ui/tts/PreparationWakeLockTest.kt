package com.retro99.reader.ui.tts

import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** RA-14: preparing goes on with the screen off, and so does a live wait. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PreparationWakeLockTest {

    @Test fun `the preparation keep-alive holds a partial wake lock while it works and lets go after`() {
        val keepAlive = AndroidPreparationKeepAlive(ApplicationProvider.getApplicationContext())
        keepAlive.start()
        val lock = assertNotNull(ShadowPowerManager.getLatestWakeLock(), "no wake lock was taken")
        assertTrue(lock.isHeld)
        keepAlive.update(TtsChapterPreparationState.Running("c.xhtml", done = 1, total = 3))
        assertTrue(lock.isHeld)
        keepAlive.stop(TtsChapterPreparationState.Cancelled("c.xhtml"))
        assertFalse(lock.isHeld)
    }

    @Test fun `the player keeps a wake lock in a live wait while it is meant to be playing`() {
        assertTrue(holdsLiveWaitWakeLock(playWhenReady = true, playbackState = Player.STATE_ENDED))
        // Stopped (idle) is not a wait: stop() keeps playWhenReady, so idle must not hold it.
        assertFalse(holdsLiveWaitWakeLock(playWhenReady = true, playbackState = Player.STATE_IDLE))
        assertFalse(holdsLiveWaitWakeLock(playWhenReady = false, playbackState = Player.STATE_ENDED))
        // Ready and buffering are Media3's own wake mode's.
        assertEquals(false, holdsLiveWaitWakeLock(playWhenReady = true, playbackState = Player.STATE_READY))
    }
}
