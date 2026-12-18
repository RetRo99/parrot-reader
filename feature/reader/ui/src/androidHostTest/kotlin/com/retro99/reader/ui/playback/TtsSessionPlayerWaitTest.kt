package com.retro99.reader.ui.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.retro99.reader.ui.tts.TtsChapterTimeline
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D2: in a read-aloud wait ExoPlayer has played its last clip and is ENDED. Media3's play
 * handling then seeks to the default position, which the session player turned into a seek
 * to the chapter's first sentence. While a sentence is held, the session reports buffering
 * and Play never asks for position 0.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsSessionPlayerWaitTest {

    private val seeks = mutableListOf<Long>()
    private val wrapped = EndedPlayer()
    private val timeline = TtsSessionTimeline(TtsChapterTimeline.fromDurations(listOf(2_000L, 2_000L, 2_000L)), 1)

    private var held = false

    private fun sessionPlayer(holds: Boolean): TtsSessionPlayer {
        held = holds
        return TtsSessionPlayer(
            player = wrapped,
            timelineProvider = { timeline },
            seekRequester = { seeks += it },
            holdsSentence = { held },
        )
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** What a listener heard: onPlaybackStateChanged, and the player as seen from onEvents. */
    private class Heard(private val name: String) : Player.Listener {
        val calls = mutableListOf<String>()

        override fun onPlaybackStateChanged(playbackState: Int) {
            calls += "$name state=$playbackState"
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                calls += "$name events state=${player.playbackState} playWhenReady=${player.playWhenReady}"
            }
        }
    }

    /**
     * Every listener, the notification's onEvents-only reader included, hears BUFFERING with
     * play-when-ready for a wait and READY when audio plays again. Release builds are
     * minified, so this must not hang on Player.Listener method names.
     */
    @Test
    fun `every listener hears buffering with play-when-ready in a wait and ready after`() {
        val session = sessionPlayer(holds = false)
        val stateReader = Heard("a")
        val eventsOnly = object : Player.Listener {
            val calls = mutableListOf<String>()
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                    calls += "events state=${player.playbackState} playWhenReady=${player.playWhenReady}"
                }
            }
        }
        session.addListener(stateReader)
        session.addListener(eventsOnly)
        assertEquals(Player.STATE_ENDED, session.playbackState, "nothing held yet")

        held = true
        session.onHoldsSentenceChanged()
        idle()
        assertEquals(Player.STATE_BUFFERING, session.playbackState)
        assertTrue(session.playWhenReady)

        wrapped.setState(Player.STATE_READY)
        idle()

        val buffering = Player.STATE_BUFFERING
        val ready = Player.STATE_READY
        assertEquals(
            listOf(
                "a state=$buffering", "a events state=$buffering playWhenReady=true",
                "a state=$ready", "a events state=$ready playWhenReady=true",
            ),
            stateReader.calls,
        )
        assertEquals(
            listOf("events state=$buffering playWhenReady=true", "events state=$ready playWhenReady=true"),
            eventsOnly.calls,
        )
    }

    @Test
    fun `a listener added twice is called once and removeListener stops it`() {
        val session = sessionPlayer(holds = false)
        val heard = Heard("a")
        session.addListener(heard)
        session.addListener(heard)
        assertEquals(Player.STATE_ENDED, session.playbackState, "nothing held yet")

        held = true
        session.onHoldsSentenceChanged()
        idle()
        assertEquals(1, heard.calls.count { it.startsWith("a state=") }, "called ${heard.calls}")

        session.removeListener(heard)
        wrapped.setState(Player.STATE_READY)
        idle()
        assertEquals(1, heard.calls.count { it.startsWith("a state=") }, "still called after remove: ${heard.calls}")
    }

    /** A session player made in the middle of a wait (service recreated) starts in BUFFERING. */
    @Test
    fun `a session player created mid-wait reports buffering to its first listener`() {
        val session = sessionPlayer(holds = true)
        val heard = Heard("a")
        session.addListener(heard)

        assertEquals(Player.STATE_BUFFERING, session.playbackState)
        assertTrue(session.playWhenReady)
    }

    @Test
    fun `Play in a running wait does not seek to the chapter start and reports buffering`() {
        val session = sessionPlayer(holds = true)

        Util.handlePlayButtonAction(session)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(emptyList(), seeks, "Play in the wait asked for a chapter position")
        assertEquals(Player.STATE_BUFFERING, session.playbackState, "the wait is reported as ended")
    }

    @Test
    fun `seekToDefaultPosition while a sentence is held keeps the place`() {
        val session = sessionPlayer(holds = true)

        session.seekToDefaultPosition()

        assertEquals(emptyList(), seeks)
    }

    @Test
    fun `Play after a pause in a wait resumes without a seek`() {
        wrapped.wantsPlay = false
        val session = sessionPlayer(holds = true)

        Util.handlePlayButtonAction(session)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(emptyList(), seeks)
        assertTrue(wrapped.wantsPlay, "Play did not lift the pause")
    }

    @Test
    fun `with no sentence held an ended player is reported as ended`() {
        val session = sessionPlayer(holds = false)

        assertEquals(Player.STATE_ENDED, session.playbackState)
    }

    /**
     * The session and Media3's notification controller learn play-when-ready, timeline and
     * every other change through the listener. Media3 starts the service in the foreground
     * only when that controller sees play-when-ready; with those callbacks dropped the service
     * never left the background and Android stopped it with the screen off.
     */
    @Test
    fun `a listener on the session player hears play-when-ready changes and events`() {
        val session = sessionPlayer(holds = true)
        val heard = mutableListOf<String>()
        session.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                heard += "playWhenReady=$playWhenReady"
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED)) heard += "events"
            }
        })

        session.pause()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("playWhenReady=false", "events"), heard)
    }

    private class EndedPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        var wantsPlay = true
        private var playerState = Player.STATE_ENDED

        fun setState(state: Int) {
            playerState = state
            invalidateState()
        }

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(listOf(MediaItemData.Builder("tts:book:0").build()))
            .setPlaybackState(playerState)
            .setPlayWhenReady(wantsPlay, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .build()

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            wantsPlay = playWhenReady
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> =
            Futures.immediateVoidFuture()
    }
}
