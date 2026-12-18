package com.retro99.reader.ui.playback

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.retro99.reader.ui.navigator.HandOverGapStopReaderOpenStressTest
import com.retro99.reader.ui.tts.AndroidReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.HandOverGapStopStressTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A media-session Stop in the chapter gap, through the real [TtsSessionPlayer], controller and [AndroidReadAloudMediaSession]. */
private class RealStopChain {
    val controller = MediaPlaybackController()

    /** A fake session whose Stop requests come from the real Android session over the real controller. */
    fun session(): FakeReadAloudMediaSession {
        val real = AndroidReadAloudMediaSession(controller)
        return object : FakeReadAloudMediaSession() {
            override val stopRequests: Flow<Unit> get() = real.stopRequests
        }
    }

    fun stop() {
        val player = object : SimpleBasePlayer(Looper.getMainLooper()) {
            override fun getState(): State = State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                .build()
        }
        TtsSessionPlayer(player, { null }, {}, mediaSessionStopRequester({ true }, controller)).stop()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HandOverGapMediaSessionRealStopTest : HandOverGapStopStressTest() {
    private val chain = RealStopChain()
    override fun newMediaSession() = chain.session()
    override fun mediaSessionStop(session: FakeReadAloudMediaSession) { chain.stop() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HandOverGapMediaSessionRealStopReaderOpenTest : HandOverGapStopReaderOpenStressTest() {
    private val chain = RealStopChain()
    override fun newMediaSession() = chain.session()
    override fun mediaSessionStop(session: FakeReadAloudMediaSession) { chain.stop() }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsStopRequesterWiringTest {
    @Test
    fun `media session Stop invalidates a pending narration start outside device voice`() {
        val controller = MediaPlaybackController()
        val pending = assertNotNull(controller.takePlayback(7L))
        var rawStops = 0
        val raw = object : SimpleBasePlayer(Looper.getMainLooper()) {
            override fun getState(): State = State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                .build()

            override fun handleStop(): ListenableFuture<*> {
                rawStops++
                return Futures.immediateVoidFuture()
            }
        }
        val sessionPlayer = TtsSessionPlayer(raw, { null }, {}, mediaSessionStopRequester({ false }, controller))

        sessionPlayer.stop()

        assertEquals(1, rawStops)
        assertFalse(controller.mayStart(pending), "remote Stop left the suspended narration start valid")
    }

    @Test
    fun `the service stop wiring asks read aloud to stop while it holds the session`() = runTest(UnconfinedTestDispatcher()) {
        val controller = MediaPlaybackController()
        var requests = 0
        val job = launch { controller.ttsStopRequest.collect { requests++ } }

        assertEquals(true, mediaSessionStopRequester({ true }, controller)())
        assertEquals(1, requests, "the Stop never reached the controller's stop request")
        assertEquals(false, mediaSessionStopRequester({ false }, controller)())
        assertEquals(1, requests, "a Stop outside read aloud must not ask read aloud to stop")
        job.cancel()
    }

    /** The service cannot run on the host, so its source is read: the session player gets [mediaSessionStopRequester], not a stub. */
    @Test
    fun `the service passes the stop wiring to the session player`() {
        val service = java.io.File("src/androidMain/kotlin/com/retro99/reader/ui/playback/MediaPlaybackService.kt").readText()
        val stopBody = service.substringAfter("stopRequester = {", missingDelimiterValue = "")
            .substringBefore("\n            },").trimEnd()
        assertTrue(
            stopBody.endsWith("mediaSessionStopRequester({ playbackContentType == PlaybackContentType.TTS }, controller)()"),
            "The session player's Stop callback must return the real TTS Stop result",
        )
        assertTrue("playWhenReadyRequester = { carSpeech.request(it) || controller.onMediaSessionPlayWhenReady(playbackPlayer, it) }" in service)
    }
}
