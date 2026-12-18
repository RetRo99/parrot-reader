package com.retro99.reader.ui.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.tts.AndroidReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.TtsChapterTimeline
import com.retro99.reader.ui.tts.TtsPlaybackInfo
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toOkioPath
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * QA-BUG-1192, on the narrowest real class that receives a headset, Bluetooth or `media dispatch stop`
 * key: the media session calls [TtsSessionPlayer.stop] (the MediaLibrarySession itself needs the service
 * and cannot run on the host). The Stop goes through the real controller and [AndroidReadAloudMediaSession]
 * to the real engine, which ends its session as the in-app Stop does.
 */
@OptIn(UnstableApi::class)
@ExperimentalCoroutinesApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsSessionPlayerStopTest {

    private val directory = Files.createTempDirectory("tts-session-stop").toFile()
    private val enginePlayer = FakeTtsEnginePlayer()
    private val wrapped = StoppablePlayer()
    private val controller by lazy { MediaPlaybackController() }
    private var engine: TtsReadAloudEngine? = null
    private var tts = true

    private val timeline = TtsSessionTimeline(TtsChapterTimeline.fromDurations(listOf(2_000L, 2_000L, 2_000L)), 1)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteRecursively()
    }

    /** The session player as the service builds it: a Stop while read aloud holds the session goes to the controller. */
    private fun sessionPlayer() = TtsSessionPlayer(
        player = wrapped,
        timelineProvider = { timeline },
        seekRequester = {},
        stopRequester = mediaSessionStopRequester({ tts }, controller),
    )

    private fun TestScope.startReading(): TtsReadAloudEngine {
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = FakeSentenceAudioSource(directory.toOkioPath()),
            mediaSession = AndroidReadAloudMediaSession(controller),
            playerProvider = FakeTtsEnginePlayerProvider(enginePlayer),
            mainContext = StandardTestDispatcher(testScheduler),
        ).also { engine = it }
        created.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        created.setSentences(List(3) { index -> TtsSentence(index, "p$index", "Sentence $index.") })
        launch {
            created.playFrom(index = 0, voiceId = "en-us", rate = 1f, pitch = 1f, completeChapterOnEnd = true, showPlaybackNotification = true)
        }
        runCurrent()
        enginePlayer.reportPlaylistItem()
        enginePlayer.reportReady()
        enginePlayer.reportPlaying(true)
        runCurrent()
        return created
    }

    @Test
    fun `QA-BUG-1192 a Stop on the session player ends read aloud like the in-app Stop`() = runTest {
        val reading = startReading()
        assertTrue(reading.isSessionRunning.value)

        sessionPlayer().stop()
        runCurrent()

        assertFalse(reading.isSessionRunning.value, "the media-session Stop left read aloud running")
        assertEquals(null, reading.currentSentence.value)
        assertEquals(0, wrapped.stops, "the player is stopped by the engine's own stop, not by the session twice")
    }

    @Test
    fun `a Stop on the session player with nothing from read aloud stops the player`() = runTest {
        tts = false

        sessionPlayer().stop()
        runCurrent()

        assertEquals(1, wrapped.stops)
    }

    private class StoppablePlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        var stops = 0

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(listOf(MediaItemData.Builder("tts:book:0").build()))
            .setPlaybackState(Player.STATE_READY)
            .build()

        override fun handleStop(): ListenableFuture<*> {
            stops++
            return Futures.immediateVoidFuture()
        }
    }
}
