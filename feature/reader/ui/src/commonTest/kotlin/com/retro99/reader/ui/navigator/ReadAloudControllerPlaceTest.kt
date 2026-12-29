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
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.PreparedSentenceAudioSource
import com.retro99.reader.ui.tts.PreparedVoiceSettings
import com.retro99.reader.ui.tts.TtsSentenceAudioSource
import com.retro99.reader.ui.tts.TtsPreviewPlayback
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.tts.deleteTestTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import com.retro99.reader.ui.reader.PLAY_BACK_STALE_AFTER_SENTENCES
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The shared read aloud controller (Android, iPhone; web has its own) with fakes at the edges:
 * the page following the voice (RA-13), the kept sentence place (RA-9, RA-12) and reading on
 * after the reader closed (RA-11).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadAloudControllerPlaceTest {

    private val directory: Path = createTestDirectory("read-aloud-place")
    private val player = FakeTtsEnginePlayer()
    private val audioSource = FakeSentenceAudioSource(directory)
    private val page = PlaceFakeBook()
    private var engine: TtsReadAloudEngine? = null
    private val controllers = mutableListOf<ReadAloudController>()

    /** The preferences store, which outlives every reader. */
    private var storedPlace: ReadAloudSentencePlace? = null
    private var otherDeviceReadAt: Long? = null
    private var otherDeviceGate: CompletableDeferred<Unit>? = null
    private val leftLibrary = MutableSharedFlow<Unit>()

    /** Holds the place read back until completed (a slow preferences file). */
    private var placeReadGate: CompletableDeferred<Unit>? = null

    /** Holds a start before it is prepared, until completed (the voice still preparing). */
    private var startGate: CompletableDeferred<Unit>? = null
    private var engineSource: TtsSentenceAudioSource = audioSource

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        controllers.forEach { it.close() }
        engine?.stop()
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    @Test
    fun `the highlight and the tap listener come back when the document of the page is built again`() = runTest {
        val controller = open()
        listen(controller)
        assertEquals("c1-0", page.litSentence)
        assertTrue("c1.xhtml" in page.tapListening)

        // The owner's steps (2026-11-15): scroll away and back (the document was loaded again meanwhile), Pause, Play.
        page.turnByHand()
        runCurrent()
        page.rebuildDocument()
        page.visibleIds = null
        runCurrent()
        controller.pause()
        runCurrent()
        controller.togglePlayback()
        reportStarted()

        assertEquals("c1-0", page.litSentence, "the sentence being read is highlighted again")
        assertTrue("c1.xhtml" in page.tapListening, "a double tap on the page is heard again")
    }

    @Test
    fun `a document built again at the same place gets its marks and its highlight back`() = runTest {
        val controller = open()
        listen(controller)
        assertEquals("c1-0", page.litSentence)

        // Rotation, a font reload, a chapter start: the locator is the same, so its flow says nothing; the page says it.
        page.rebuildAtSamePlace()
        runCurrent()

        assertEquals("c1-0", page.litSentence, "the sentence being read is highlighted again")
        assertTrue("c1.xhtml" in page.tapListening, "a double tap on the page is heard again")
        assertTrue(controller.isFollowingVoice.first())
    }

    @Test
    fun `an extraction the page did not answer is tried again on the next move`() = runTest {
        val controller = open()
        listen(controller)

        page.failedExtractions = 1 // the navigator is gone for a moment: no answer, not "no sentences"
        page.rebuildDocument()
        runCurrent()
        page.currentLocator.value = page.currentLocator.value.copy(progression = 0.3)
        runCurrent()

        assertEquals("c1-0", page.litSentence, "the next move marks the page and draws the highlight")
        assertTrue("c1.xhtml" in page.tapListening, "a double tap on the page is heard")
        stopReading()
    }

    @Test
    fun `a move while the marks go back in still ends with the tap listener and the highlight`() = runTest {
        val controller = open()
        listen(controller)

        val answer = CompletableDeferred<Unit>()
        page.extractionGate = answer
        page.rebuildDocument()
        runCurrent() // the spans are in, the answer not yet back
        page.currentLocator.value = page.currentLocator.value.copy(progression = 0.3) // a fling goes on
        runCurrent()
        answer.complete(Unit)
        runCurrent()

        assertEquals("c1-0", page.litSentence, "the sentence being read is highlighted")
        assertTrue("c1.xhtml" in page.tapListening, "a double tap on the page is heard")
        stopReading()
    }

    @Test
    fun `a restore whose page never answers does not hold up the next page's restore`() = runTest {
        val controller = open()
        listen(controller)

        page.extractionGate = CompletableDeferred() // the old WebView after a rotation: the script never answers
        page.rebuildDocument()
        runCurrent()
        page.currentLocator.value = page.currentLocator.value.copy(progression = 0.3) // the new page; its spans are in
        runCurrent()

        assertEquals("c1-0", page.litSentence, "the newest page is restored at once, not after the old one's timeout")
        assertTrue("c1.xhtml" in page.tapListening, "a double tap on the newest page is heard")
        stopReading()
    }

    @Test
    fun `a restore still waiting for its page when the reader closes touches the page no more`() = runTest {
        val controller = open()
        listen(controller)

        val answer = CompletableDeferred<Unit>()
        page.extractionGate = answer
        page.rebuildDocument()
        runCurrent() // the spans are in, the answer not yet back
        controller.close()
        answer.complete(Unit)
        runCurrent()

        assertEquals(null, page.litSentence, "nothing is drawn after the reader closed")
        assertFalse("c1.xhtml" in page.tapListening, "no listener is put on after the reader closed")
        stopReading()
    }

    @Test
    fun `the highlight is taken off only once its redraw has the follower`() = runTest {
        val controller = open()
        listen(controller)

        val slow = CompletableDeferred<Unit>()
        page.highlightGate = slow
        controller.followVoice() // the follower is held by a slow highlight
        runCurrent()
        val clearsBefore = page.clears
        page.rebuildAtSamePlace() // its redraw waits for the follower
        runCurrent()

        assertEquals(clearsBefore, page.clears, "a redraw that waits and may be cancelled has cleared nothing")
        page.highlightGate = null
        slow.complete(Unit)
        runCurrent()
        assertEquals("c1-0", page.litSentence)
        stopReading()
    }

    @Test
    fun `a page that answers nothing twice is asked again later and the reload still follows the voice`() = runTest {
        val controller = open()
        listen(controller)

        page.unknownProbes = 2 // the navigator is not there for the question and for its second try
        page.rebuildAtSamePlace()
        page.visibleIds = emptySet() // the new layout leaves the page off the sentence being read
        runCurrent()
        assertEquals(null, page.litSentence, "nothing is guessed on silence")
        advanceTimeBy(5_000) // no page move comes
        runCurrent()

        assertEquals(Highlight("c1-0", goTo = true, turn = true), page.highlights.last(), "asked again, the page goes back to the voice")
        assertEquals("c1-0", page.litSentence)
        stopReading()
    }

    @Test
    fun `an extraction the page did not answer is tried again without a page move`() = runTest {
        val controller = open()
        listen(controller)

        page.failedExtractions = 1
        page.rebuildDocument()
        runCurrent()
        advanceTimeBy(5_000) // no page move comes

        assertEquals("c1-0", page.litSentence, "the marks and the highlight come back on the retry")
        assertTrue("c1.xhtml" in page.tapListening, "a double tap on the page is heard")
        stopReading()
    }

    @Test
    fun `a page moved away by hand while the reload's marks go back in is not taken back`() = runTest {
        val controller = open()
        listen(controller)

        val answer = CompletableDeferred<Unit>()
        page.extractionGate = answer
        page.rebuildAtSamePlace() // a rotation: its restore carries a refollow and waits on the page
        runCurrent()
        page.pageTouches.tryEmit(Unit) // then the reader scrolls away on purpose
        runCurrent()
        page.turnByHand()
        runCurrent()
        page.extractionGate = null
        answer.complete(Unit)
        runCurrent()

        assertFalse(page.highlights.last().goTo, "the page stays where the reader put it")
        assertFalse(controller.isFollowingVoice.first(), "the reader left the voice")
        stopReading()
    }

    @Test
    fun `a page move is not held back and not lost while a highlight holds the follower`() = runTest {
        val controller = open()
        listen(controller)

        val slow = CompletableDeferred<Unit>()
        page.highlightGate = slow
        controller.followVoice() // the follower is held by a slow highlight
        runCurrent()
        page.currentLocator.value = page.currentLocator.value.copy(progression = 0.3) // the page report waits for the follower
        runCurrent()
        val extractionsBefore = page.extractions
        page.showUnmarked("c2.xhtml") // the next page move must still be heard meanwhile
        runCurrent()

        assertEquals(extractionsBefore + 1, page.extractions, "the page shown last is marked while the follower is busy")
        page.highlightGate = null
        slow.complete(Unit)
        runCurrent()
        stopReading()
    }

    @Test
    fun `a pause while the redraw waits its turn arms no page turn`() = runTest {
        val controller = open()
        listen(controller)

        val slow = CompletableDeferred<Unit>()
        page.highlightGate = slow
        controller.followVoice() // back to the voice: its highlight holds the follower, slowly
        runCurrent()
        page.rebuildAtSamePlace() // the redraw of the new document waits for the follower
        runCurrent()
        controller.pause()
        runCurrent()
        page.highlightGate = null
        slow.complete(Unit)
        runCurrent()

        assertEquals("c1-0", page.litSentence, "the paused sentence is highlighted")
        assertFalse(page.pendingTurn, "nothing is reading to time a turn")
    }

    @Test
    fun `a rotation while the marks go back in still follows the voice on the new document`() = runTest {
        val controller = open()
        listen(controller)

        val answer = CompletableDeferred<Unit>()
        page.extractionGate = answer
        page.rebuildDocument() // the marks go back in, slowly
        runCurrent()
        // Then a rotation: a new document whose reflow leaves the page after the sentence being read.
        page.rebuildAtSamePlace()
        page.visibleIds = emptySet()
        page.currentLocator.value = page.currentLocator.value.copy(progression = 0.31)
        runCurrent()
        page.extractionGate = null
        answer.complete(Unit)
        runCurrent()

        assertEquals(Highlight("c1-0", goTo = true, turn = true), page.highlights.last(), "the page goes back to the voice")
        assertEquals("c1-0", page.litSentence)
        stopReading()
    }

    @Test
    fun `a page that holds no sentence is not read through on every move`() = runTest {
        val controller = open()
        listen(controller)

        page.showUnmarked("c9.xhtml") // an image chapter: marking it finds no sentence
        runCurrent()
        val afterShown = page.extractions
        repeat(5) { move ->
            page.currentLocator.value = page.currentLocator.value.copy(progression = 0.1 * (move + 1))
            runCurrent()
        }

        assertEquals(afterShown, page.extractions, "five moves on the same page extract no chapter")
    }

    @Test
    fun `a script that failed is not a page without marks - the voice's own page turn stays`() = runTest {
        val controller = open()
        listen(controller)
        assertTrue(page.pendingTurn, "the sentence read has its page turn waiting")
        val extractionsBefore = page.extractions

        page.answersUnknown = true // no navigator, no answer, a parse error: the page could not tell
        page.currentLocator.value = page.currentLocator.value.copy(progression = 0.3)
        runCurrent()
        advanceTimeBy(2_000) // the page is asked once more
        runCurrent()

        assertTrue(page.pendingTurn, "the voice's own page turn is not cancelled by a failed script")
        assertEquals(extractionsBefore, page.extractions, "nothing is marked again on a guess")
        assertEquals("c1-0", page.litSentence)
        stopReading()
    }

    @Test
    fun `a page that answers on the second try is marked then and not before`() = runTest {
        val controller = open()
        listen(controller)
        page.unknownProbes = 1 // the navigator is not ready for the first question
        page.rebuildAtSamePlace()

        runCurrent()
        assertEquals(null, page.litSentence, "nothing is guessed on the first silence")
        advanceTimeBy(2_000)
        runCurrent()

        assertEquals("c1-0", page.litSentence, "the second question found the marks missing")
        assertTrue("c1.xhtml" in page.tapListening)
        stopReading()
    }

    @Test
    fun `the voice's page turn is armed again when the highlight is drawn on a new document`() = runTest {
        val controller = open()
        listen(controller)

        page.rebuildAtSamePlace()
        runCurrent()

        assertTrue(page.pendingTurn, "drawing cancels the turn pending; a reading voice has it armed again")
        stopReading()
    }

    @Test
    fun `a rotation moves the page off the voice - the voice is followed again on the new document`() = runTest {
        val controller = open()
        listen(controller)
        assertTrue(controller.isFollowingVoice.first())

        // Fold 3, 2026-11-15: the navigator is not there for the first question; the reflow then puts the page after the
        // sentence being read, so the page report that follows says "not on this page" and stops following.
        page.unknownProbes = 1
        page.rebuildAtSamePlace()
        page.visibleIds = emptySet()
        page.currentLocator.value = page.currentLocator.value.copy(progression = 0.31)
        runCurrent()

        assertEquals(Highlight("c1-0", goTo = true, turn = true), page.highlights.last(), "the page goes back to the voice")
        assertTrue(controller.isFollowingVoice.first(), "a reflow is not a page turned by hand")
        stopReading()
    }

    @Test
    fun `a paused voice gets its highlight back and no turn`() = runTest {
        val controller = open()
        listen(controller)
        controller.pause()
        runCurrent()

        page.rebuildAtSamePlace()
        runCurrent()

        assertEquals("c1-0", page.litSentence)
        assertFalse(page.pendingTurn, "nothing is reading to time a turn")
    }

    @Test
    fun `a chapter shown by hand while another is read gets its sentence marks and its tap listener`() = runTest {
        val controller = open()
        listen(controller)

        page.showUnmarked("c2.xhtml")
        runCurrent()

        assertFalse("c2.xhtml" in page.unmarked, "the page shown has its sentence marks")
        assertTrue("c2.xhtml" in page.tapListening, "a double tap there is heard")
        assertEquals("c1.xhtml", engine().playbackInfo?.chapterHref, "the voice stays in its chapter")
    }

    @Test
    fun `a page turned by hand keeps the highlight drawn and the page where it is`() = runTest {
        val controller = open()
        listen(controller)
        assertEquals(Highlight("c1-0", goTo = false, turn = true), page.highlights.last())

        page.turnByHand()
        runCurrent()
        assertFalse(controller.isFollowingVoice.first())

        player.finishCurrentItem()
        runCurrent()

        assertEquals(Highlight("c1-1", goTo = false, turn = false), page.highlights.last())
        assertEquals(0, page.turns)
        stopReading()
    }

    @Test
    fun `RA-23 - the second part of a sentence read in parts is highlighted as its own part`() = runTest {
        page.firstSentenceInParts = true
        val controller = open()
        listen(controller)
        val first = page.highlightedLocators.last()

        player.finishCurrentItem()
        runCurrent()
        val second = page.highlightedLocators.last()

        assertEquals("c1-0", second.fragments?.firstOrNull())
        assertNotEquals(first, second, "the highlight moves on to the part being read")
        assertEquals("and its second part.", second.readAloudChunk?.text)
        // RA-23 review: the text around it picks this part should its words repeat in the element.
        assertEquals("The first part of a long sentence,".takeLast(32), second.readAloudChunk?.before)
        assertEquals("", second.readAloudChunk?.after)
        assertEquals("and its second part.", first.readAloudChunk?.after)
        stopReading()
    }

    @Test
    fun `RA-23 review - a part whose page text was not found lights the whole element`() = runTest {
        val controller = open()
        val parts = listOf(
            TtsSentence(index = 0, elementId = "e", text = "Soft hyphen­ated first part,", rawText = null),
            TtsSentence(index = 1, elementId = "e", text = "and the second.", rawText = "and the second."),
        )

        assertEquals(null, readAloudChunkOf(parts, parts[0])?.text, "nothing to find on the page: the element is lit")
        assertEquals("and the second.", readAloudChunkOf(parts, parts[1])?.text)
        controller.close()
    }

    @Test
    fun `RA-34 review - a closed reader is not kept by the engine`() = runTest {
        val controller = open()
        assertTrue(engine!!.nextChapterOpening != null)

        controller.close()

        assertEquals(null, engine!!.nextChapterOpening, "the @Single engine lets go of the closed reader")
    }

    @Test
    fun `back to the voice goes to the sentence being read and follows again`() = runTest {
        val controller = open()
        listen(controller)
        page.turnByHand()
        runCurrent()

        controller.followVoice()
        runCurrent()

        assertEquals(Highlight("c1-0", goTo = true, turn = true), page.highlights.last())
        assertTrue(controller.isFollowingVoice.first())
        stopReading()
    }

    // The case of the old chapter-change guard that still matters (finding 6): the page left
    // the voice's chapter while reading, then the voice stopped; Listen reads the page's chapter.
    @Test
    fun `after a stop with the page in another chapter Listen reads the page's chapter`() = runTest {
        val controller = open()
        listen(controller)
        page.goToChapter("c2.xhtml") // by hand, while reading: the voice stays in c1
        runCurrent()
        assertEquals("c1.xhtml", engine!!.chapterHref)

        controller.stop()
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        reportStarted()

        assertEquals("c2.xhtml", engine!!.chapterHref)
        stopReading()
    }

    @Test
    fun `RA-9 - Listen after reading on by eye starts on the page shown - not at the kept sentence`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-0", savedAtMs = 1)
        page.visibleIds = setOf("c1-2")
        val controller = open()

        listen(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `QA-BUG-0197 - after a kill Listen resumes the kept sentence although the reader reopened on an earlier page`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0")
        val controller = open()

        listen(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `QA-BUG-0197 - paging back in a live session and pressing Listen starts on the page shown`() = runTest {
        // Saved by this session, with a clock that says it is old: only the session id counts.
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1, sessionId = ReadAloudProcess.sessionId)
        page.visibleIds = setOf("c1-0")
        val controller = open()

        listen(controller)

        assertEquals("c1-0", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 - a kept sentence from an earlier run is not used after a sentence tap and a Stop`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1) // saved by an earlier run
        page.visibleIds = setOf("c1-0")
        val controller = open()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.playFromSentence("c1-0", "c1.xhtml") // a start that does not ask for the kept place
        reportStarted()
        assertEquals("c1-0", engine!!.currentSentence.value?.elementId, "precondition: the tap started reading")
        engine!!.stop() // Stop from the media session
        runCurrent()

        listen(controller)

        assertEquals("c1-0", engine!!.currentSentence.value?.elementId, "Play after a Stop starts on the page shown")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 2 - a tap before the kept place is read lets it go for good`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1) // saved by an earlier run
        page.visibleIds = setOf("c1-0")
        placeReadGate = CompletableDeferred() // a slow preferences read: the tap comes first
        val controller = open()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.playFromSentence("c1-0", "c1.xhtml")
        reportStarted()
        assertEquals("c1-0", engine!!.currentSentence.value?.elementId, "precondition: the tap started reading")
        engine!!.stop()
        runCurrent()
        placeReadGate!!.complete(Unit) // the read ends after the tap: it must not arm the old place again
        runCurrent()

        listen(controller)

        assertEquals("c1-0", engine!!.currentSentence.value?.elementId, "Play after a Stop starts on the page shown")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 4 - a tap stopped before its start went through keeps the kept place`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0")
        val controller = open()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        startGate = CompletableDeferred() // the voice is still preparing: the start waits before it is prepared
        controller.playFromSentence("c1-0", "c1.xhtml")
        runCurrent()
        controller.stop() // Stop before the start went through
        runCurrent()
        startGate!!.complete(Unit)
        startGate = null
        runCurrent()

        listen(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "the tap never began, so the next plain Play still resumes the kept sentence")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 5 - a plain Play stopped before it began keeps the kept place`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0", "c1-2")
        val controller = open()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        page.visibleGate = gate // the page is slow to say which sentence it shows: the start waits there
        controller.togglePlayback()
        runCurrent()
        controller.stop() // Stop before the plain Play began
        runCurrent()
        gate.complete(Unit)
        page.visibleGate = null
        runCurrent()

        listen(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "the Play never began, so the next plain Play still resumes the kept sentence")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 4 - a chapter start stopped before it went through keeps the kept place`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0")
        val controller = open()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        startGate = CompletableDeferred() // stopped before it went through, as in the tap case
        controller.playFromChapterStart("c1.xhtml")
        runCurrent()
        controller.stop()
        runCurrent()
        startGate!!.complete(Unit)
        startGate = null
        runCurrent()

        listen(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "the chapter start never began, so the next plain Play still resumes the kept sentence")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 2 - a reopen then a plain Play resumes the kept sentence`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0", "c1-2")
        val controller = open()

        listen(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "RA-12: the first Play after a reopen resumes the kept sentence")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 2 - Pause then Play continues the sentence paused`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0", "c1-1", "c1-2")
        val controller = open()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.playFromSentence("c1-1", "c1.xhtml")
        reportStarted()
        controller.pause()
        runCurrent()
        assertEquals("c1-1", engine!!.currentSentence.value?.elementId, "precondition: paused on the tapped sentence")

        playAfterPause(controller)

        assertEquals("c1-1", engine!!.currentSentence.value?.elementId, "Play after a Pause goes on where it paused")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 3 - a tap that starts nothing keeps the kept place for the next plain Play`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1) // saved by an earlier run
        page.visibleIds = setOf("c1-0", "c1-2")
        val controller = open()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.playFromSentence("zz-9", "c1.xhtml") // a sentence the chapter does not have: nothing starts
        runCurrent()

        listen(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "the first plain Play after the reopen still resumes the kept sentence")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 3 - a plain Play into the next chapter past an empty one is not a deliberate start`() = runTest {
        storedPlace = ReadAloudSentencePlace("c2.xhtml", "c2-1", savedAtMs = 1) // saved by an earlier run
        page.emptyHrefs = setOf("c1.xhtml")
        val controller = open()

        listen(controller)

        assertEquals("c2-1", engine!!.currentSentence.value?.elementId, "RA-12: the first plain Play resumes the kept sentence of the chapter it reaches")
        stopReading()
    }

    @Test
    fun `QA-BUG-1194 round 3 - a reopen then Pause then Play goes on where it paused`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0", "c1-1", "c1-2")
        val controller = open()
        listen(controller) // a plain Play resumes the kept sentence, no tap first
        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "precondition: the kept sentence is read")
        controller.pause()
        runCurrent()

        playAfterPause(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "Play after a Pause goes on where it paused")
        stopReading()
    }

    @Test
    fun `closed while reading - reading goes on into the next chapter and the place is kept`() = runTest {
        val controller = open()
        listen(controller)
        controller.close()
        runCurrent()

        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem() // c1's last sentence
        runCurrent()
        reportStarted()

        assertEquals("c2.xhtml", engine!!.chapterHref)
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
        assertEquals(ReadAloudSentencePlace("c2.xhtml", "c2-0", closed = true), storedPlace?.copy(savedAtMs = 0, sessionId = null))
        stopReading()
    }

    @Test
    fun `closed while reading - bilingual reading goes on in the background`() = runTest {
        val controller = open()
        listen(controller)
        controller.setBilingual(com.retro99.reader.ui.tts.FakeSentenceTranslator(), "en", "de")
        controller.close()
        runCurrent()

        assertTrue(engine!!.translationAudio != null, "the translations must outlive the reader screen")
        stopReading()
    }

    @Test
    fun `closed while reading - bilingual ends when the reading ends`() = runTest {
        val controller = open()
        listen(controller)
        controller.setBilingual(com.retro99.reader.ui.tts.FakeSentenceTranslator(), "en", "de")
        controller.close()
        runCurrent()
        stopReading()

        assertEquals(null, engine!!.translationAudio)
    }

    @Test
    fun `closed while not reading - bilingual ends with the reader`() = runTest {
        val controller = open()
        val translator = com.retro99.reader.ui.tts.FakeSentenceTranslator()
        controller.setBilingual(translator, "en", "de")
        controller.close()
        runCurrent()

        assertEquals(null, engine!!.translationAudio)
        assertEquals(1, translator.closed, "the translator clients are closed with the reader")
    }

    @Test
    fun `turning bilingual off in one book's reader leaves another book's bilingual reading alone`() = runTest {
        val other = open("book-2")
        val reading = open("book-1")
        listen(reading)
        reading.setBilingual(com.retro99.reader.ui.tts.FakeSentenceTranslator(), "en", "de")
        val audio = engine!!.translationAudio
        assertTrue(audio != null)

        other.setBilingual(null, null, null) // what a reader does while its own book's mode is off

        assertTrue(engine!!.translationAudio === audio, "book-1's translations must keep playing")
        stopReading()
    }

    private class SpyAudio : com.retro99.reader.ui.tts.TranslationAudio {
        var cleared = 0
        override fun prefetch(sentences: List<com.retro99.reader.ui.tts.TtsSentence>, from: Int, rate: Float, pitch: Float) = Unit
        override suspend fun clipFor(sentence: com.retro99.reader.ui.tts.TtsSentence, rate: Float, pitch: Float): com.retro99.reader.ui.tts.TranslationClip? = null
        override fun clear() { cleared++ }
    }

    @Test
    fun `bilingual off in an idle reader leaves translations another book set before play`() = runTest {
        val other = open("book-2")
        val spy = SpyAudio()
        engine!!.translationAudio = spy // another book's reader, set before its reading starts
        val idle = open("book-1")

        idle.setBilingual(null, null, null)

        assertTrue(engine!!.translationAudio === spy, "book-2's translations must stay")
        assertEquals(0, spy.cleared)
    }

    @Test
    fun `bilingual on in a reader leaves another book's background translations uncleared`() = runTest {
        val other = open("book-2")
        val spy = SpyAudio()
        engine!!.translationAudio = spy
        val idle = open("book-1")

        idle.setBilingual(com.retro99.reader.ui.tts.FakeSentenceTranslator(), "en", "de")

        assertEquals(0, spy.cleared, "another book's clips are not this reader's to clear")
    }

    @Test
    fun `turning bilingual off in the same book's reopened reader ends the kept reading's translations`() = runTest {
        val first = open("book-1")
        listen(first)
        first.setBilingual(com.retro99.reader.ui.tts.FakeSentenceTranslator(), "en", "de")
        first.close()
        runCurrent()
        assertTrue(engine!!.translationAudio != null)

        val reopened = open("book-1")
        reopened.setBilingual(null, null, null)

        assertEquals(null, engine!!.translationAudio)
        stopReading()
    }

    @Test
    fun `turning bilingual off closes the translator clients`() = runTest {
        val controller = open()
        val translator = com.retro99.reader.ui.tts.FakeSentenceTranslator()
        controller.setBilingual(translator, "en", "de")
        controller.setBilingual(null, null, null)

        assertEquals(null, engine!!.translationAudio)
        assertEquals(1, translator.closed)
    }

    @Test
    fun `closed between chapters - reading still goes on`() = runTest {
        val controller = open()
        listen(controller)
        page.loadsChapters = false // the next chapter's page never comes: the hand-over waits
        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }
        assertEquals("c1.xhtml", engine!!.chapterHref)

        controller.close()
        runCurrent()
        reportStarted()

        assertEquals("c2.xhtml", engine!!.chapterHref)
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `an older reader closing after a newer one opened on the book starts no second keeper`() = runTest {
        val older = open()
        listen(older)
        val newer = open()
        runCurrent()

        older.close()
        runCurrent()
        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }

        reportStarted()

        // The newer reader's screen hands chapters over (its view model's sync coordinator, not
        // here): no keeper took c2 behind its back, and none saved a closed place.
        assertEquals("c1.xhtml", engine!!.chapterHref)
        assertEquals(false, storedPlace?.closed)
        assertFalse(ReadAloudController.isKeepingAfterClose(), "a keeper started")
        newer.close()
        stopReading()
    }

    @Test
    fun `a place kept after the reader closed is landed on once`() = runTest {
        storedPlace = ReadAloudSentencePlace("c2.xhtml", "c2-1", closed = true, savedAtMs = 5)
        open()
        advanceTimeBy(3_000) // the landing waits for the page to settle
        runCurrent()

        // Round 3: by the sentence, with its highlight, as the voice turns to it.
        assertEquals(listOf(Highlight("c2-1", goTo = true, turn = false)), page.highlights)
        assertEquals(false, storedPlace?.closed)

        controllers.removeAt(controllers.lastIndex).close()
        open()
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(1, page.highlights.size)
    }

    @Test
    fun `newer reading on another device wins over the place kept after the reader closed`() = runTest {
        storedPlace = ReadAloudSentencePlace("c2.xhtml", "c2-1", closed = true, savedAtMs = 5)
        otherDeviceReadAt = 6

        open()
        advanceTimeBy(3_000)
        runCurrent()

        assertTrue(page.highlights.isEmpty() && page.wentTo.isEmpty())
    }


    // ---- round 2 (run readaloud-place-keeping-fix2) ----

    @Test
    fun `a stop outside the controller in a hand-over gap - a later close starts nothing`() = runTest {
        val controller = open()
        listen(controller)
        page.loadsChapters = false // the next chapter never comes: the gap stays open
        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }
        engine!!.stop() // the library mini player's X, or the engine stopping by itself
        runCurrent()

        controller.close()
        runCurrent()
        reportStarted()

        assertEquals(null, engine!!.currentSentence.value?.elementId, "a keeper started the next chapter")
        assertFalse(ReadAloudController.isKeepingAfterClose())
    }

    @Test
    fun `the place is read before Listen starts - Listen waits for a slow read`() = runTest {
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0", "c1-2")
        placeReadGate = CompletableDeferred()
        val controller = open() // returns without the place: it is read off the main thread

        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        placeReadGate!!.complete(Unit)
        runCurrent()
        reportStarted()

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `a reopen during the closed reader's hand-over finishes it`() = runTest {
        val controller = open()
        listen(controller)
        controller.close()
        runCurrent()
        page.textGate = CompletableDeferred() // the next chapter's text is still being read
        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }

        val reopened = open()
        page.textGate!!.complete(Unit)
        runCurrent()
        reportStarted()

        assertEquals("c2.xhtml", engine!!.chapterHref)
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
        assertTrue(engine!!.isSessionRunning.value, "reading ended at the reopen")
        reopened.close()
        stopReading()
    }

    @Test
    fun `a reopen while paused lands on the paused sentence with its highlight`() = runTest {
        val controller = open()
        listen(controller)
        player.finishCurrentItem()
        runCurrent()
        controller.close()
        runCurrent()
        engine!!.pause() // from the notification, with the reader closed
        runCurrent()
        page.highlights.clear()

        open()
        advanceTimeBy(3_000) // the landing waits for the page to settle
        runCurrent()

        // Round 3: no turn of its own while paused.
        assertEquals(Highlight("c1-1", goTo = true, turn = false), page.highlights.lastOrNull())
        stopReading()
    }

    private fun TestScope.listeningInLongChapter(): ReadAloudController {
        page.goToChapter("c4.xhtml")
        page.showPage(0)
        val controller = open()
        listen(controller)
        assertEquals("c4-0", engine!!.currentSentence.value?.elementId)
        return controller
    }

    private suspend fun TestScope.moveAwayFromVoice(controller: ReadAloudController, manualTurn: Boolean = true) {
        if (manualTurn) {
            page.manualPageSwipes.tryEmit(Unit)
            runCurrent()
        }
        page.showPage(1)
        runCurrent()
        assertFalse(controller.isFollowingVoice.first(), "the visible page does not show the speaking sentence")
    }

    private fun TestScope.reopenAfterPause(): ReadAloudController {
        page.highlights.clear()
        val reopened = open()
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals("c4-0", engine!!.currentSentence.value?.elementId, "the voice's own place is still available")
        return reopened
    }

    @Test
    fun `QA-BUG-1184 - a page turned before Pause in the visible reader stays on reopen`() = runTest {
        val controller = listeningInLongChapter()
        moveAwayFromVoice(controller)
        controller.togglePlayback()
        runCurrent()
        assertFalse(engine!!.isSessionRunning.value)
        assertEquals("c4-0", engine!!.currentSentence.value?.elementId, "Pause keeps the voice's place")
        controller.close()
        runCurrent()

        val reopened = reopenAfterPause()
        assertEquals(1, page.shownPage, "reopening stays on the page explicitly turned to before Pause")
        assertFalse(reopened.isFollowingVoice.first())
        assertTrue(page.highlights.none { it.goTo }, "reopening does not jump to the paused voice")

        playAfterPause(reopened)
        assertEquals("c4-0", engine!!.currentSentence.value?.elementId)
        assertEquals(0, page.shownPage, "explicit Play still takes the reader back to the voice")
        stopReading()
    }

    @Test
    fun `QA-BUG-1184 - Back to listening after reopening still locates the paused sentence`() = runTest {
        val controller = listeningInLongChapter()
        moveAwayFromVoice(controller)
        controller.togglePlayback()
        runCurrent()
        controller.close()

        val reopened = reopenAfterPause()
        assertEquals(1, page.shownPage)
        reopened.followVoice()
        runCurrent()

        assertEquals(0, page.shownPage)
        assertTrue(reopened.isFollowingVoice.first())
        assertFalse(engine!!.isSessionRunning.value, "Back to listening locates the sentence while staying paused")
        stopReading()
    }

    @Test
    fun `QA-BUG-1184 - notification resume and pause on the same sentence overrides the visible pause`() = runTest {
        val controller = listeningInLongChapter()
        moveAwayFromVoice(controller)
        controller.togglePlayback()
        runCurrent()
        controller.close()
        runCurrent()

        player.reportOutsideResume()
        assertTrue(engine!!.isSessionRunning.value)
        player.reportOutsidePause()
        assertFalse(engine!!.isSessionRunning.value)
        runCurrent()

        reopenAfterPause()
        assertLandedOn(0)
        stopReading()
    }

    @Test
    fun `QA-BUG-1184 - a layout move while the voice speaks does not choose a page on reopen`() = runTest {
        val controller = listeningInLongChapter()
        moveAwayFromVoice(controller, manualTurn = false)
        controller.togglePlayback()
        runCurrent()
        controller.close()

        reopenAfterPause()
        assertLandedOn(0)
        stopReading()
    }

    @Test
    fun `QA-BUG-1184 - a center touch followed by layout movement does not count as turning a page`() = runTest {
        val controller = listeningInLongChapter()
        page.pageTouches.tryEmit(Unit)
        runCurrent()
        moveAwayFromVoice(controller, manualTurn = false)
        controller.togglePlayback()
        runCurrent()
        controller.close()

        reopenAfterPause()
        assertLandedOn(0)
        stopReading()
    }

    @Test
    fun `QA-BUG-1184 - another manual turn during the same visible pause keeps its latest page`() = runTest {
        val controller = listeningInLongChapter()
        moveAwayFromVoice(controller)
        controller.togglePlayback()
        runCurrent()
        page.manualPageSwipes.tryEmit(Unit)
        runCurrent()
        page.showPage(2)
        runCurrent()
        controller.close()

        val reopened = reopenAfterPause()
        assertEquals(2, page.shownPage, "the last manual page during the same pause stays on reopen")
        playAfterPause(reopened)
        assertEquals(0, page.shownPage, "Play still resumes at the paused voice")
        stopReading()
    }

    @Test
    fun `QA-BUG-1184 - closing layout reports do not erase the saved manual page`() = runTest {
        val controller = listeningInLongChapter()
        moveAwayFromVoice(controller)
        controller.togglePlayback()
        runCurrent()
        val saved = page.currentLocator.value
        controller.readerClosing(saved.href, saved.progression)
        // Android saves the chosen page on Back, then its disappearing controls repaginate
        // the old reader before the scoped controller is finally disposed.
        page.currentLocator.value = saved.copy(progression = 0.09)
        runCurrent()
        controller.close()
        runCurrent()
        page.showPage(1) // A fresh navigator opens at the reading place saved on Back.

        val reopened = reopenAfterPause()
        assertEquals(1, page.shownPage, "the closing reader's late viewport geometry cannot replace its saved page")
        assertFalse(reopened.isFollowingVoice.first())
        stopReading()
    }

    @Test
    fun `closing the reader while a start is still pending cancels it without a start timeout`() = runTest {
        val controller = open()
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        val outcomes = mutableListOf<TtsPlaybackOperation>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.playbackOperations.collect { outcomes += it }
        }
        startGate = CompletableDeferred()
        controller.togglePlayback()
        runCurrent()
        assertEquals(1, outcomes.count { it is TtsPlaybackOperation.Attempted }, "start should be pending: $outcomes")

        controller.readerClosing("c1.xhtml", 0.0)
        runCurrent()

        val cancelled = outcomes.filterIsInstance<TtsPlaybackOperation.Cancelled>()
        assertEquals(1, cancelled.size, "closing reader must cancel pending start: $outcomes")
        assertEquals(TtsPlaybackFailureReason.OPERATION_CANCELLED, cancelled.single().reasonCode)

        advanceTimeBy(31_000L)
        runCurrent()
        assertTrue(outcomes.none { it is TtsPlaybackOperation.Failed }, "must not emit start_timeout after closing: $outcomes")
        startGate!!.complete(Unit)
        startGate = null
        stopReading()
    }

    @Test
    fun `closing the reader while reading aloud is already playing leaves playback running`() = runTest {
        val controller = open()
        listen(controller)
        assertTrue(controller.isReadingThisBook(), "expected playback to be running before closing")

        controller.readerClosing("c1.xhtml", 0.0)
        runCurrent()

        assertTrue(controller.isReadingThisBook(), "closing reader while playing must not stop active playback")
        stopReading()
    }

    @Test
    fun `QA-BUG-1184 - a reader pause while following still reopens at the voice`() = runTest {
        val controller = listeningInLongChapter()
        assertTrue(controller.isFollowingVoice.first())
        controller.togglePlayback()
        runCurrent()
        controller.close()
        page.showPage(1) // The new layout initially reports a different page.

        reopenAfterPause()
        assertLandedOn(0)
        stopReading()
    }

    @Test
    fun `RA-31 - after a hand-over into a chapter played from prepared audio the counter matches the highlight`() = runTest {
        val prepared = PreparedSentenceAudioSource(directory)
        prepared.install(
            "book-1", "local", "c2.xhtml", page.sentencesOf("c2.xhtml").map { it.text },
            PreparedVoiceSettings("en-us", "v1", 1f, 1f), listOf(1_000L, 1_000L),
        )
        engineSource = prepared
        val controller = open()
        listen(controller)
        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }
        controller.playFromChapterStart("c2.xhtml") // what the screen's hand-over does
        runCurrent()
        reportStarted()

        repeat(2) { step ->
            val sentence = engine!!.currentSentence.value!!
            assertEquals("c2-$step", sentence.elementId)
            assertEquals("c2-$step", page.highlights.last().id, "highlight at step $step")
            assertEquals(step + 1, controller.sentenceNumber(sentence), "counter at step $step")
            assertEquals(2, controller.sentenceCount.first(), "total at step $step")
            player.finishCurrentItem()
            runCurrent()
        }
        stopReading()
    }

    // ---- round 3 (run readaloud-place-keeping-fix3) ----

    /** Reads c4 from page 0 with the reader closed up to sentence [target], then pauses or stops there. */
    private fun TestScope.closeAndReadOnTo(target: Int, stop: Boolean) {
        page.goToChapter("c4.xhtml")
        page.showPage(0)
        val controller = open()
        listen(controller)
        controller.close()
        runCurrent()
        repeat(target) {
            player.finishCurrentItem()
            runCurrent()
        }
        assertEquals("c4-$target", engine!!.currentSentence.value?.elementId)
        if (stop) {
            engine!!.stop() // the library mini player's X
            advanceTimeBy(2_000)
        } else {
            engine!!.pause() // the notification, with the reader closed
        }
        runCurrent()
        page.highlights.clear()
        page.showPage(0) // the reader opens again on the last page it showed
    }

    private fun TestScope.assertLandedOn(target: Int) {
        assertEquals(target, page.shownPage, "the page landed on")
        assertEquals(Highlight("c4-$target", goTo = true, turn = false), page.highlights.lastOrNull())
    }

    @Test
    fun `finding 1 - a reopen while paused one page ahead lands on the paused sentence's page with its highlight`() = runTest {
        closeAndReadOnTo(1, stop = false)
        open()
        // The reader lays the chapter out again (the read aloud bar takes its room): the page goes back.
        backgroundScope.launch {
            kotlinx.coroutines.delay(300)
            page.showPage(0)
        }
        advanceTimeBy(3_000)
        runCurrent()
        assertLandedOn(1)
        stopReading()
    }

    @Test
    fun `finding 1 - a reopen while paused several pages ahead lands on the paused sentence's page`() = runTest {
        closeAndReadOnTo(5, stop = false)
        open()
        advanceTimeBy(3_000)
        runCurrent()
        assertLandedOn(5)
        stopReading()
    }

    @Test
    fun `finding 1 - a reopen after a stop one page ahead lands on the stopped sentence's page`() = runTest {
        closeAndReadOnTo(1, stop = true)
        open()
        advanceTimeBy(3_000)
        runCurrent()
        assertLandedOn(1)
    }

    @Test
    fun `finding 1 - a reopen after a stop several pages ahead lands on the stopped sentence's page`() = runTest {
        closeAndReadOnTo(6, stop = true)
        open()
        advanceTimeBy(3_000)
        runCurrent()
        assertLandedOn(6)
    }

    @Test
    fun `QA-BUG-1186 - a reopen after a Stop with no reader on screen lands on the stopped page and lights nothing`() = runTest {
        closeAndReadOnTo(3, stop = true) // Listen from Home, then Stop on the mini-player
        val controller = open()
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(3, page.shownPage, "the page landed on the stopped sentence's")
        assertEquals(null, page.litSentence, "a stopped reading left its last sentence lit on the page")
        assertEquals(false, controller.isPlaying.first(), "the reopened reader shows a stopped reading as playing")
        assertEquals(null, engine!!.currentSentence.value)
    }

    @Test
    fun `QA-BUG-1186 - a reopen while paused still lights the paused sentence`() = runTest {
        closeAndReadOnTo(3, stop = false)
        open()
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals("c4-3", page.litSentence, "the paused sentence is lit")
        stopReading()
    }

    @Test
    fun `QA-BUG-1193 - a Play inside the settle window of a stopped reopen keeps the sentence the voice reads lit`() = runTest {
        for (pressAfterMs in listOf(0L, 100L, 300L, 700L)) {
            closeAndReadOnTo(3, stop = true) // Listen from Home, then Stop on the mini-player
            val controller = open()
            advanceTimeBy(pressAfterMs) // the landing still waits for the page to settle
            listen(controller) // Play
            advanceTimeBy(3_000)
            runCurrent()

            val reading = engine!!.currentSentence.value?.elementId
            assertTrue(reading != null, "nothing reads after Play at +${pressAfterMs}ms")
            assertEquals(reading, page.litSentence, "Play at +${pressAfterMs}ms: the sentence the voice reads is not lit")
            player.finishCurrentItem()
            advanceTimeBy(3_000)
            runCurrent()
            val next = engine!!.currentSentence.value?.elementId
            assertEquals(next, page.litSentence, "Play at +${pressAfterMs}ms: the highlight does not follow the voice")
            controller.close()
            runCurrent()
            engine!!.stop()
            runCurrent()
        }
    }

    // ---- round 4 (run readaloud-place-keeping-fix4), finding 1: the reader's own moves end a landing ----

    @Test
    fun `round 4 finding 1 - a page turned by tap during the landing's wait is kept`() = runTest {
        closeAndReadOnTo(5, stop = false)
        val controller = open()
        advanceTimeBy(300) // the landing still waits for the page to settle
        controller.onUserNavigation() // the screen's page turn (tap zone or key)
        page.showPage(2)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(2, page.shownPage, "the page the reader turned to")
        assertTrue(page.highlights.none { it.goTo }, "no landing move after the turn: ${page.highlights}")
        stopReading()
    }

    @Test
    fun `round 4 finding 1 - a swipe during the landing's wait is kept`() = runTest {
        closeAndReadOnTo(5, stop = false)
        open()
        advanceTimeBy(300)
        page.pageTouches.tryEmit(Unit) // the navigator turns on its own after a swipe
        page.showPage(2)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(2, page.shownPage, "the page the reader swiped to")
        assertTrue(page.highlights.none { it.goTo }, "no landing move after the swipe: ${page.highlights}")
        stopReading()
    }

    @Test
    fun `round 4 finding 1 - a swipe within the second look's window is kept and following is not forced`() = runTest {
        closeAndReadOnTo(5, stop = false)
        val controller = open()
        advanceTimeBy(1_200) // landed at about 800 ms; the second look comes about 800 ms later
        runCurrent()
        assertEquals(5, page.shownPage, "landed first")
        page.pageTouches.tryEmit(Unit)
        page.showPage(2)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(2, page.shownPage, "the second look took the page back")
        assertFalse(controller.isFollowingVoice.first(), "following stays off on a page without the voice's sentence")
        stopReading()
    }

    @Test
    fun `round 4 finding 1 - a layout pass within the second look's window still gets the second look`() = runTest {
        closeAndReadOnTo(5, stop = false)
        open()
        advanceTimeBy(1_200)
        runCurrent()
        page.showPage(0) // no touch: the reader laid the chapter out again
        advanceTimeBy(5_000)
        runCurrent()
        assertLandedOn(5)
        stopReading()
    }

    @Test
    fun `round 4 finding 1 - a Contents pick during the wait for the chapter is not pulled back`() = runTest {
        closeAndReadOnTo(5, stop = true)
        page.goToChapter("c1.xhtml") // the reader opens on another chapter
        val otherDevice = CompletableDeferred<Unit>().also { otherDeviceGate = it } // a slow look at other devices
        val controller = open()
        advanceTimeBy(300)
        controller.onUserNavigation() // the Contents pick
        page.goToChapter("c2.xhtml")
        otherDevice.complete(Unit)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals("c2.xhtml", page.currentLocator.value.href, "the chapter picked")
        assertTrue(page.highlights.none { it.goTo }, "no landing after the pick: ${page.highlights}")
    }

    @Test
    fun `round 4 finding 3 - End of ch with the reader open keeps the next chapter's start`() = runTest {
        val controller = open()
        listen(controller)
        player.finishCurrentItem() // c1-1 starts: its place waits for the next write
        runCurrent()

        controller.pausedAtChapterEnd("c2.xhtml") // what the screen's hand-over does for "End of ch."
        engine!!.pause()
        runCurrent()

        assertEquals(ReadAloudSentencePlace("c2.xhtml", null), storedPlace?.copy(savedAtMs = 0L, sessionId = null))
        stopReading()
    }

    @Test
    fun `round 4 finding 4 - the book deleted with the reader open - reading stops and no place is written after`() = runTest {
        val controller = open()
        listen(controller)
        player.finishCurrentItem()
        runCurrent()

        leftLibrary.emit(Unit) // Delete from device tells read aloud first
        runCurrent()

        assertEquals(null, storedPlace, "the place is cleared after the last write")
        assertFalse(engine!!.isPlayingBook("book-1"), "reading stopped")
        controller.close()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(null, storedPlace, "nothing written after")
    }

    @Test
    fun `finding 2 - another book's reader opened in a hand-over gap stops the first book and takes nothing of it`() = runTest {
        val first = open()
        listen(first)
        first.close()
        runCurrent()
        page.textGate = CompletableDeferred() // the next chapter's text is still being read: a gap
        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }

        val other = open(bookUuid = "book-2")
        page.textGate!!.complete(Unit)
        runCurrent()
        reportStarted()

        assertEquals(null, engine!!.currentSentence.value, "the first book's next chapter started")
        assertFalse(engine!!.isBetweenChapters, "the first book's gap is still open")
        assertFalse(ReadAloudController.isKeepingAfterClose(), "the first book's keeper still runs")
        other.close()
        stopReading()
    }

    @Test
    fun `finding 3 - the kept place is set before Listen goes on - on an immediate main dispatcher`() = runTest {
        Dispatchers.setMain(ImmediateMain(StandardTestDispatcher(testScheduler)))
        storedPlace = ReadAloudSentencePlace("c1.xhtml", "c1-2", savedAtMs = 1)
        page.visibleIds = setOf("c1-0", "c1-2")
        placeReadGate = CompletableDeferred()
        val controller = open()

        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        placeReadGate!!.complete(Unit) // the preferences read ends off the main thread
        runCurrent()
        reportStarted()

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `finding 4 - a closed reading that reaches the book's end leaves no chapter gap`() = runTest {
        page.goToChapter("c4.xhtml")
        val controller = open()
        listen(controller)
        controller.close()
        runCurrent()
        repeat(8) {
            player.finishCurrentItem()
            runCurrent()
        }
        advanceTimeBy(2_000)
        runCurrent()

        assertFalse(ReadAloudController.isKeepingAfterClose())
        assertFalse(engine!!.isBetweenChapters, "the book ended but the engine still waits for a next chapter")
    }

    @Test
    fun `finding 4 - a hand-over that cannot show the next chapter leaves no chapter gap`() = runTest {
        val controller = open()
        listen(controller)
        page.loadsChapters = false
        repeat(3) {
            player.finishCurrentItem()
            runCurrent()
        }
        controller.playFromChapterStart("c2.xhtml") // the screen's hand-over
        advanceTimeBy(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS + 1_000)
        runCurrent()

        assertFalse(engine!!.isBetweenChapters, "the hand-over gave up but the gap is still open")
        controller.close()
        runCurrent()
        assertFalse(ReadAloudController.isKeepingAfterClose(), "a later close started the next chapter")
        stopReading()
    }

    @Test
    fun `round 5 - a Next during the closed reader's hand-over moves one sentence in the new chapter`() = runTest {
        val controller = open()
        listen(controller)
        controller.close()
        runCurrent()
        page.textGate = CompletableDeferred() // the next chapter's text is still being read
        repeat(3) {
            player.finishCurrentItem() // c1's sentences end
            runCurrent()
        }

        engine!!.skipToNextSentence() // Next from the media card during the hand-over
        page.textGate!!.complete(Unit)
        runCurrent()
        reportStarted()

        assertEquals("c2.xhtml", engine!!.chapterHref)
        assertEquals("c2-1", engine!!.currentSentence.value?.elementId, "Next in the closed reader's hand-over was dropped")
        stopReading()
    }

    @Test
    fun `round 5 - the closed reader's hand-over into the book's last chapter says it is the last`() = runTest {
        page.goToChapter("c3.xhtml")
        val controller = open()
        listen(controller)
        controller.close()
        runCurrent()
        repeat(2) {
            player.finishCurrentItem() // c3's sentences end
            runCurrent()
        }
        reportStarted()

        assertEquals("c4.xhtml", engine!!.chapterHref)
        assertEquals(true, engine!!.playbackInfo?.isLastChapter, "the last chapter's end would not end the book")
        stopReading()
    }

    @Test
    fun `round 5 finding 7 - End of ch ended with the reader open then closed - Play on the media card reads the next chapter`() = runTest {
        val controller = open()
        listen(controller)
        endChapterOneWithEndOfCh(controller)
        assertEquals("c2.xhtml", page.currentLocator.value.href, "the screen's End of ch. did not show the next chapter")
        controller.close()
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(null, engine!!.currentSentence.value, "nothing reads after End of ch.")

        player.reportOutsideResume() // Play on the media card
        runCurrent()
        reportStarted()

        assertEquals("c2.xhtml", engine!!.chapterHref, "Play from the media card did nothing")
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `round 6 finding 1 - the closed reader's book end - Previous reads the last sentence again and Next stays`() = runTest {
        page.goToChapter("c4.xhtml")
        val controller = open()
        listen(controller)
        controller.close()
        runCurrent()
        repeat(8) {
            player.finishCurrentItem() // c4, the book's last chapter, ends
            runCurrent()
        }
        advanceTimeBy(2_000)
        runCurrent()

        engine!!.skipToNextSentence() // Next from the media card
        runCurrent()
        assertEquals(null, engine!!.currentSentence.value, "Next moved past the book's end")

        engine!!.skipToPreviousSentence() // Previous from the media card
        runCurrent()
        reportStarted()
        assertEquals("c4-7", engine!!.currentSentence.value?.elementId, "Previous at the closed reader's book end did nothing")
        stopReading()
    }

    @Test
    fun `round 6 finding 2 - End of ch then a stop with the reader open - closed then Play starts nothing`() = runTest {
        val controller = open()
        listen(controller)
        endChapterOneWithEndOfCh(controller)
        engine!!.stop() // a stop that does not go through the controller
        runCurrent()
        assertNothingStartsAfterCloseAndPlay(controller)
    }

    @Test
    fun `round 6 finding 2 - End of ch then the book deleted with the reader open - closed then Play starts nothing`() = runTest {
        val controller = open()
        listen(controller)
        endChapterOneWithEndOfCh(controller)
        leftLibrary.emit(Unit)
        runCurrent()
        assertNothingStartsAfterCloseAndPlay(controller)
    }

    @Test
    fun `round 6 finding 2 - End of ch then read aloud turned off - closed then Play starts nothing`() = runTest {
        val controller = open()
        listen(controller)
        endChapterOneWithEndOfCh(controller)
        controller.disableSentencePlayback()
        runCurrent()
        assertNothingStartsAfterCloseAndPlay(controller)
    }

    @Test
    fun `round 6 finding 2 - End of ch then another chapter picked - closed then Play reads the picked chapter`() = runTest {
        val controller = open()
        listen(controller)
        endChapterOneWithEndOfCh(controller)
        controller.onDeliberateJump() // a Contents pick while paused
        page.goToChapter("c3.xhtml")
        runCurrent()
        controller.close()
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()

        player.reportOutsideResume() // Play on the media card
        runCurrent()
        reportStarted()

        assertEquals("c3.xhtml", engine!!.chapterHref, "Play read another chapter than the one picked")
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `round 6 finding 3 - a Stop in the closed reader's End of ch wait ends the keeper`() = runTest {
        val controller = open()
        listen(controller)
        controller.keepSleepTimerAfterClose(KeptSleepTimer(atChapterEnd = true))
        controller.close()
        runCurrent()
        repeat(3) {
            player.finishCurrentItem() // c1 ends: the keeper waits for Play
            runCurrent()
        }
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(ReadAloudController.isKeepingAfterClose())

        engine!!.stop() // Stop from the notification
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(ReadAloudController.isKeepingAfterClose(), "the keeper still waits after a Stop")

        player.reportOutsideResume()
        runCurrent()
        reportStarted()
        assertEquals(null, engine!!.currentSentence.value, "Play after a Stop started reading")
    }

    @Test
    fun `round 7 finding 1a - End of ch then other audio takes the player - closed then no keeper waits`() = runTest {
        val controller = open()
        listen(controller)
        endChapterOneWithEndOfCh(controller)
        player.reportExternalItem() // an audiobook takes the shared player
        runCurrent()
        controller.close()
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertFalse(ReadAloudController.isKeepingAfterClose(), "a keeper waits after other audio took the player")
    }

    @Test
    fun `round 7 finding 1a - End of ch then the player goes away - closed then no keeper waits`() = runTest {
        val controller = open()
        listen(controller)
        endChapterOneWithEndOfCh(controller)
        player.reportPlayerGone() // the media service went away
        runCurrent()
        controller.close()
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertFalse(ReadAloudController.isKeepingAfterClose(), "a keeper waits after the player went away")
    }

    @Test
    fun `round 7 finding 1b - a hold with no player answers false`() = runTest {
        val hold = engine().holdForPlay()
        assertEquals(false, hold.takeIf { it.isCompleted }?.getCompleted(), "a hold with no player waits for a Play nothing can send")
    }

    @Test
    fun `round 7 finding 2 - Previous at the closed reader's book end - the replay ends with no chapter gap`() = runTest {
        page.goToChapter("c4.xhtml")
        val controller = open()
        listen(controller)
        controller.close()
        runCurrent()
        repeat(8) {
            player.finishCurrentItem() // c4, the book's last chapter, ends
            runCurrent()
        }
        advanceTimeBy(2_000)
        runCurrent()
        engine!!.skipToPreviousSentence() // Previous from the media card
        runCurrent()
        reportStarted()
        assertEquals("c4-7", engine!!.currentSentence.value?.elementId)

        player.finishCurrentItem() // the replayed last sentence ends
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(engine!!.isBetweenChapters, "the replay at the book's end left a chapter gap open")
    }

    // ---- QA-BUG-0724: Play after a pause resumes where the voice stopped; only a deliberate jump moves the start.

    /** The reader swipes to [href]: a touch on the page, then the page report. */
    private fun TestScope.swipeTo(href: String) {
        page.pageTouches.tryEmit(Unit)
        runCurrent()
        page.goToChapter(href)
        runCurrent()
        advanceTimeBy(2_000) // the touch is over: what the reader does next is not read as part of this swipe
        runCurrent()
    }

    private fun TestScope.pausedInChapterOne(): ReadAloudController {
        val controller = open()
        listen(controller)
        controller.pause()
        runCurrent()
        return controller
    }

    private fun TestScope.playAfterPause(controller: ReadAloudController) {
        controller.togglePlayback()
        reportStarted()
        advanceTimeBy(1_000)
        runCurrent()
    }

    private fun assertReadingChapterOneSentenceZero() {
        assertEquals("c1.xhtml", engine!!.chapterHref, "the voice reads where it paused")
        assertEquals("c1-0", engine!!.currentSentence.value?.elementId)
        assertEquals("c1.xhtml", page.currentLocator.value.href, "the page went back to the voice")
    }

    @Test
    fun `0724 paused then swiped into the next chapter - Play resumes the paused sentence and the page goes back`() = runTest {
        val controller = pausedInChapterOne()
        swipeTo("c2.xhtml")
        assertEquals("c1.xhtml", engine!!.chapterHref, "the paused reading is kept while the page is in another chapter")
        assertEquals("c1-0", engine!!.currentSentence.value?.elementId)

        playAfterPause(controller)

        assertReadingChapterOneSentenceZero()
        val wentBack = controller.playWentBack.first()
        assertEquals("c2.xhtml", wentBack?.readerWas?.href, "the seam says where the reader had been")
        assertEquals("c1.xhtml", wentBack?.toHref)
        stopReading()
    }

    @Test
    fun `0724 notice - Play went back then the voice reads on - the notice is stale and clears`() = runTest {
        page.goToChapter("c4.xhtml") // the longest chapter: eight sentences
        val controller = open()
        listen(controller)
        controller.pause()
        runCurrent()
        swipeTo("c2.xhtml")
        playAfterPause(controller)
        assertEquals("c2.xhtml", controller.playWentBack.first()?.readerWas?.href, "the resumed sentence keeps the notice")

        player.finishCurrentItem() // the resumed sentence ends: the page it is on is still the one Play went back to
        runCurrent()
        assertEquals("c2.xhtml", controller.playWentBack.first()?.readerWas?.href, "one sentence on, the notice stays")
        noticeClock += kotlin.time.Duration.parse("10s") // the notice has been up its minimum time
        repeat(PLAY_BACK_STALE_AFTER_SENTENCES) {
            player.finishCurrentItem()
            runCurrent()
        }

        assertNull(controller.playWentBack.first(), "the voice went past the resumed page: its place is old")
        stopReading()
    }

    @Test
    fun `0724 paused then swiped through many chapters - Play still resumes the paused sentence`() = runTest {
        val controller = pausedInChapterOne()
        swipeTo("c2.xhtml")
        swipeTo("c3.xhtml")
        swipeTo("c4.xhtml")

        playAfterPause(controller)

        assertReadingChapterOneSentenceZero()
        assertEquals("c4.xhtml", controller.playWentBack.first()?.readerWas?.href)
        stopReading()
    }

    @Test
    fun `0724 paused and the page never moved - Play resumes and nothing went back`() = runTest {
        val controller = pausedInChapterOne()

        playAfterPause(controller)

        assertReadingChapterOneSentenceZero()
        assertNull(controller.playWentBack.first())
        stopReading()
    }

    @Test
    fun `0724 paused then a Contents pick - Play reads the picked chapter`() = runTest {
        val controller = pausedInChapterOne()

        controller.onUserNavigation()
        controller.onDeliberateJump() // the Contents pick
        page.goToChapter("c3.xhtml")
        runCurrent()
        playAfterPause(controller)

        assertEquals("c3.xhtml", engine!!.chapterHref)
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId)
        assertEquals("c3.xhtml", page.currentLocator.value.href)
        assertNull(controller.playWentBack.first())
        stopReading()
    }

    @Test
    fun `0724 paused then a search result in the same chapter - Play reads from the page and not the paused sentence`() = runTest {
        val controller = pausedInChapterOne()

        controller.onDeliberateJump()
        page.showPage(2)
        page.visibleIds = setOf("c1-2")
        runCurrent()
        playAfterPause(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId, "the search result's sentence, not c1-0")
        stopReading()
    }

    @Test
    fun `0724 paused then a Contents pick then swipes - Play goes back to the picked chapter`() = runTest {
        val controller = pausedInChapterOne()

        controller.onDeliberateJump()
        page.goToChapter("c3.xhtml")
        runCurrent()
        swipeTo("c4.xhtml")
        playAfterPause(controller)

        assertEquals("c3.xhtml", engine!!.chapterHref, "the start stays at the jump")
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId)
        assertEquals("c3.xhtml", page.currentLocator.value.href)
        assertEquals("c4.xhtml", controller.playWentBack.first()?.readerWas?.href)
        stopReading()
    }

    /** The view model reports a jump twice: navigateKeepingAudio, then goToChapter's beginNavigation inside it. */
    private fun ReadAloudController.reportJumpTwice() {
        onUserNavigation()
        onDeliberateJump()
        onUserNavigation()
        onDeliberateJump()
    }

    @Test
    fun `0724 a Contents pick reported twice - Play reads the landing and not the page before it`() = runTest {
        val controller = pausedInChapterOne()

        controller.reportJumpTwice()
        page.goToChapter("c3.xhtml")
        runCurrent()
        playAfterPause(controller)

        assertEquals("c3.xhtml", engine!!.chapterHref, "the landing, not the chapter the page was on")
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `0724 a jump that lands on the same page then a swipe - Play goes back to the jump`() = runTest {
        val controller = pausedInChapterOne()

        controller.reportJumpTwice() // the landing reports nothing new
        runCurrent()
        swipeTo("c4.xhtml")
        playAfterPause(controller)

        assertEquals("c1.xhtml", engine!!.chapterHref)
        assertEquals("c1.xhtml", page.currentLocator.value.href)
        stopReading()
    }

    @Test
    fun `0724 a jump then Play then a page move with no touch then a pause - Play resumes the paused sentence`() = runTest {
        val controller = pausedInChapterOne()
        controller.onDeliberateJump()
        page.goToChapter("c3.xhtml")
        runCurrent()
        playAfterPause(controller) // reads from the landing, c3
        controller.pause()
        runCurrent()

        page.goToChapter("c4.xhtml") // a rotation, a font change or the voice's own page: no touch, no jump
        runCurrent()
        playAfterPause(controller)

        assertEquals("c3.xhtml", engine!!.chapterHref, "the pause was in c3")
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId)
        assertEquals("c3.xhtml", page.currentLocator.value.href)
        stopReading()
    }

    @Test
    fun `0724 a progress slider drag while paused - every tick is a jump and Play reads where it ended`() = runTest {
        val controller = pausedInChapterOne()

        for (href in listOf("c2.xhtml", "c3.xhtml", "c4.xhtml")) {
            controller.reportJumpTwice() // each tick of the drag goes through beginNavigation
            page.goToChapter(href)
            runCurrent()
        }
        playAfterPause(controller)

        assertEquals("c4.xhtml", engine!!.chapterHref, "the last place the slider rested on")
        assertEquals("c4.xhtml", page.currentLocator.value.href)
        stopReading()
    }

    @Test
    fun `0724 notice - a manual Stop clears the notice`() = runTest {
        val controller = pausedInChapterOne()
        swipeTo("c2.xhtml")
        playAfterPause(controller)
        assertEquals("c2.xhtml", controller.playWentBack.first()?.readerWas?.href)

        controller.stop()
        runCurrent()

        assertNull(controller.playWentBack.first(), "a Stop ends the reading the notice was about")
    }

    @Test
    fun `0724 a stop keeps today's behaviour - Play reads the page shown`() = runTest {
        val controller = open()
        listen(controller)
        controller.stop()
        runCurrent()

        swipeTo("c2.xhtml")
        controller.togglePlayback()
        reportStarted()

        assertEquals("c2.xhtml", engine!!.chapterHref)
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
        assertNull(controller.playWentBack.first())
        stopReading()
    }

    @Test
    fun `0724 End of ch then swiped on - Play reads the next chapter the voice waited for`() = runTest {
        val controller = open()
        listen(controller)
        endChapterOneWithEndOfCh(controller)

        swipeTo("c3.xhtml")
        controller.togglePlayback()
        reportStarted()

        assertEquals("c2.xhtml", engine!!.chapterHref, "the chapter after the one that ended, not the page's")
        assertEquals("c2-0", engine!!.currentSentence.value?.elementId)
        assertEquals("c2.xhtml", page.currentLocator.value.href)
        stopReading()
    }

    // ---- QA-BUG-0724 round 3

    @Test
    fun `0724 paused then swiped away then a sentence tap - the voice starts at that sentence and a later Play resumes it`() = runTest {
        val controller = pausedInChapterOne()
        swipeTo("c2.xhtml")

        controller.playFromSentence("c2-1", "c2.xhtml") // double tap on a sentence of the page shown
        reportStarted()
        assertEquals("c2-1", engine!!.currentSentence.value?.elementId, "the tapped sentence, not the paused c1-0")
        controller.pause()
        runCurrent()
        swipeTo("c3.xhtml")
        playAfterPause(controller)

        assertEquals("c2.xhtml", engine!!.chapterHref, "a later Play does not go back to the old paused sentence")
        assertEquals("c2-1", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    @Test
    fun `0724 paused then Read from here in the paused chapter - starts there and a later Play does not return to c1-0`() = runTest {
        val controller = pausedInChapterOne()

        controller.playFromSentence("c1-2", "c1.xhtml") // "Read from here" on the sentence that is on the page
        reportStarted()
        assertEquals("c1-2", engine!!.currentSentence.value?.elementId)
        controller.pause()
        runCurrent()
        swipeTo("c2.xhtml")
        playAfterPause(controller)

        assertEquals("c1-2", engine!!.currentSentence.value?.elementId)
        assertEquals("c1.xhtml", page.currentLocator.value.href)
        stopReading()
    }

    @Test
    fun `0724 a tap on the page then within a second a bookmark pick - Play reads the bookmark and not the page before`() = runTest {
        val controller = pausedInChapterOne()

        page.pageTouches.tryEmit(Unit) // a tap on the page to show the controls
        runCurrent()
        advanceTimeBy(300)
        controller.reportJumpTwice() // the bookmark pick
        page.goToChapter("c3.xhtml")
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        swipeTo("c4.xhtml")
        playAfterPause(controller)

        assertEquals("c3.xhtml", engine!!.chapterHref, "the jump made after the touch wins")
        assertEquals("c3-0", engine!!.currentSentence.value?.elementId)
        stopReading()
    }

    /** c1 reads to its end with "End of ch." set: the screen's own hand-over (ReaderSyncCoordinator) pauses there. */
    private fun TestScope.endChapterOneWithEndOfCh(controller: ReadAloudController) {
        val coordinator = ReaderSyncCoordinator(page).apply { pauseAtChapterEnd = { true } }
        coordinator.startNarration(backgroundScope, controller)
        repeat(3) {
            player.finishCurrentItem() // c1's sentences end
            runCurrent()
        }
        advanceTimeBy(1_000)
        runCurrent()
        coordinator.close()
    }

    private fun TestScope.assertNothingStartsAfterCloseAndPlay(controller: ReadAloudController) {
        controller.close()
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        player.reportOutsideResume() // Play on the media card
        runCurrent()
        reportStarted()
        assertEquals(null, engine!!.currentSentence.value, "Play after the End of ch. pause was ended started reading")
        stopReading()
    }

    @Test
    fun `finding 8 - End of ch with the reader closed pauses after the chapter's last sentence`() = runTest {
        val controller = open()
        listen(controller)
        controller.keepSleepTimerAfterClose(KeptSleepTimer(atChapterEnd = true))
        controller.close()
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        assertEquals("c1-1", engine!!.currentSentence.value?.elementId, "paused before the chapter's end")

        player.finishCurrentItem()
        runCurrent()
        player.finishCurrentItem() // c1's last sentence
        runCurrent()
        reportStarted()
        advanceTimeBy(2_000)
        runCurrent()

        assertEquals(null, engine!!.currentSentence.value?.elementId, "the next chapter started")
        // It waits for Play from the media card, which reads the next chapter (round 4, finding 7).
        assertTrue(ReadAloudController.isKeepingAfterClose())
        assertEquals(ReadAloudSentencePlace("c2.xhtml", null, closed = true), storedPlace?.copy(savedAtMs = 0, sessionId = null))
        stopReading()
    }

    @Test
    fun `finding 8 - a reopen takes back End of ch from the closed reading`() = runTest {
        val first = open()
        listen(first)
        first.keepSleepTimerAfterClose(KeptSleepTimer(atChapterEnd = true))
        first.close()
        runCurrent()

        val reopened = open()

        assertEquals(KeptSleepTimer(atChapterEnd = true), reopened.sleepTimerKeptWhileClosed())
        stopReading()
    }

    // ---- fixture ----

    private fun TestScope.stopReading() {
        engine?.stop()
        advanceTimeBy(2_000) // a keeper ends after its grace
        runCurrent()
    }

    private fun TestScope.engine(): TtsReadAloudEngine = engine ?: TtsReadAloudEngine(
        synthesizer = FakeTtsSynthesizer(),
        audioGenerator = engineSource,
        mediaSession = FakeReadAloudMediaSession(),
        playerProvider = FakeTtsEnginePlayerProvider(player),
        mainContext = UnconfinedTestDispatcher(testScheduler),
    ).also { created -> engine = created }

    private val noticeClock = kotlin.time.TestTimeSource()

    private fun TestScope.open(bookUuid: String = "book-1"): ReadAloudController {
        val controller = object : ReadAloudController(
            analytics = PlaceNoAnalytics,
            book = ReadAloudBook(
                bookUuid = bookUuid,
                serverId = "local",
                bookType = BookType.EBOOK,
                title = { "A book" },
                cover = { null },
                savedSentencePlace = {
                    val place = storedPlace // as a file read: what was stored when it began, not when it ends
                    placeReadGate?.await()
                    place
                },
                saveSentencePlace = { place -> storedPlace = place },
                otherDeviceReadAtMs = {
                    otherDeviceGate?.await()
                    otherDeviceReadAt
                },
                clearSentencePlace = { storedPlace = null },
                leftLibrary = leftLibrary,
            ),
            bookController = page,
            engine = engine(),
            synthesizer = FakeTtsSynthesizer(),
            voicePacks = object : VoicePackSource {
                override suspend fun refreshManifestIfStale() = Unit
            },
            platform = object : ReadAloudPlatform {
                override val keepsManuallyPausedPageOnReopen = true
                override suspend fun ensureNotificationPermission() = true
                override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) = Unit
                override fun isPowerSaveMode() = false
            },
            preparationStateHolder = TtsVoicePreparationStateHolder(),
            previewPlayer = PlaceNoPreview,
            wordAudioSource = object : WordAudioSource {
                override suspend fun synthesize(text: String, voiceId: String, rate: Float): WordAudioClip? = null
            },
            wordPlayer = object : WordPlayer {
                override suspend fun play(clip: WordAudioClip, speed: Float) = Unit
                override fun stop() = Unit
            },
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = object : com.retro99.reader.ui.tts.SupertonicTermsStore {
                override fun hasAcceptedCurrentTerms() = true
                override fun acceptCurrentTerms() = Unit
            },
            getReaderSettingsUseCase = GetReaderSettingsUseCase(PlaceSettingsRepository()),
        ) {
            override fun closedReaderChapterText(): ChapterTextSource = page.text
            override suspend fun beforeChapterPlays(chapterHref: String?) {
                startGate?.await()
            }
            override val playBackTimeSource get() = noticeClock
        }
        controllers += controller
        runCurrent()
        return controller
    }

    private fun TestScope.listen(controller: ReadAloudController) {
        backgroundScope.launch { controller.enableSentencePlayback() }
        runCurrent()
        controller.togglePlayback()
        runCurrent()
        reportStarted()
    }

    private fun TestScope.reportStarted() {
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
    }
}

internal data class Highlight(val id: String, val goTo: Boolean, val turn: Boolean)

internal class PlaceFakeBook : BookController {
    private val chapters = mapOf("c1.xhtml" to 3, "c2.xhtml" to 2, "c3.xhtml" to 2, "c4.xhtml" to 8)
    val highlights = mutableListOf<Highlight>()
    val wentTo = mutableListOf<LocatorState>()
    var turns = 0
    var loadsChapters = true

    /** The sentences on the page shown; null: every one. */
    var visibleIds: Set<String>? = null

    /**
     * Paged (round 3): sentence cN-k is on page k of its chapter and this is the page shown;
     * null keeps [visibleIds]. A move to a locator that names a progression goes to that
     * progression's page whatever its fragment says (iPhone's goToPosition; a stale page).
     */
    var shownPage: Int? = null

    fun showPage(number: Int) {
        shownPage = number
        currentLocator.value = currentLocator.value.copy(progression = number / 10.0)
    }

    private fun pageOf(elementId: String) = elementId.substringAfterLast('-').toIntOrNull()
    private fun onShownPage(elementId: String) =
        elementId.substringBefore('-') == currentLocator.value.href.substringBefore('.') && pageOf(elementId) == shownPage
    private fun LocatorState.page(): Int? = progression?.let { kotlin.math.round(it * 10).toInt() }

    override val hasMediaOverlays = false
    override val currentLocator = MutableStateFlow(locator("c1.xhtml"))
    /** As Android's: the first navigator emits one too, which a reader opened later gets replayed. */
    override val pageReloads = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1).apply { tryEmit(Unit) }
    override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = MutableSharedFlow()
    override val pageTouches = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val manualPageSwipes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** RA-23: the chapters' first sentence is long and read in two parts, which share its element. */
    var firstSentenceInParts = false

    /** Every locator highlighted, in order. */
    val highlightedLocators = mutableListOf<LocatorState>()

    /** Chapters with no text (an image-only page): Play walks past them. */
    var emptyHrefs: Set<String> = emptySet()

    fun sentencesOf(href: String): List<TtsSentence> {
        if (href in emptyHrefs) return emptyList()
        val id = href.substringBefore('.')
        val whole = (0 until (chapters[href] ?: 0)).map { index -> "$id-$index" to "Sentence $id-$index." }
        val parts = if (firstSentenceInParts && whole.isNotEmpty()) {
            listOf("$id-0" to "The first part of a long sentence,", "$id-0" to "and its second part.") + whole.drop(1)
        } else {
            whole
        }
        return parts.mapIndexed { index, (elementId, text) -> TtsSentence(index = index, elementId = elementId, text = text, rawText = text) }
    }

    /** Chapters whose document has no sentence marks, tap listener or highlight: built again, or shown and never marked. */
    val unmarked = mutableSetOf<String>()
    val tapListening = mutableSetOf<String>()

    /** The sentence the page really shows highlighted: a highlight drawn on a document without marks shows nothing. */
    var litSentence: String? = null

    /** The page's document is built again under the same chapter (scroll mode switched, the chapter loaded again). */
    fun rebuildDocument() {
        val href = currentLocator.value.href
        unmarked += href
        tapListening -= href
        litSentence = null
        currentLocator.value = currentLocator.value.copy(progression = 0.25)
    }

    /** Rotation, a font reload: a new document at the very same locator, which the locator flow never repeats. */
    fun rebuildAtSamePlace() {
        val href = currentLocator.value.href
        unmarked += href
        tapListening -= href
        litSentence = null
        pageReloads.tryEmit(Unit)
    }

    /** Chapter extractions run on the page, and whether the page's scripts answer at all. */
    var extractions = 0
    var answersUnknown = false

    /** The page turn the last highlight armed, which a later highlight or a clear cancels (Android's pendingPageTurnJob). */
    var pendingTurn = false

    /** Another chapter shown by hand: a document nothing has marked yet. */
    fun showUnmarked(href: String) {
        unmarked += href
        currentLocator.value = locator(href)
    }

    private val pageUnmarked get() = currentLocator.value.href in unmarked

    override fun enableSentenceTapDetection() {
        tapListening += currentLocator.value.href
    }

    /** How often the highlight was taken off. */
    var clears = 0

    override suspend fun clearSentenceHighlight() {
        clears++
        litSentence = null
        pendingTurn = false
    }

    /** The reader turns a page: none of the voice's sentences is on it. */
    fun turnByHand() {
        visibleIds = emptySet()
        currentLocator.value = currentLocator.value.copy(progression = 0.5)
    }

    val text = object : ChapterTextSource {
        override fun chapterHrefs() = chapters.keys.toList()
        override suspend fun chapterSource(chapterHref: String): String? = null
        override suspend fun sentenceTexts(chapterHref: String) = sentencesOf(chapterHref).map { it.text }
        override suspend fun readAloudSentences(chapterHref: String): List<TtsSentence>? {
            textGate?.await()
            return sentencesOf(chapterHref)
        }
    }

    /** Holds a closed reader's chapter text read until completed. */
    var textGate: CompletableDeferred<Unit>? = null

    /** The next this many chapter extractions get no answer from the page (Android: no navigator, null, a parse error). */
    var failedExtractions = 0

    override suspend fun getChapterSentences(): List<TtsSentence> = getChapterSentencesOrNull().orEmpty()

    override suspend fun getChapterSentencesOrNull(): List<TtsSentence>? {
        extractions++
        if (failedExtractions > 0) {
            failedExtractions--
            return null
        }
        val found = sentencesOf(currentLocator.value.href)
        if (found.isNotEmpty()) unmarked -= currentLocator.value.href
        // The spans are in the page now; the answer is still on its way back.
        extractionGate?.await()
        return found
    }

    /** Holds an extraction's answer after its spans went into the page, until completed. */
    var extractionGate: CompletableDeferred<Unit>? = null
    override suspend fun readingOrderHrefs() = chapters.keys.toList()
    override suspend fun hasReadableContent() = true
    override fun goToChapter(href: String) {
        if (loadsChapters) currentLocator.value = locator(href)
    }

    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit

    /** Holds every highlight until completed (a busy phone's page script). */
    var highlightGate: CompletableDeferred<Unit>? = null

    override suspend fun highlightSentence(locator: LocatorState, sentenceDurationMs: Long, goToSentence: Boolean, turnWithVoice: Boolean) {
        highlightGate?.await()
        val id = locator.fragments?.firstOrNull().orEmpty()
        highlights += Highlight(id, goToSentence, turnWithVoice)
        highlightedLocators += locator
        pendingTurn = turnWithVoice
        litSentence = id.takeIf { locator.href !in unmarked }
        if (goToSentence) visibleIds = null
        if (goToSentence && shownPage != null) showPage(locator.page() ?: pageOf(id) ?: 0)
    }

    override fun goToNextPage() {
        turns++
    }

    override fun goToPreviousPage() = Unit
    override fun goToLocator(locator: LocatorState) {
        wentTo += locator
        if (shownPage != null) showPage(locator.page() ?: 0) else if (loadsChapters) currentLocator.value = locator
    }

    override fun setSettings(settings: ReaderSettingsUiModel) = Unit
    override fun goToPosition(position: PositionUiModel) = Unit
    /** The next this many questions to the page get no answer (a navigator not there yet). */
    var unknownProbes = 0

    override suspend fun sentenceMarks(): SentenceMarks = when {
        answersUnknown -> SentenceMarks.UNKNOWN
        unknownProbes > 0 -> { unknownProbes--; SentenceMarks.UNKNOWN }
        pageUnmarked -> SentenceMarks.MISSING
        else -> SentenceMarks.PRESENT
    }

    override suspend fun checkSentenceVisibility(elementId: String) =
        if (answersUnknown) SentenceVisibilityResult.UNKNOWN else if (pageUnmarked) SentenceVisibilityResult.UNKNOWN else if (if (shownPage != null) onShownPage(elementId) else visibleIds?.contains(elementId) != false) {
            SentenceVisibilityResult.FULLY_VISIBLE
        } else {
            SentenceVisibilityResult(visibleFraction = 0.0, needsPageTurn = false)
        }

    override suspend fun getChapterPageInfo(): ChapterInfo? = null
    /** Holds the answer to "which sentence is on the page" until completed (a page that is slow to answer). */
    var visibleGate: CompletableDeferred<Unit>? = null

    override suspend fun getVisibleSentenceId(): String? {
        visibleGate?.await()
        return visibleSentenceId()
    }

    private fun visibleSentenceId(): String? =
        if (answersUnknown || pageUnmarked) null else if (shownPage != null) sentencesOf(currentLocator.value.href).firstOrNull { onShownPage(it.elementId.orEmpty()) }?.elementId else visibleIds?.firstOrNull()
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

private object PlaceNoAnalytics : Analytics {
    @Deprecated("", level = DeprecationLevel.ERROR)
    override fun logException(throwable: Throwable, message: String?) = Unit
    override fun logEvent(event: AnalyticsEvent) = Unit
    override fun setUserId(userId: String?) = Unit
}

private object PlaceNoPreview : TtsPreviewPlayback {
    override val state = MutableStateFlow(TtsPreviewState.IDLE)
    override suspend fun play(chunks: List<String>, voiceId: String?, rate: Float, pitch: Float) = false
    override fun stop() = Unit
    override fun close() = Unit
}

private class PlaceSettingsRepository : ReaderSettingsRepository {
    override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> =
        error("not used")

    override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = flowOf(ReaderSettingsDomainModel(ttsVoiceId = "en-us"))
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

/**
 * Android's Dispatchers.Main.immediate in a test: work posted from elsewhere is queued, and once
 * on "main" a resumption runs at once, inside the call that caused it (finding 3).
 */
private class ImmediateMain(private val queue: CoroutineDispatcher) : CoroutineDispatcher() {
    private var onMain = false
    override fun isDispatchNeeded(context: CoroutineContext) = !onMain
    override fun dispatch(context: CoroutineContext, block: Runnable) = queue.dispatch(context, Runnable {
        onMain = true
        try {
            block.run()
        } finally {
            onMain = false
        }
    })
}
