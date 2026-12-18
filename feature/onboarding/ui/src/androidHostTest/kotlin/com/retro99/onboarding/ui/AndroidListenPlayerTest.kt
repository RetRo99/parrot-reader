package com.retro99.onboarding.ui

import android.media.MediaPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.io.File

/** The Android player must report a playback error that arrives after load() returned (the fallback depends on it). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidListenPlayerTest {
    private fun loaded(): AndroidListenPlayer {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(File(context.cacheDir, "onboarding-listen.m4a").path),
            ShadowMediaPlayer.MediaInfo(5000, 0),
        )
        return AndroidListenPlayer(context).also { it.load("", ByteArray(16)) }
    }

    @Test
    fun aPlaybackErrorAfterLoadIsReported() {
        val player = loaded()
        assertFalse(player.hasFailed)
        shadowOf(player.mp!!).invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
        assertTrue(player.hasFailed)
    }

    @Test
    fun theFlagClearsOnTheNextLoadAndOnRelease() {
        val player = loaded()
        shadowOf(player.mp!!).invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
        player.load("", ByteArray(16))
        assertFalse(player.hasFailed)
        shadowOf(player.mp!!).invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
        player.release()
        assertFalse(player.hasFailed)
    }
}
