package com.retro99.reader.ui.tts


import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

/**
 * Crossing a chapter boundary must not take the playback service down with it (TTS-F30).
 *
 * On the Samsung, with the screen off, the end of chapter 6 stopped the service; the next
 * chapter started it again, but a service started from the background cannot be promoted
 * — `startForegroundService() not allowed due to mAllowStartForeground false`, logged
 * twenty-odd times — so it stayed an ordinary background service and the system stopped
 * it 58 s later, eight sentences into the new chapter. The handover therefore has to keep
 * the service's player, and its audio, so the notification and the foreground promotion
 * both survive into the next chapter.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsChapterHandoverTest {
    private val directory = createTestDirectory("tts-chapter-handover")
    private val player = FakeTtsEnginePlayer().apply { reportsPlaybackItself = true }
    private val source = FakeSentenceAudioSource(directory)
    private val sentences = (0..1).map { TtsSentence(it, "p$it", "Sentence $it.") }
    private lateinit var engine: TtsReadAloudEngine
    private val session = FakeReadAloudMediaSession()

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @AfterTest fun tearDown() {
        if (::engine.isInitialized) engine.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    /** Reads both sentences of the chapter on the service's player, to its very end. */
    private suspend fun TestScope.readToChapterEnd(completeChapterOnEnd: Boolean) {
        engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source, session,
            FakeTtsEnginePlayerProvider(player), StandardTestDispatcher(testScheduler),
        )
        engine.setPlaybackInfo(info)
        engine.setSentences(sentences)
        engine.playFrom(
            index = 0, voiceId = "en-us", rate = 1f, pitch = 1f,
            completeChapterOnEnd = completeChapterOnEnd, showPlaybackNotification = true,
        )
        runCurrent()
        assertTrue(engine.isPlaying.value, "setup did not reach audible playback")
        player.commands.clear()
        // Sentence 0 plays out, then sentence 1, then the queue is done.
        player.finishCurrentItem()
        runCurrent()
        assertEquals(1, engine.currentSentenceIndex)
        player.reportEnded()
        runCurrent()
    }

    @Test
    fun `a chapter handed over for auto advance keeps the service player and its audio`() = runTest {
        var completions = 0
        readToChapterEnd(completeChapterOnEnd = true)
        backgroundScope.launch { engine.chapterCompleted.collect { completions++ } }
        runCurrent()

        assertFalse(
            player.commands.any { it == "stop" || it == "clearItems" },
            "the handover emptied the service player: ${player.commands}",
        )
        assertTrue(player.itemCount > 0, "the service player was left with no audio at all")
        assertEquals(1, player.listenerCount, "the engine let go of the service player")
        // The session itself is over until the next chapter starts, so the screen is honest.
        assertFalse(engine.isSessionRunning.value)
        assertFalse(engine.isPlaying.value)
        assertEquals(-1, engine.currentSentenceIndex)
    }

    @Test
    fun `a chapter that ends with no auto advance lets the service player go`() = runTest {
        readToChapterEnd(completeChapterOnEnd = false)

        assertEquals(
            0, player.listenerCount,
            "nothing is coming next, so the engine should have let the player go",
        )
        assertFalse(engine.isSessionRunning.value)
    }

    /**
     * The hand-over's page move once reached the controller as `engine.stop()` and took the
     * service down (TTS-F30). Since RA-47 the controller sends no stop for it, so a stop
     * in the hand-over is the user's, or the gap's that nothing will continue (F13b 1): it
     * lets the service go as any Stop does.
     */
    @Test
    fun `a stop in the hand-over lets the service player go`() = runTest {
        readToChapterEnd(completeChapterOnEnd = true)

        engine.stop()
        runCurrent()

        assertEquals(1, session.stops, "the stop in the hand-over kept the media service")
        assertEquals(0, player.listenerCount, "the stop in the hand-over kept the service player")
    }

    @Test
    fun `stop listening during a session still lets the service player go`() = runTest {
        engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source, FakeReadAloudMediaSession(),
            FakeTtsEnginePlayerProvider(player), StandardTestDispatcher(testScheduler),
        )
        engine.setSentences(sentences)
        engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = true)
        runCurrent()
        assertTrue(engine.isPlaying.value)

        engine.stop()
        runCurrent()

        assertEquals(0, player.listenerCount, "Stop listening kept the service player")
    }

    @Test
    fun `the next chapter reuses the player it was handed`() = runTest {
        readToChapterEnd(completeChapterOnEnd = true)

        val nextChapter = (0..1).map { TtsSentence(it, "q$it", "Next $it.") }
        engine.setSentences(nextChapter)
        engine.playFrom(
            index = 0, voiceId = "en-us", rate = 1f, pitch = 1f,
            showPlaybackNotification = true,
        )
        runCurrent()

        assertTrue(engine.isPlaying.value, "the next chapter did not start")
        assertEquals(0, engine.currentSentenceIndex)
        assertEquals(1, player.listenerCount, "the next chapter attached a second listener")
    }

    private val info = TtsPlaybackInfo(
        serverId = "server", bookUuid = "book", bookType = com.retro99.books.domain.model.BookType.EBOOK,
        bookTitle = "Book", chapterTitle = null, coverArtwork = null, chapterHref = "c1.xhtml",
    )
    private val nextChapter = (0..1).map { TtsSentence(it, "q$it", "Next $it.") }

    private suspend fun TestScope.startNextChapter() {
        engine.setSentences(nextChapter)
        engine.playFrom(index = 0, voiceId = "en-us", rate = 1f, pitch = 1f, showPlaybackNotification = true, handOver = true)
        runCurrent()
    }

    /** RA-47: the media card and the service lived through the hand-over only while its session held a sentence. */
    @Test
    fun `the hand-over keeps the session holding a sentence and the player its audio until the next chapter starts`() = runTest {
        readToChapterEnd(completeChapterOnEnd = true)
        runCurrent()
        assertEquals(Triple(true, false, true), session.lastSessionState, "the session let go at the chapter's end")

        engine.setSentences(nextChapter)
        runCurrent()
        assertFalse(player.commands.any { it == "stop" || it == "clearItems" }, "the next chapter's sentences emptied the player: ${player.commands}")
        assertTrue(player.itemCount > 0, "the player was left with no audio before the next chapter started")
        assertEquals(Triple(true, false, true), session.lastSessionState, "the session let go before the next chapter started")

        engine.playFrom(index = 0, voiceId = "en-us", rate = 1f, pitch = 1f, showPlaybackNotification = true, handOver = true)
        runCurrent()
        assertTrue(engine.isPlaying.value, "the next chapter did not start")
        assertEquals(Triple(true, true, true), session.lastSessionState)
    }

    /** RA-47: with the session alive in the hand-over, its Pause has to hold the next chapter. */
    @Test
    fun `pause in the hand-over leaves the next chapter waiting for play`() = runTest {
        readToChapterEnd(completeChapterOnEnd = true)
        engine.pause()
        runCurrent()
        assertEquals(Triple(false, false, true), session.lastSessionState, "the session does not show the pause")

        player.commands.clear()
        startNextChapter()
        assertFalse(engine.isPlaying.value, "the next chapter started by itself after the pause")
        assertFalse("play" in player.commands, "the next chapter was played after the pause: ${player.commands}")
        assertEquals(0, engine.currentSentenceIndex, "the next chapter does not wait at its first sentence")
        assertEquals(Triple(false, false, true), session.lastSessionState)

        engine.resume()
        runCurrent()
        assertTrue("play" in player.commands, "Play did not start the waiting chapter: ${player.commands}")
    }

    /** RA-47: the media card's Pause reaches the player, not the engine. */
    @Test
    fun `pause from the media card in the hand-over leaves the next chapter waiting`() = runTest {
        readToChapterEnd(completeChapterOnEnd = true)
        player.reportOutsidePause()
        runCurrent()

        startNextChapter()
        assertFalse(engine.isPlaying.value, "the next chapter started by itself after the card's pause")
        assertEquals(Triple(false, false, true), session.lastSessionState)
    }

    /** F13c B: the card's Pause after the next chapter's start began, before its first sentence: it holds too. */
    @Test
    fun `a pause from the media card while the next chapter's start is under way holds it`() = runTest {
        readToChapterEnd(completeChapterOnEnd = true)
        val lookup = CompletableDeferred<Unit>()
        source.preparedLookupGate = lookup
        engine.setSentences(nextChapter)
        val start = launch {
            engine.playFrom(index = 0, voiceId = "en-us", rate = 1f, pitch = 1f, showPlaybackNotification = true, handOver = true)
        }
        runCurrent()
        player.commands.clear()

        player.reportOutsidePause() // between playFrom and the first sentence
        runCurrent()
        lookup.complete(Unit)
        runCurrent()
        start.join()

        assertFalse("play" in player.commands, "the next chapter played after the card's pause: ${player.commands}")
        assertFalse(engine.isPlaying.value, "the next chapter started by itself after the card's pause")
        assertEquals(0, engine.currentSentenceIndex, "the next chapter does not wait at its first sentence")
    }

    @Test
    fun `stop in the hand-over ends the session`() = runTest {
        readToChapterEnd(completeChapterOnEnd = true)
        engine.stop()
        runCurrent()

        assertEquals(Triple(false, false, false), session.lastSessionState, "the session still shows a held sentence after Stop")
        assertFalse(engine.isHandingOver)
    }

    /** Round 7, 6b: Next on the last sentence ends the chapter the way its voice does. */
    @Test
    fun `next on the chapter's last sentence keeps the service player for the hand-over`() = runTest {
        engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source, session,
            FakeTtsEnginePlayerProvider(player), StandardTestDispatcher(testScheduler),
        )
        engine.setPlaybackInfo(info)
        engine.setSentences(sentences)
        engine.playFrom(index = 1, voiceId = "en-us", rate = 1f, pitch = 1f, showPlaybackNotification = true)
        runCurrent()
        assertEquals(1, engine.currentSentenceIndex)

        engine.skipToNextSentence()
        runCurrent()

        assertEquals(0, session.stops, "Next on the last sentence stopped the media service")
        assertEquals(1, player.listenerCount, "Next on the last sentence let the service player go")
        assertTrue(engine.isHandingOver)
    }

    /** Round 7, 6a: the end found by the hand-over is the book's end again after Previous reads it once more. */
    @Test
    fun `the last chapter with text ends the book again after previous reads its last sentence`() = runTest {
        readToChapterEnd(completeChapterOnEnd = true)
        // The hand-over found only files with no text after this chapter.
        engine.markBookEnded()
        runCurrent()

        engine.skipToPreviousSentence()
        runCurrent()
        assertEquals(1, engine.currentSentenceIndex, "Previous at the book's end did not read the last sentence")
        player.reportEnded()
        runCurrent()

        assertTrue(engine.bookEnded, "the replayed last sentence reopened the gap to a next chapter")
        assertFalse(engine.isBetweenChapters)
        assertFalse(engine.isHandingOver)
    }
}
