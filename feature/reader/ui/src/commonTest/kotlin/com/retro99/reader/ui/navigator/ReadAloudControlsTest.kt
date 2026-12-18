package com.retro99.reader.ui.navigator

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsPreviewPlayback
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsVoicePreparationState
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.reader.ReaderViewState
import com.retro99.reader.ui.reader.jumpRestartsAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Read aloud's controls outside the reader (run readaloud-controls): the shared
 * [ReadAloudController] on a real engine, with fakes at the edges.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadAloudControlsTest {

    private val player = FakeTtsEnginePlayer()
    private val mediaSession = FakeReadAloudMediaSession()
    private val audioSource = FakeSentenceAudioSource(createTestDirectory("read-aloud-controls"))
    private var book = TwoChapterBook()
    private var notificationsAllowed = true
    private var permissionAsks = 0
    private var permissionAnswers = true
    private var cancelledPreparations = 0
    private val voiceStateHolder = TtsVoicePreparationStateHolder()
    private var engine: TtsReadAloudEngine? = null
    private var controller: ReadAloudController? = null
    private val leftLibrary = MutableSharedFlow<Unit>()
    /** The book's text as the closed reader reads it; null as in a controller without one. */
    private var closedText: ChapterTextSource? = null

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        controller?.close()
        engine?.close()
        Dispatchers.resetMain()
    }

    /** RA-27: Android needs no notification permission for a media session; Play reads anyway. */
    @Test
    fun `Play reads aloud when the notification permission is refused`() = runTest {
        notificationsAllowed = false
        val controller = start()
        val outcomes = mutableListOf<TtsPlaybackOperation>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.playbackOperations.collect { outcomes += it }
        }

        controller.togglePlayback()
        runCurrent()
        startedPlaying()

        assertEquals(1, permissionAsks, "Play did not ask for the permission")
        assertEquals("c1-0", engine!!.currentSentence.value?.elementId, "Play failed over the permission: $outcomes")
        assertTrue(engine!!.isSessionRunning.value)
    }

    /** RA-27 review: Play never waits on the permission; the ask, when a screen is open, runs alongside. */
    @Test
    fun `Play reads aloud at once while the permission ask is unanswered`() = runTest {
        permissionAnswers = false
        val controller = start()

        controller.togglePlayback()
        runCurrent()
        startedPlaying()

        assertEquals(1, permissionAsks, "Play did not ask for the permission")
        assertEquals("c1-0", engine!!.currentSentence.value?.elementId, "Play waited for the permission answer")
    }

    /** RA-40, paused: after a chapter jump (QA-BUG-0724: a deliberate go-to), Play starts at that chapter's first sentence. */
    @Test
    fun `when paused a chapter jump makes Play start at that chapter`() = runTest {
        val controller = pausedInSecondSentence()

        controller.onDeliberateJump()
        book.goToChapter("c2.xhtml")
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()

        assertEquals("c2-0", engine!!.currentSentence.value?.elementId, "Play resumed the old place")
    }

    /** QA-BUG-0724: a chapter reached by swiping is not a jump: Play resumes the paused sentence and the page goes back. */
    @Test
    fun `when paused a chapter swiped to does not move the start`() = runTest {
        val controller = pausedInSecondSentence()

        book.goToChapter("c2.xhtml")
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()

        assertEquals("c1-1", engine!!.currentSentence.value?.elementId, "Play read the chapter shown")
        assertEquals("c1.xhtml", book.currentLocator.value.href, "the page went back to the voice")
    }

    private fun TestScope.pausedInSecondSentence(): ReadAloudController {
        val controller = start()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        player.finishCurrentItem()
        runCurrent()
        assertEquals("c1-1", engine!!.currentSentence.value?.elementId)
        controller.togglePlayback()
        runCurrent()
        return controller
    }

    /** RA-29 round 2: Next in the hand-over moves the next chapter's start to its second sentence. */
    @Test
    fun `Next in a chapter hand-over starts the next chapter at its second sentence`() = runTest {
        val controller = start()
        readFirstChapterToItsEnd(controller)

        controller.skipToNextSentence()
        runCurrent()
        handOverTo(controller, "c2.xhtml")

        assertEquals("c2-1", engine!!.currentSentence.value?.elementId, "Next in the hand-over was dropped")
    }

    /** RA-29 round 2: a reading order ending in a file with no text still has a book end; Next stays put. */
    @Test
    fun `the book ends at its last chapter with text when an image-only file follows`() = runTest {
        book = TwoChapterBook(mapOf("c1.xhtml" to 3, "colophon.xhtml" to 0))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        handOverTo(controller, "colophon.xhtml")
        assertNull(engine!!.currentSentence.value, "precondition: nothing after the last chapter with text")

        controller.skipToNextSentence()
        runCurrent()
        // A Next kept at the end would move whatever start came next. A hand-over starts only on the token of a hand-over that opened, as a
        // chapter's end opens one (QA-BUG-1165).
        engine!!.reopenHandOver()
        handOverTo(controller, "c1.xhtml")

        assertEquals("c1-0", engine!!.currentSentence.value?.elementId, "Next at the book's end was kept")
    }

    /** RA-48 a): the reading order ends in files with no text; the book ends quietly where its text ends. */
    @Test
    fun `the end of the book's last text ends read aloud quietly on its last page`() = runTest {
        book = TwoChapterBook(mapOf("c1.xhtml" to 3, "colophon.xhtml" to 0))
        val controller = start()
        val failures = mutableListOf<TtsPlaybackOperation.Failed>()
        backgroundScope.launch { controller.playbackOperations.collect { if (it is TtsPlaybackOperation.Failed) failures += it } }
        readFirstChapterToItsEnd(controller)
        handOverTo(controller, "colophon.xhtml")

        assertEquals(emptyList(), failures.map { it.reasonCode }, "the book's end showed a failure")
        assertTrue(engine!!.bookEnded, "the book's end was not marked")
        assertEquals("c1.xhtml", book.currentLocator.value.href, "the page stayed on the file with no text")

        controller.skipToPreviousSentence()
        runCurrent()
        startedPlaying()
        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "Previous at the book's end did not read the last sentence")
    }

    /** RA-48 b): a chapter that does not load is no book end; Next tries it again. */
    @Test
    fun `a next chapter that does not load shows a failure and next tries it again`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        val failures = mutableListOf<TtsPlaybackOperation.Failed>()
        backgroundScope.launch { controller.playbackOperations.collect { if (it is TtsPlaybackOperation.Failed) failures += it } }
        readFirstChapterToItsEnd(controller)
        book.goToChapter("c2.xhtml")
        controller.continueToChapter("c2.xhtml")
        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS * 3)
        runCurrent()

        assertEquals(listOf(TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE), failures.map { it.reasonCode })
        assertFalse(engine!!.bookEnded, "a chapter that did not load ended the book")

        book.unloadable.clear()
        controller.skipToNextSentence()
        runCurrent()
        startedPlaying()
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId, "Next did not try the chapter again")
    }

    /** RA-48 b): Play tries the chapter that did not load again, not the page it stayed on. */
    @Test
    fun `play after a next chapter that does not load tries it again`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.continueToChapter("c2.xhtml")
        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS * 3)
        runCurrent()

        book.unloadable.clear()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId, "Play did not try the chapter again")
    }

    /** F13b 5: at the end found by the hand-over both Previous controls act as at the book's true end. */
    @Test
    fun `at the end before an image-only file previous sentence replays the last sentence`() = runTest {
        book = TwoChapterBook(mapOf("c1.xhtml" to 3, "colophon.xhtml" to 0))
        val controller = start()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.startNarration(backgroundScope, controller)
        readToTheEndWithTheScreensHandOver(controller)

        controller.skipToPreviousSentence()
        runCurrent()
        startedPlaying()
        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "Previous sentence at the end did nothing")
        coordinator.close()
    }

    @Test
    fun `at the end before an image-only file previous chapter acts as at the book's end`() = runTest {
        book = TwoChapterBook(mapOf("c1.xhtml" to 3, "colophon.xhtml" to 0))
        val controller = start()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.startNarration(backgroundScope, controller)
        readToTheEndWithTheScreensHandOver(controller)

        assertTrue(coordinator.cancelChapterHandover(isPrevious = true), "Previous chapter at the end is not part of the session")
        coordinator.close()
    }

    /** F13b 2: Listen on a page with no text after it ends the book quietly on its last page with text. */
    @Test
    fun `listen on an image-only last page ends the book quietly on the last text page`() = runTest {
        book = TwoChapterBook(mapOf("c1.xhtml" to 3, "colophon.xhtml" to 0))
        closedText = book.text
        val controller = start()
        val failures = mutableListOf<TtsPlaybackOperation.Failed>()
        backgroundScope.launch { controller.playbackOperations.collect { if (it is TtsPlaybackOperation.Failed) failures += it } }
        book.goToChapter("colophon.xhtml")
        runCurrent()

        controller.togglePlayback()
        runCurrent()

        assertEquals(emptyList(), failures.map { it.reasonCode }, "Listen on the last image page showed a failure")
        assertTrue(engine!!.bookEnded)
        assertEquals("c1.xhtml", book.currentLocator.value.href)
    }

    @Test
    fun `listen in a book with no text keeps its message`() = runTest {
        book = TwoChapterBook(mapOf("cover.xhtml" to 0, "colophon.xhtml" to 0))
        val controller = start()
        val failures = mutableListOf<TtsPlaybackOperation.Failed>()
        backgroundScope.launch { controller.playbackOperations.collect { if (it is TtsPlaybackOperation.Failed) failures += it } }
        book.goToChapter("colophon.xhtml")
        runCurrent()

        controller.togglePlayback()
        runCurrent()

        assertEquals(listOf(TtsPlaybackFailureReason.CONTENT_UNAVAILABLE), failures.map { it.reasonCode })
    }

    /** F13b 3: after a chapter failed to load, Play reads the chapter the user went to. */
    @Test
    fun `play after the user goes to another chapter reads that chapter not the one that failed`() = runTest {
        book = TwoChapterBook(mapOf("c1.xhtml" to 3, "c2.xhtml" to 2, "c3.xhtml" to 2), unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.continueToChapter("c2.xhtml")
        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS * 3)
        runCurrent()

        book.unloadable.clear()
        book.goToChapter("c3.xhtml") // a Contents pick
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId, "Play read the chapter that failed, not the one shown")
    }

    /** F13b 1 a: the reader closes in the hand-over with no keeper: nothing will start the next chapter. */
    @Test
    fun `the reader closed in the hand-over with no keeper ends the session`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.continueToChapter("c2.xhtml") // waits for a page that has not come
        runCurrent()

        controller.close()
        runCurrent()

        assertEquals(Triple(false, false, false), mediaSession.lastSessionState, "the session outlived the closed reader")
        assertTrue(mediaSession.stops > 0, "the media service was not told to stop")
    }

    /** F13b 1 b: the hand-over's start is dropped behind another attempt that then ends without reading. */
    @Test
    fun `a hand-over dropped behind another attempt ends the session when that attempt fails`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.playFromSentence("c2-0", "c2.xhtml") // waits for a page that has not come
        runCurrent()
        controller.continueToChapter("c2.xhtml") // dropped: an attempt is active
        runCurrent()

        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS * 3) // the waiting start gives up; nobody paused
        runCurrent()

        assertEquals(Triple(false, false, false), mediaSession.lastSessionState, "the session outlived the dropped hand-over")
        assertTrue(mediaSession.stops > 0, "the media service was not told to stop")
    }

    /** F13c A: the play/pause button in the gap pauses it, also while another attempt holds the hand-over's start back. */
    @Test
    fun `a pause pressed while a hand-over is dropped behind another attempt holds the gap and play goes on`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.playFromSentence("c2-0", "c2.xhtml") // waits for a page that has not come
        runCurrent()
        controller.continueToChapter("c2.xhtml") // dropped: an attempt is active
        runCurrent()

        controller.togglePlayback() // the button shows Pause while a start is on its way
        runCurrent()
        assertEquals(Triple(false, false, true), mediaSession.lastSessionState, "the pause in the gap ended the session")
        assertEquals(0, mediaSession.stops, "the pause in the gap stopped the media service")

        book.unloadable.clear()
        book.goToChapter("c2.xhtml")
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId, "Play after the pause did not go on to the next chapter")
    }

    /** F13c A: the hand-over's own start in flight; Pause holds the gap, the media card's Play goes on to the next chapter. */
    @Test
    fun `pause in the hand-over while its start waits holds the gap and play reads the next chapter`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.continueToChapter("c2.xhtml") // waits for a page that has not come
        runCurrent()

        controller.togglePlayback()
        runCurrent()
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(Triple(false, false, true), mediaSession.lastSessionState, "the pause in the gap did not hold")
        assertEquals(0, mediaSession.stops, "the pause in the gap stopped the media service")
        assertNull(engine!!.currentSentence.value, "the next chapter started by itself after the pause")

        book.unloadable.clear()
        book.goToChapter("c2.xhtml")
        runCurrent()
        player.reportOutsideResume() // Play on the media card
        runCurrent()
        startedPlaying()
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId, "Play on the card did not go on to the next chapter")
    }

    /** F13c C: deleted in the hand-over (the same signal as a sign-out): reading ends and no chapter starts. */
    @Test
    fun `the book deleted in the hand-over ends the session and no chapter starts`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.continueToChapter("c2.xhtml") // waits for a page that has not come
        runCurrent()

        leftLibrary.emit(Unit)
        runCurrent()
        book.unloadable.clear()
        book.goToChapter("c2.xhtml") // the page comes late
        runCurrent()
        controller.continueToChapter("c2.xhtml") // the screen's hand-over, late too
        runCurrent()
        startedPlaying()

        assertNull(engine!!.currentSentence.value, "a chapter started for a book that left the library")
        assertEquals(Triple(false, false, false), mediaSession.lastSessionState, "the session outlived the deleted book")
        assertTrue(mediaSession.stops > 0, "the media service was not told to stop")
    }

    /**
     * Round 11, item 2: the token belongs to the attempt that took it. A second request for the next chapter, dropped because the first
     * is still waiting, must not hand the first the newer token: a stop that reached only the engine (a Listen's revoke) ended it.
     */
    @Test
    fun `a hand-over start waiting for its page stays refused after a stop and a second request for the chapter`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.continueToChapter("c2.xhtml") // attempt A waits for a page that has not come
        runCurrent()

        engine!!.stop() // reaches the engine only: the controller does not cancel A
        controller.continueToChapter("c2.xhtml") // dropped behind A, as the screen's hand-over repeats
        runCurrent()
        book.unloadable.clear()
        book.goToChapter("c2.xhtml") // the page comes late
        runCurrent()
        startedPlaying()

        assertNull(engine!!.currentSentence.value, "a stopped hand-over started its chapter with the token of the repeated request")
    }

    /** F13c C: signed out in a hand-over the user paused. */
    @Test
    fun `signing out in a paused hand-over ends the session and no chapter starts`() = runTest {
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.pause()
        runCurrent()

        leftLibrary.emit(Unit)
        runCurrent()
        book.goToChapter("c2.xhtml")
        runCurrent()
        controller.continueToChapter("c2.xhtml")
        runCurrent()
        startedPlaying()

        assertNull(engine!!.currentSentence.value, "a chapter started after the sign-out")
        assertEquals(Triple(false, false, false), mediaSession.lastSessionState, "the session outlived the sign-out")
        assertTrue(mediaSession.stops > 0, "the media service was not told to stop")
    }

    /** F13c D: Listen on the last of two image-only files: the page turns once, back to the last text page. */
    @Test
    fun `listen on the last of two image-only files turns the page once and ends quietly`() = runTest {
        // The first image file's page is slow: it never arrives.
        book = TwoChapterBook(mapOf("c1.xhtml" to 3, "img1.xhtml" to 0, "img2.xhtml" to 0), unloadable = mutableSetOf("img1.xhtml"))
        closedText = book.text
        val controller = start()
        val failures = mutableListOf<TtsPlaybackOperation.Failed>()
        backgroundScope.launch { controller.playbackOperations.collect { if (it is TtsPlaybackOperation.Failed) failures += it } }
        book.goToChapter("img2.xhtml")
        runCurrent()
        book.turns.clear()

        controller.togglePlayback()
        runCurrent()
        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS * 3)
        runCurrent()

        assertEquals(emptyList(), failures.map { it.reasonCode }, "Listen on the last image page showed a failure")
        assertEquals(listOf("c1.xhtml"), book.turns, "the page did not turn once, to the last text page")
        assertTrue(engine!!.bookEnded)
        assertEquals("c1.xhtml", book.currentLocator.value.href)
    }

    /** F13 round 4: a text chapter that cannot be read stops the search, so the book never ends on an earlier one. */
    @Test
    fun `listen on an image-only last page after an unreadable chapter does not end the book earlier`() = runTest {
        book = TwoChapterBook(mapOf("c0.xhtml" to 2, "c1.xhtml" to 3, "img1.xhtml" to 0, "img2.xhtml" to 0))
        book.unreadableText += "c1.xhtml"
        closedText = book.text
        val controller = start()
        val failures = mutableListOf<TtsPlaybackOperation.Failed>()
        backgroundScope.launch { controller.playbackOperations.collect { if (it is TtsPlaybackOperation.Failed) failures += it } }
        book.goToChapter("img2.xhtml")
        runCurrent()
        book.turns.clear()

        controller.togglePlayback()
        runCurrent()
        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS * 3)
        runCurrent()

        assertFalse(engine!!.bookEnded, "the book ended before a chapter that could not be read")
        assertFalse("c0.xhtml" in book.turns, "the page jumped back past a chapter that could not be read")
        assertEquals(listOf(TtsPlaybackFailureReason.CONTENT_UNAVAILABLE), failures.map { it.reasonCode })
    }

    /** F13c D: the last text page is slow to come: the book still ends quietly. */
    @Test
    fun `listen on an image-only last page ends quietly when the text page is slow`() = runTest {
        book = TwoChapterBook(mapOf("c1.xhtml" to 3, "img1.xhtml" to 0, "img2.xhtml" to 0), unloadable = mutableSetOf("c1.xhtml"))
        closedText = book.text
        val controller = start()
        val failures = mutableListOf<TtsPlaybackOperation.Failed>()
        backgroundScope.launch { controller.playbackOperations.collect { if (it is TtsPlaybackOperation.Failed) failures += it } }
        book.goToChapter("img2.xhtml")
        runCurrent()

        controller.togglePlayback()
        runCurrent()
        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS * 3)
        runCurrent()

        assertEquals(emptyList(), failures.map { it.reasonCode }, "a slow last text page showed a failure")
        assertTrue(engine!!.bookEnded, "the book's end was not marked")
    }

    /**
     * F13c E: ReaderViewModel has no host tests, so this takes the steps its previous-chapter action
     * (navigateKeepingAudio) takes: the coordinator's answer, jumpRestartsAudio, Stop, the page, the chapter's start.
     */
    @Test
    fun `previous chapter at the end before an image-only file reads the chapter before from its start`() = runTest {
        book = TwoChapterBook(mapOf("c0.xhtml" to 2, "c1.xhtml" to 3, "colophon.xhtml" to 0))
        val controller = start()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.startNarration(backgroundScope, controller)
        readToTheEndWithTheScreensHandOver(controller)

        val wasHandingOver = coordinator.cancelChapterHandover(isPrevious = true)
        assertTrue(jumpRestartsAudio(ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book-1", isListening = true), wasHandingOver), "Previous chapter at the end does not read on")
        controller.stop()
        book.goToChapter("c0.xhtml")
        runCurrent()
        controller.playFromChapterStart("c0.xhtml")
        runCurrent()
        startedPlaying()

        assertEquals("c0-0", engine!!.currentSentence.value?.elementId, "Previous chapter at the end did not read the chapter before")
        coordinator.close()
    }

    /** F13c F (TTS-F30): the hand-over's page move reaches the controller; the service must live through it. */
    @Test
    fun `the page move of a hand-over keeps the media service`() = runTest {
        val controller = start()
        readFirstChapterToItsEnd(controller)

        book.goToChapter("c2.xhtml") // the hand-over turns to the next chapter
        runCurrent()

        assertEquals(0, mediaSession.stops, "the hand-over's page move stopped the media service")
        assertEquals(Triple(true, false, true), mediaSession.lastSessionState, "the session let go at the page move")
        assertEquals(1, player.listenerCount, "the page move let go of the service player")
    }

    /** F13b 4: Play retrying a chapter that failed in the hand-over. */
    @Test
    fun `play retrying a failed chapter shows a running session from the press`() = runTest {
        book = TwoChapterBook(unloadable = mutableSetOf("c2.xhtml"))
        val controller = start()
        readFirstChapterToItsEnd(controller)
        controller.continueToChapter("c2.xhtml")
        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS * 3)
        runCurrent()

        controller.togglePlayback() // c2 still does not load: the retry waits for its page
        runCurrent()
        assertEquals(true, mediaSession.lastSessionState?.first, "no session while Play retries the chapter")
    }

    // ---- fixture ----

    private fun TestScope.readFirstChapterToItsEnd(controller: ReadAloudController) {
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        repeat(3) {
            controller.skipToNextSentence()
            runCurrent()
        }
        assertNull(engine!!.currentSentence.value, "precondition: the first chapter ended")
    }

    /** The hand-over the way ReaderSyncCoordinator makes it: the page moves, then reading goes on. */
    private fun TestScope.handOverTo(controller: ReadAloudController, href: String) {
        book.goToChapter(href)
        runCurrent()
        controller.continueToChapter(href)
        runCurrent()
        startedPlaying()
    }

    /** c1 reads to its end on its own voice; the screen's hand-over finds only the colophon after it. */
    private fun TestScope.readToTheEndWithTheScreensHandOver(controller: ReadAloudController) {
        controller.togglePlayback()
        runCurrent()
        startedPlaying()
        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(engine!!.bookEnded, "precondition: the book ended")
        assertEquals("c1.xhtml", book.currentLocator.value.href, "precondition: back on the last text page")
    }

    private fun startedPlaying() {
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
    }

    @Test
    fun `QA-BUG-0196 - Cancel on a downloading voice pack tells the platform to stop the download`() = runTest {
        val controller = start()
        var wait: Throwable? = null
        val preparing = backgroundScope.launch {
            try {
                controller.prepareVoice("kokoro:3", updateToLatest = true) { }
            } catch (cancelled: CancellationException) {
                wait = cancelled
                throw cancelled
            }
        }
        runCurrent()
        assertTrue(voiceStateHolder.state.value is TtsVoicePreparationState.Running, "precondition: the download runs")

        controller.cancelVoicePreparation(NeuralVoicePackage.KOKORO)
        runCurrent()

        assertEquals(1, cancelledPreparations)
        assertTrue(wait != null, "the wait for the download ended as a cancellation")
        assertTrue(preparing.isCompleted)
    }

    @Test
    fun `QA-BUG-0196 - deleting pack B while pack A downloads leaves A's download running`() = runTest {
        val controller = start()
        backgroundScope.launch { controller.prepareVoice("kokoro:3", updateToLatest = true) { } }
        runCurrent()

        controller.cancelVoicePreparation(NeuralVoicePackage.SUPERTONIC)
        runCurrent()

        assertEquals(0, cancelledPreparations)
        assertTrue(voiceStateHolder.state.value is TtsVoicePreparationState.Running, "A is still downloading")
    }

    @Test
    fun `QA-BUG-0196 - Cancel with no download running does not touch the platform`() = runTest {
        val controller = start()

        controller.cancelVoicePreparation(NeuralVoicePackage.KOKORO)
        runCurrent()

        assertEquals(0, cancelledPreparations)
    }

    private fun TestScope.start(): ReadAloudController {
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audioSource,
            mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = UnconfinedTestDispatcher(testScheduler),
        ).also { created -> engine = created }
        val controller = object : ReadAloudController(
            analytics = ControlsNoAnalytics,
            book = ReadAloudBook("book-1", "server", BookType.EBOOK, title = { "A book" }, cover = { null }, leftLibrary = leftLibrary),
            bookController = book,
            engine = engine,
            synthesizer = FakeTtsSynthesizer(),
            voicePacks = object : VoicePackSource {
                override suspend fun refreshManifestIfStale() = Unit
            },
            platform = object : ReadAloudPlatform {
                override suspend fun ensureNotificationPermission(): Boolean {
                    permissionAsks++
                    if (!permissionAnswers) awaitCancellation()
                    return notificationsAllowed
                }
                override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) = Unit
                override fun cancelVoicePreparation(voicePackage: NeuralVoicePackage) {
                    cancelledPreparations++
                    // What the service does when its download is cancelled.
                    voiceStateHolder.markIdle(NeuralVoicePackage.KOKORO)
                }
                override fun isPowerSaveMode() = false
            },
            preparationStateHolder = voiceStateHolder,
            previewPlayer = ControlsNoPreview,
            wordAudioSource = object : WordAudioSource {
                override suspend fun synthesize(text: String, voiceId: String, rate: Float): WordAudioClip? = null
            },
            wordPlayer = object : WordPlayer {
                override suspend fun play(clip: WordAudioClip, speed: Float) = Unit
                override fun stop() = Unit
            },
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = object : SupertonicTermsStore {
                override fun hasAcceptedCurrentTerms() = true
                override fun acceptCurrentTerms() = Unit
            },
            getReaderSettingsUseCase = GetReaderSettingsUseCase(ControlsSettingsRepository()),
        ) {
            override fun closedReaderChapterText(): ChapterTextSource? = closedText
        }.also { created -> controller = created }
        runCurrent()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        return controller
    }
}

internal class TwoChapterBook(
    /** Each file and how many sentences it has; 0 is a file with nothing to read, like an image page. */
    private val chapters: Map<String, Int> = mapOf("c1.xhtml" to 3, "c2.xhtml" to 2),
    /** Files whose page never arrives, like a chapter that fails to load. */
    val unloadable: MutableSet<String> = mutableSetOf(),
) : BookController {

    override val hasMediaOverlays = false
    override val currentLocator = MutableStateFlow(locator("c1.xhtml"))
    override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = MutableSharedFlow()

    /** Every page turn asked for, landed or not. */
    val turns = mutableListOf<String>()

    /** Chapters whose text the closed reader cannot read (readAloudSentences gives null). */
    val unreadableText = mutableSetOf<String>()

    override suspend fun getChapterSentences(): List<TtsSentence> = sentencesOf(currentLocator.value.href)

    private fun sentencesOf(href: String): List<TtsSentence> {
        val id = href.substringBefore('.')
        return (0 until (chapters[href] ?: 0)).map { index ->
            TtsSentence(index = index, elementId = "$id-$index", text = "Sentence $id-$index.")
        }
    }

    /** The same chapters read without the page, as the closed reader reads them. */
    val text = object : ChapterTextSource {
        override fun chapterHrefs() = chapters.keys.toList()
        override suspend fun chapterSource(chapterHref: String): String? = null
        override suspend fun sentenceTexts(chapterHref: String) = sentencesOf(chapterHref).map { it.text }
        override suspend fun readAloudSentences(chapterHref: String) = if (chapterHref in unreadableText) null else sentencesOf(chapterHref)
    }

    override suspend fun readingOrderHrefs() = chapters.keys.toList()
    override suspend fun hasReadableContent() = true
    override fun goToChapter(href: String) {
        turns += href
        if (href in unloadable) return
        currentLocator.value = locator(href)
    }

    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit
    override fun goToNextPage() = Unit
    override fun goToPreviousPage() = Unit
    override fun goToLocator(locator: LocatorState) = Unit
    override fun setSettings(settings: ReaderSettingsUiModel) = Unit
    override fun goToPosition(position: PositionUiModel) = Unit
    override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
    override suspend fun getChapterPageInfo(): ChapterInfo? = null
    override suspend fun getVisibleSentenceId(): String? = null
    override fun close() = Unit

    private fun locator(href: String) = LocatorState(
        href = href,
        type = "application/xhtml+xml",
        title = null,
        progression = null,
        position = null,
        totalProgression = null,
        fragments = null,
    )
}

internal object ControlsNoAnalytics : Analytics {
    @Deprecated("", level = DeprecationLevel.ERROR)
    override fun logException(throwable: Throwable, message: String?) = Unit
    override fun logEvent(event: AnalyticsEvent) = Unit
    override fun setUserId(userId: String?) = Unit
}

internal object ControlsNoPreview : TtsPreviewPlayback {
    override val state = MutableStateFlow(TtsPreviewState.IDLE)
    override suspend fun play(chunks: List<String>, voiceId: String?, rate: Float, pitch: Float) = false
    override fun stop() = Unit
    override fun close() = Unit
}

private class ControlsSettingsRepository : ReaderSettingsRepository {
    override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> =
        error("not used")

    override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = flowOf(ReaderSettingsDomainModel())
    override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel): CompletableResult = error("not used")
    override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = flowOf(emptyList())
    override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>): CompletableResult = error("not used")
    override suspend fun isEbookCached(bookUuid: String, bookType: BookType) = false
    override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType) = false
    override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = null
    override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = flowOf(null)
    override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
    override fun clearCurrentlyReading() = Unit
}
