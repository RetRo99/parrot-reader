package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.navigator.KeptSleepTimer
import com.retro99.reader.ui.navigator.ReadAloudClosedReaderKeeper
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * RA-11: narration and the audiobook player keep playing when their screen closes, so read
 * aloud does too. With the reader closed the place is still saved and the next chapter
 * still starts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadAloudClosedReaderKeeperTest {

    private val audioDirectory: Path = createTestDirectory("tts-closed-reader")
    private val player = FakeTtsEnginePlayer()
    private val audioSource = FakeSentenceAudioSource(audioDirectory)
    private val uncaught = mutableListOf<Throwable>()
    private var engine: TtsReadAloudEngine? = null

    private val chapterOneTexts = listOf("One a.", "One b.")
    private val chapterTwoTexts = listOf("Two a.", "Two b.", "Two c.")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        audioDirectory.deleteTestTree()
    }

    private fun sentences(texts: List<String>) = texts.mapIndexed { index, text -> TtsSentence(index, "parrot-sentence-$index", text) }

    private val places = mutableListOf<ReadAloudSentencePlace>()

    private fun keeper(
        engine: TtsReadAloudEngine,
        chapterSentences: suspend (String) -> List<TtsSentence>? = { href ->
            sentences(if (href == "two.xhtml") chapterTwoTexts else chapterOneTexts)
        },
        leftLibrary: Flow<Unit> = emptyFlow(),
        clearPlace: () -> Unit = {},
        sleepTimer: KeptSleepTimer? = null,
        chapterHrefs: List<String> = listOf("one.xhtml", "two.xhtml"),
        start: suspend (String, List<TtsSentence>) -> Unit = { href, sentences -> playChapter(engine, href, sentences) },
    ) = ReadAloudClosedReaderKeeper(
        engine = engine,
        bookUuid = "book",
        chapterHrefs = chapterHrefs,
        chapterSentences = chapterSentences,
        savePlace = { place -> places += place.copy(sessionId = null) },
        playChapter = start,
        leftLibrary = leftLibrary,
        clearPlace = clearPlace,
        now = { 0L },
        sleepTimer = sleepTimer,
    )

    @Test
    fun `with the reader closed the place is saved and the next chapter starts`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()

        keeper(engine).start(backgroundScope)
        runCurrent()

        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem() // the chapter's last sentence ends
        runCurrent()
        reportStarted()

        assertEquals("two.xhtml", engine.chapterHref)
        assertEquals("Two a.", engine.currentSentence.value?.text)
        assertEquals(
            listOf(
                ReadAloudSentencePlace("one.xhtml", "parrot-sentence-0", closed = true),
                // Within ten seconds of the first write: written when the chapter hands over.
                ReadAloudSentencePlace("one.xhtml", "parrot-sentence-1", closed = true),
                ReadAloudSentencePlace("two.xhtml", "parrot-sentence-0", closed = true),
            ),
            places,
        )
        assertTrue(uncaught.isEmpty(), uncaught.toString())
    }

    @Test
    fun `round 4 finding 7 - Play from the media card after End of ch reads the next chapter from its start`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()

        keeper(engine, sleepTimer = KeptSleepTimer(atChapterEnd = true)).start(backgroundScope)
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem() // the chapter's last sentence ends: "End of ch." pauses here
        runCurrent()
        advanceTimeBy(5_000L)
        runCurrent()

        assertEquals(null, engine.currentSentence.value, "nothing reads after End of ch.")
        assertEquals(ReadAloudSentencePlace("two.xhtml", null, closed = true), places.last())
        // Media3 sends no play-when-ready change for Play on a player that still plays when ready.
        assertEquals("pause", player.commands.last(), "the player is paused so the card's Play reaches the engine")

        player.reportOutsideResume() // Play on the media card
        runCurrent()
        reportStarted()

        assertEquals("two.xhtml", engine.chapterHref, "Play from the media card reads the next chapter")
        assertEquals("Two a.", engine.currentSentence.value?.text)
        assertTrue(uncaught.isEmpty(), uncaught.toString())
    }

    @Test
    fun `closed between chapters - the next chapter still starts`() = runTest {
        val engine = createEngine()
        // The first chapter ended and the reader closed before the next one was given.

        keeper(engine).start(backgroundScope, handOverFrom = "one.xhtml")
        runCurrent()
        reportStarted()

        assertEquals("two.xhtml", engine.chapterHref)
        assertEquals("Two a.", engine.currentSentence.value?.text)
        assertTrue(uncaught.isEmpty(), uncaught.toString())
    }

    @Test
    fun `Stop ends the keeper and writes the place`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        val job = keeper(engine).start(backgroundScope)
        runCurrent()
        player.finishCurrentItem()
        runCurrent()

        engine.stop() // the app's Stop or the notification's
        advanceTimeBy(2_000)
        runCurrent()

        assertTrue(job.isCompleted)
        assertEquals(ReadAloudSentencePlace("one.xhtml", "parrot-sentence-1", closed = true), places.last())
    }

    @Test
    fun `another book playing ends the keeper and saves nothing of it`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        val job = keeper(engine).start(backgroundScope)
        runCurrent()
        val before = places.toList()

        launch { playChapter(engine, "other.xhtml", sentences(listOf("Other a.")), bookUuid = "other") }
        reportStarted()

        assertTrue(job.isCompleted)
        assertEquals(before, places)
    }

    @Test
    fun `the book deleted or signed out - reading stops and the place is cleared`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        val left = MutableSharedFlow<Unit>()
        var cleared = false
        val job = keeper(engine, leftLibrary = left, clearPlace = { cleared = true }).start(backgroundScope)
        runCurrent()
        val before = places.toList()

        left.emit(Unit)
        runCurrent()

        assertTrue(cleared)
        assertTrue(job.isCompleted)
        assertFalse(engine.isPlayingBook("book"))
        assertEquals(before, places)
    }

    @Test
    fun `a failure is logged and ends the keeper - the app does not crash`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        val job = keeper(engine, chapterSentences = { error("broken chapter") }).start(backgroundScope)
        runCurrent()

        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem()
        runCurrent()

        assertTrue(job.isCompleted)
        assertTrue(uncaught.isEmpty(), uncaught.toString())
    }

    @Test
    fun `the book's end stops the keeper`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "two.xhtml", sentences(chapterTwoTexts)) } // the last chapter
        reportStarted()
        val job = keeper(engine).start(backgroundScope)
        runCurrent()

        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }
        advanceTimeBy(2_000)
        runCurrent()

        assertTrue(job.isCompleted)
        assertFalse(engine.isPlayingBook("book"))
    }

    @Test
    fun `round 5 - the hand-over that finds no chapter with text left marks the book's end`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "two.xhtml", sentences(chapterTwoTexts)) }
        reportStarted()
        // An image colophon without text follows the last chapter with text.
        keeper(engine, chapterHrefs = listOf("one.xhtml", "two.xhtml", "colophon.xhtml"), chapterSentences = { href ->
            if (href == "colophon.xhtml") emptyList() else sentences(chapterTwoTexts)
        }).start(backgroundScope)
        runCurrent()

        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }
        advanceTimeBy(2_000)
        runCurrent()

        assertTrue(engine.bookEnded, "the book's end was not marked: Next after it would move a later start")
        assertTrue(uncaught.isEmpty(), uncaught.toString())
    }

    @Test
    fun `a chapter whose text read fails once is read again - not skipped`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        var reads = 0
        keeper(engine, chapterSentences = { href ->
            if (href == "two.xhtml" && reads++ == 0) null else sentences(if (href == "two.xhtml") chapterTwoTexts else chapterOneTexts)
        }).start(backgroundScope)
        runCurrent()

        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        reportStarted()

        assertEquals("two.xhtml", engine.chapterHref)
        assertEquals("Two a.", engine.currentSentence.value?.text)
    }

    /** RA-48 b): a chapter that does not load is no book end; the session waits and Play tries it again. */
    @Test
    fun `a chapter whose text read fails twice waits at that chapter's start and Play reads it`() = runTest {
        val engine = createEngine()
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        var loads = false
        val job = keeper(engine, chapterSentences = { href ->
            if (href == "two.xhtml" && !loads) null else sentences(if (href == "two.xhtml") chapterTwoTexts else chapterOneTexts)
        }).start(backgroundScope)
        runCurrent()

        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()

        assertFalse(job.isCompleted, "a chapter that did not load ended the keeper")
        assertFalse(engine.bookEnded, "a chapter that did not load ended the book")
        assertEquals(ReadAloudSentencePlace("two.xhtml", null, closed = true), places.last())

        loads = true
        player.reportOutsideResume() // Play on the media card
        runCurrent()
        reportStarted()

        assertEquals("two.xhtml", engine.chapterHref, "Play did not try the chapter again")
        assertEquals("Two a.", engine.currentSentence.value?.text)
    }

    /** F13c C: deleted or signed out with the reader closed, between chapters: reading ends, no chapter starts. */
    @Test
    fun `the book leaving the library in the hand-over ends the session and no chapter starts`() = runTest {
        val session = FakeReadAloudMediaSession()
        val engine = createEngine(session)
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts), notification = true) }
        reportStarted()
        val left = MutableSharedFlow<Unit>()
        val chapterTwo = CompletableDeferred<List<TtsSentence>?>()
        keeper(engine, leftLibrary = left, chapterSentences = { href ->
            if (href == "two.xhtml") chapterTwo.await() else sentences(chapterOneTexts)
        }).start(backgroundScope)
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem() // the chapter ends; the next one's text is still being read
        runCurrent()
        assertTrue(engine.isHandingOver, "precondition: in the hand-over")

        left.emit(Unit)
        runCurrent()
        chapterTwo.complete(sentences(chapterTwoTexts))
        runCurrent()
        reportStarted()

        assertEquals("one.xhtml", engine.chapterHref, "a chapter started for a book that left the library")
        assertEquals(null, engine.currentSentence.value)
        assertTrue(session.stops > 0, "the media service was not told to stop")
        assertEquals(0, player.listenerCount, "the engine kept the service player")
    }

    /**
     * Round 11, item 1: with the reader closed the keeper reads the next chapter's text (a suspend load) before it starts it. A Stop, a
     * revoke or a fresh start by anybody in that gap must refuse the start: the hand-over's token is taken before the load.
     */
    private fun TestScope.keeperLoadingChapterTwo(engine: TtsReadAloudEngine, gate: CompletableDeferred<Unit>, started: MutableList<String>) {
        assertTrue(engine.takePlayback(7L))
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        keeper(
            engine,
            chapterSentences = { href ->
                if (href == "two.xhtml") gate.await()
                sentences(if (href == "two.xhtml") chapterTwoTexts else chapterOneTexts)
            },
            start = { href, sentences ->
                started += href
                playChapter(engine, href, sentences)
            },
        ).start(backgroundScope)
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem() // the chapter ends; the next one's text is still being read
        runCurrent()
        assertTrue(engine.isHandingOver, "precondition: in the hand-over")
    }

    @Test
    fun `a Stop while the keeper reads the next chapter's text refuses the start`() = runTest {
        val engine = createEngine()
        val gate = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        keeperLoadingChapterTwo(engine, gate, started)

        engine.stop()
        gate.complete(Unit)
        runCurrent()
        reportStarted()

        assertEquals(emptyList(), started, "the next chapter was started after a Stop")
        assertEquals(null, engine.currentSentence.value)
        assertFalse(engine.isHandingOver)
    }

    @Test
    fun `a revoke of the Listen while the keeper reads the next chapter's text refuses the start`() = runTest {
        val engine = createEngine()
        val gate = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        keeperLoadingChapterTwo(engine, gate, started)

        engine.revokePlayback(7L)
        gate.complete(Unit)
        runCurrent()
        reportStarted()

        assertEquals(emptyList(), started, "the next chapter was started after its Listen was cancelled")
        assertEquals(null, engine.currentSentence.value)
    }

    @Test
    fun `a Play of the user while the keeper reads the next chapter's text refuses the start`() = runTest {
        val engine = createEngine()
        val gate = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        keeperLoadingChapterTwo(engine, gate, started)

        assertTrue(engine.takePlayback(null)) // the user's own start of something else, while the text loads
        gate.complete(Unit)
        runCurrent()

        assertEquals(emptyList(), started, "the next chapter was started on top of the user's Play")
    }

    // Round 12, hole A: the keeper took the engine's token when its collector ran, after the chapter had ended. A Stop in that sliver bumped
    // first, the keeper read the newer number and started the next chapter after the Stop. The token belongs to the chapter end.
    @Test
    fun `a Stop between the chapter's end and the keeper's collector refuses the start`() = runTest {
        val engine = createEngine()
        val started = mutableListOf<String>()
        assertTrue(engine.takePlayback(7L))
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        // Subscribed before the keeper, so it runs first when the chapter ends: the Stop lands before the keeper's collector resumes.
        backgroundScope.launch { engine.chapterCompleted.collect { engine.stop() } }
        keeper(engine, start = { href, sentences ->
            started += href
            playChapter(engine, href, sentences)
        }).start(backgroundScope)
        runCurrent()

        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem() // the chapter's last sentence ends; the Stop follows at once
        runCurrent()
        reportStarted()

        assertEquals(emptyList(), started, "the next chapter was started after a Stop in the sliver after the chapter's end")
        assertEquals(null, engine.currentSentence.value)
        assertFalse(engine.isHandingOver)
    }

    @Test
    fun `a Stop between the reader closing in the gap and the keeper's start refuses the start`() = runTest {
        val engine = createEngine()
        val started = mutableListOf<String>()
        assertTrue(engine.takePlayback(7L))
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem() // the chapter ends: the next is due, and the reader closes
        runCurrent()
        assertTrue(engine.isHandingOver, "precondition: in the hand-over")

        keeper(engine, start = { href, sentences ->
            started += href
            playChapter(engine, href, sentences)
        }).start(backgroundScope, handOverFrom = "one.xhtml")
        engine.stop() // before the keeper's coroutine has run
        runCurrent()
        reportStarted()

        assertEquals(emptyList(), started, "the next chapter was started after a Stop that came before the keeper began")
        assertEquals(null, engine.currentSentence.value)
    }

    // The same token guards the two waits for Play: a Stop that outdated the hand-over must not leave the keeper holding the player for a Play.
    @Test
    fun `a Stop between the chapter's end and the keeper's collector leaves no End of ch wait`() = runTest {
        val engine = createEngine()
        assertTrue(engine.takePlayback(7L))
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        backgroundScope.launch { engine.chapterCompleted.collect { engine.stop() } }
        val job = keeper(engine, sleepTimer = KeptSleepTimer(atChapterEnd = true)).start(backgroundScope)
        runCurrent()

        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        advanceTimeBy(5_000L)
        runCurrent()

        assertEquals(emptyList(), places.filter { it.href == "two.xhtml" }, "the keeper saved a place and waited for Play after a Stop")
        assertTrue(job.isCompleted, "the keeper went on waiting for Play after a Stop")
    }

    @Test
    fun `a Stop while the next chapter's text is read and fails leaves no wait for Play`() = runTest {
        val engine = createEngine()
        val gate = CompletableDeferred<Unit>()
        assertTrue(engine.takePlayback(7L))
        launch { playChapter(engine, "one.xhtml", sentences(chapterOneTexts)) }
        reportStarted()
        val job = keeper(engine, chapterSentences = { href ->
            if (href == "two.xhtml") {
                gate.await()
                null
            } else {
                sentences(chapterOneTexts)
            }
        }).start(backgroundScope)
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        engine.stop()
        gate.complete(Unit)
        runCurrent()
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(emptyList(), places.filter { it.href == "two.xhtml" }, "the keeper saved a place and waited for Play after a Stop")
        assertTrue(job.isCompleted, "the keeper went on waiting for Play after a Stop")
    }

    // Round 12, hole B: the keeper's refused start ended the gap unconditionally, so it ended a hand-over somebody else had opened since.
    @Test
    fun `a refused start does not end a hand-over that was opened after its own`() = runTest {
        val engine = createEngine()
        val gate = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        keeperLoadingChapterTwo(engine, gate, started)

        engine.reopenHandOver() // a new hand-over opens (a Play that retries a chapter, or a new reader's chapter end)
        gate.complete(Unit)
        runCurrent()

        assertEquals(emptyList(), started, "precondition: the old hand-over's start is refused")
        assertTrue(engine.isHandingOver, "the keeper ended a hand-over it no longer owned")
    }

    private suspend fun playChapter(
        engine: TtsReadAloudEngine,
        href: String,
        sentences: List<TtsSentence>,
        bookUuid: String = "book",
        notification: Boolean = false,
    ) {
        engine.setPlaybackInfo(
            TtsPlaybackInfo(
                serverId = "server", bookUuid = bookUuid, bookType = BookType.EBOOK, bookTitle = "Book",
                chapterTitle = null, coverArtwork = null, chapterHref = href,
            ),
        )
        engine.setSentences(sentences)
        engine.playFrom(
            index = 0, voiceId = "en-us", rate = 1f, pitch = 1f,
            completeChapterOnEnd = true, showPlaybackNotification = notification,
        )
    }

    private fun TestScope.reportStarted() {
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
    }

    private fun TestScope.createEngine(mediaSession: FakeReadAloudMediaSession = FakeReadAloudMediaSession()): TtsReadAloudEngine =
        TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audioSource,
            mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler) +
                CoroutineExceptionHandler { _, error -> uncaught += error },
        ).also { created -> engine = created }
}
