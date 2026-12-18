package com.retro99.reader.ui.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.retro99.reader.ui.tts.TtsChapterTimeline
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * F20b B: read aloud's notification timeline is already in heard time (2.0x lengths). The
 * player's own speed (1.33 for Supertonic at 2.0x, or a prepared chapter's) must not move
 * the notification's clock again.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsSessionPlayerSpeedTest {

    private val timeline = TtsSessionTimeline(TtsChapterTimeline.fromDurations(listOf(750L, 750L)), 0)

    @Test
    fun `the session reports 1x while read aloud plays a clip sped up by the player - pitch kept`() {
        val session = TtsSessionPlayer(player = SpeedPlayer(), timelineProvider = { timeline }, seekRequester = {})
        assertEquals(PlaybackParameters(1f, 1.2f), session.playbackParameters)
    }

    @Test
    fun `other audio keeps the player's speed`() {
        val session = TtsSessionPlayer(player = SpeedPlayer(), timelineProvider = { null }, seekRequester = {})
        assertEquals(4f / 3f, session.playbackParameters.speed, 0.001f)
    }

    @Test
    fun `during read aloud a controller cannot set speed - the clip keeps the engine's speed`() {
        val player = SpeedPlayer()
        val session = TtsSessionPlayer(player = player, timelineProvider = { timeline }, seekRequester = {})
        assertFalse(session.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH))
        session.setPlaybackSpeed(2f)
        assertEquals(4f / 3f, player.speed, 0.001f)
    }

    @Test
    fun `outside read aloud a controller still sets speed`() {
        val player = SpeedPlayer()
        val session = TtsSessionPlayer(player = player, timelineProvider = { null }, seekRequester = {})
        assertTrue(session.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH))
        session.setPlaybackSpeed(2f)
        assertEquals(2f, player.speed, 0.001f)
    }

    private class SpeedPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        var speed = 4f / 3f

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(listOf(MediaItemData.Builder("tts:book:0").build()))
            .setPlaybackState(Player.STATE_READY)
            .setPlaybackParameters(PlaybackParameters(speed, 1.2f))
            .build()

        override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
            speed = playbackParameters.speed
            return Futures.immediateVoidFuture()
        }
    }
}
