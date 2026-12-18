package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.ListeningSession
import com.retro99.reader.ui.playback.ListeningSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * QA-BUG-1192: a Stop from the media session (headset, Bluetooth, `cmd media_session dispatch stop`)
 * does what the in-app Stop does. Mid-chapter it used to leave the engine neither playing nor
 * paused, with a spinner and silence; the session's stop request now reaches the engine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaSessionStopTest {

    private val directory: Path = createTestDirectory("media-session-stop")
    private val mediaSession = FakeReadAloudMediaSession()
    private val player = FakeTtsEnginePlayer()
    private val audio = FakeSentenceAudioSource(directory)
    private var engine: TtsReadAloudEngine? = null

    private val sentences = List(5) { index -> TtsSentence(index, "p$index", "Sentence $index.") }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    private fun TestScope.newEngine(): TtsReadAloudEngine = TtsReadAloudEngine(
        synthesizer = FakeTtsSynthesizer(),
        audioGenerator = audio,
        mediaSession = mediaSession,
        playerProvider = FakeTtsEnginePlayerProvider(player),
        mainContext = StandardTestDispatcher(testScheduler),
    ).also { engine = it }

    private fun TestScope.start(engine: TtsReadAloudEngine) {
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        engine.setSentences(sentences)
        launch {
            engine.playFrom(
                index = 0, voiceId = "en-us", rate = 1f, pitch = 1f,
                completeChapterOnEnd = true, showPlaybackNotification = false,
            )
        }
        advanceUntilIdle()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        advanceUntilIdle()
    }

    @Test
    fun `changing mini player speed keeps the paused sentence and refuses another book`() = runTest {
        val engine = newEngine()
        start(engine)
        engine.pause()
        val sentence = engine.currentSentenceIndex
        val current = ListeningSession("local", "book-1", BookType.EBOOK, ListeningSource.ReadAloud)

        assertFalse(engine.setListeningRate(current.copy(bookUuid = "other-book"), 1.25f))
        assertTrue(engine.setListeningRate(current, 1.25f))
        advanceUntilIdle()

        assertEquals(1.25f, engine.sessionRate)
        assertEquals(sentence, engine.currentSentenceIndex)
        assertFalse(engine.isSessionRunning.value)
    }

    /** What ExoPlayer and the session do with a Stop key: the player stops, the engine hears a pause, the session asks for the stop. */
    private fun mediaSessionStop() {
        player.stop()
        player.reportOutsidePause()
        mediaSession.requestStop()
    }

    @Test
    fun `QA-BUG-1192 a media-session Stop mid-chapter ends the session like the in-app Stop`() = runTest {
        val engine = newEngine()
        start(engine)
        assertTrue(engine.isSessionRunning.value)

        mediaSessionStop()
        advanceUntilIdle()

        assertFalse(engine.isSessionRunning.value, "the session still runs")
        assertFalse(engine.isPlaying.value)
        assertFalse(engine.isLoading.value, "the pause button would show a spinner")
        assertNull(engine.currentSentence.value)
    }

    @Test
    fun `QA-BUG-1192 after a media-session Stop the next Play starts at once`() = runTest {
        val engine = newEngine()
        start(engine)
        mediaSessionStop()
        advanceUntilIdle()

        start(engine)

        assertTrue(engine.isSessionRunning.value)
        assertTrue(engine.isPlaying.value)
        assertEquals(0, engine.currentSentence.value?.index)
    }
}
