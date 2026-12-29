package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.AudioLocatorState
import com.retro99.reader.ui.model.AudioPlaybackState
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PlaybackState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.navigator.AudioController
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.NarrationController
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.SentenceVisibilityResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSyncCoordinatorTest {

    @Test
    fun `a narration double tap on an app voice span plays the overlay sentence the reader names`() = runTest {
        // The 2026-12-10 user report: after Listen on a selection every double tap sent parrot-sentence-N
        // and recorded narration restarted the chapter.
        val bookController = FakeBookController()
        val audio = FakePageAudioController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.narrationSentence = { fragmentId, href ->
            if (fragmentId == "parrot-sentence-8" && href == "chapter011.xhtml") "mo-7-4-2" else fragmentId
        }
        classUnderTest.startNarration(backgroundScope, audio)
        runCurrent()

        bookController.emitDoubleTap(SentenceDoubleTapEvent(fragmentId = "parrot-sentence-8", chapterHref = "chapter011.xhtml"))
        runCurrent()

        assertEquals(listOf("mo-7-4-2"), audio.playedFragments)
        classUnderTest.close()
    }

    @Test
    fun `a narration double tap switches the reader into listening`() = runTest {
        // Owner, 2026-12-10: a double tap starts the recorded narration but the reader stayed out of listening.
        val bookController = FakeBookController()
        val audio = FakePageAudioController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        var entered = 0
        classUnderTest.onNarrationDoubleTap = { entered++ }
        classUnderTest.startNarration(backgroundScope, audio)
        runCurrent()

        bookController.emitDoubleTap(SentenceDoubleTapEvent(fragmentId = "mo-7-4-2", chapterHref = "chapter011.xhtml"))
        runCurrent()

        assertEquals(1, entered)
        assertEquals(listOf("mo-7-4-2"), audio.playedFragments)
        classUnderTest.close()
    }

    @Test
    fun `double tap starts active narration from tapped sentence`() = runTest {
        // Given
        val bookController = FakeBookController()
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()

        // When
        bookController.emitDoubleTap(
            SentenceDoubleTapEvent(
                fragmentId = "sentence-2",
                chapterHref = "chapter-1.xhtml",
            ),
        )
        runCurrent()

        // Then
        assertEquals("sentence-2", narrationController.playedFragmentId)
        assertEquals("chapter-1.xhtml", narrationController.playedChapterHref)
        classUnderTest.close()
    }

    @Test
    fun `a manual page turn keeps recorded narration from pulling the page back`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()
        assertEquals(listOf("s1"), book.followedSentences)

        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.land("chapter-2.xhtml")
        runCurrent()
        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()

        assertEquals(listOf("s1"), book.followedSentences, "recorded narration pulled the manually chosen page back")
        assertTrue(coordinator.recordedAway.value)

        book.followMovesPage = true
        coordinator.backToRecordedNarration()
        runCurrent()

        assertEquals(listOf("s1", "s2"), book.followedSentences)
        assertFalse(coordinator.recordedAway.value)
        assertEquals(emptyList(), audio.transportCalls)
        coordinator.close()
    }

    @Test
    fun `resuming held narration leaves the reading page until an explicit return`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()
        audio.isPlaying.value = false
        book.land("chapter-2.xhtml")
        runCurrent()

        coordinator.holdRecordedAway()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()

        assertEquals("chapter-2.xhtml", book.currentLocator.value.href)
        assertEquals(listOf("s1"), book.followedSentences)
        assertTrue(coordinator.recordedAway.value)

        book.followMovesPage = true
        audio.isPlaying.value = false
        runCurrent()
        coordinator.backToRecordedNarration(allowPaused = true)
        runCurrent()

        assertEquals("chapter-1.xhtml", book.currentLocator.value.href)
        assertEquals(listOf("s1", "s2"), book.followedSentences)
        assertTrue(audio.transportCalls.isEmpty())
        coordinator.close()
    }

    @Test
    fun `recorded chapter handover leaves the manual page where the reader put it`() = runTest {
        val book = FakeBookController(readingOrder = listOf("chapter-1.xhtml", "chapter-2.xhtml", "chapter-3.xhtml"))
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "chapter-one")
        runCurrent()

        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.land("chapter-3.xhtml")
        runCurrent()
        audio.chapterAudioCompleted.tryEmit("chapter-1.xhtml")
        runCurrent()

        assertEquals("chapter-3.xhtml", book.currentLocator.value.href)
        assertEquals(0, book.chapterNavigationCalls)
        assertEquals(listOf("play:chapter-2.xhtml"), audio.transportCalls)
        assertTrue(coordinator.recordedAway.value)
        coordinator.close()
    }

    @Test
    fun `chapter handover does not force a navigation while a manual turn is armed`() = runTest {
        val book = FakeBookController(readingOrder = listOf("chapter-1.xhtml", "chapter-2.xhtml", "chapter-3.xhtml"))
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "chapter-one")
        runCurrent()

        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        audio.chapterAudioCompleted.tryEmit("chapter-1.xhtml")
        runCurrent()
        book.land("chapter-3.xhtml")
        runCurrent()

        assertEquals(0, book.chapterNavigationCalls, "the natural handover must not race the reader's turn")
        assertEquals(listOf("play:chapter-2.xhtml"), audio.transportCalls)
        assertTrue(coordinator.recordedAway.value)
        coordinator.close()
    }

    @Test
    fun `a recorded return stays available until the sentence is actually visible`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.land("chapter-2.xhtml")
        runCurrent()

        coordinator.backToRecordedNarration()
        assertTrue(coordinator.recordedAway.value, "a return without a landing must remain available")
        coordinator.close()
    }

    @Test
    fun `clearing a recorded return cancels its pending navigation`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.land("chapter-2.xhtml")
        runCurrent()

        val held = CompletableDeferred<Unit>()
        book.followGate = held
        book.followMovesPage = true
        val pending = backgroundScope.launch { coordinator.backToRecordedNarration() }
        runCurrent()
        coordinator.clearRecordedAway()
        held.complete(Unit)
        runCurrent()

        assertTrue(pending.isCancelled)
        assertEquals("chapter-2.xhtml", book.currentLocator.value.href)
        assertEquals(emptyList(), audio.transportCalls)
        coordinator.close()
    }

    @Test
    fun `a qualified manual turn cancels a scheduled recorded split sentence turn`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        book.hasScheduledSentenceTurn = true
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()

        assertFalse(book.hasScheduledSentenceTurn, "a split sentence timer must not override a real reader turn")
        coordinator.close()
    }

    @Test
    fun `a recorded locator waiting on visibility is retired when the source changes`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController().apply { checks = false }
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        val oldCheck = CompletableDeferred<SentenceVisibilityResult>()
        book.visibilityGate = oldCheck
        book.currentLocator.value = book.currentLocator.value.copy(progression = 0.5)
        runCurrent()
        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()
        coordinator.startNarration(backgroundScope, FakeNarrationController())
        oldCheck.complete(SentenceVisibilityResult(0.0, false))
        runCurrent()

        assertEquals(listOf("s1"), book.followedSentences)
        assertFalse(coordinator.recordedAway.value)
        coordinator.close()
    }

    @Test
    fun `while the reader is away each new narration sentence is lit where it is without moving the page`() = runTest {
        // Owner's report and Parrot_A, 2026-12-10: sentences read while away were never drawn, so the page left
        // kept a stale highlight, and paging back to the narration lit nothing until the next sentence began.
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.land("chapter-2.xhtml")
        runCurrent()

        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()
        audio.narration("chapter-1.xhtml", "s3")
        runCurrent()

        assertTrue(coordinator.recordedAway.value)
        assertEquals(listOf("s1"), book.followedSentences, "the page was pulled back to the narration")
        assertEquals("chapter-2.xhtml", book.currentLocator.value.href)
        assertEquals(listOf("s2", "s3"), book.drawnSentences)
        coordinator.close()
    }

    @Test
    fun `a recorded resource on the facing page does not count as away`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        book.facingRecordedResource = "chapter-1.xhtml"
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.land("chapter-2.xhtml")
        runCurrent()
        book.followMovesPage = true
        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()

        assertFalse(coordinator.recordedAway.value)
        assertEquals("chapter-2.xhtml", book.currentLocator.value.href)
        assertEquals(listOf("s1"), book.followedSentences)
        assertEquals(listOf("s2"), book.drawnSentences)
        coordinator.close()
    }

    @Test
    fun `ordinary recorded follow uses the recorded-only navigation path`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        assertEquals(1, book.recordedFollowCalls)
        assertEquals(listOf("s1"), book.followedSentences)
        coordinator.close()
    }

    @Test
    fun `a fixed spread without exact resource proof keeps ordinary recorded following`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        book.facingRecordedResourceUnknown = true
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.land("chapter-2.xhtml")
        runCurrent()
        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()

        assertFalse(coordinator.recordedAway.value)
        assertEquals(listOf("s1", "s2"), book.followedSentences)
        coordinator.close()
    }

    @Test
    fun `a generic touch or unknown recorded visibility does not detach the page`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        book.pageTouches.tryEmit(Unit)
        book.land("chapter-2.xhtml")
        runCurrent()
        assertFalse(coordinator.recordedAway.value)

        book.land("chapter-1.xhtml")
        book.sentenceVisibility = SentenceVisibilityResult.UNKNOWN
        runCurrent()
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.currentLocator.value = book.currentLocator.value.copy(progression = .5)
        runCurrent()
        assertFalse(coordinator.recordedAway.value)
        coordinator.close()
    }

    @Test
    fun `a double tap's first narration sentence is shown even with paused narration kept from before`() = runTest {
        // Owner's POCO and Parrot_A, 2026-12-10: the first locator of a double tap came before the player said it was
        // playing, with the audio it had just loaded counted as retained, and was skipped; the page jumped a sentence later.
        val book = FakeBookController()
        val audio = FakePageAudioController().apply { retained = true }
        // The sentence is not on the page shown (on the POCO the new player bar had just covered it).
        book.sentenceVisibility = SentenceVisibilityResult(0.0, false)
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()

        book.emitDoubleTap(SentenceDoubleTapEvent(fragmentId = "mo-1-5-2", chapterHref = "chapter-1.xhtml"))
        runCurrent()
        audio.narration("chapter-1.xhtml", "mo-1-5-2")
        runCurrent()

        assertEquals(listOf("mo-1-5-2"), book.followedSentences)
        coordinator.close()
    }

    @Test
    fun `a reopened reader still keeps the page for retained narration nobody played`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController().apply { retained = true }
        // The sentence is not on the page shown (on the POCO the new player bar had just covered it).
        book.sentenceVisibility = SentenceVisibilityResult(0.0, false)
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()

        audio.narration("chapter-1.xhtml", "s9")
        runCurrent()

        assertEquals(emptyList(), book.followedSentences)
        coordinator.close()
    }

    @Test
    fun `an armed recorded turn holds the next audio highlight until the page reports`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        advanceTimeBy(2_500)
        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()
        assertEquals(listOf("s1"), book.followedSentences, "audio followed while the manual turn was still in flight")

        book.land("chapter-2.xhtml")
        runCurrent()
        assertTrue(coordinator.recordedAway.value)
        coordinator.close()
    }

    @Test
    fun `a no-op turn replays the still-current locator suppressed while the gesture settled`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()

        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()
        assertEquals(listOf("s1"), book.followedSentences)
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        advanceTimeBy(5_001)
        runCurrent()

        assertEquals(listOf("s1", "s2"), book.followedSentences)
        assertFalse(coordinator.recordedAway.value)
        coordinator.close()
    }

    @Test
    fun `new narration alone does not detach a manual page already known to show its anchor`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.currentLocator.value = book.currentLocator.value.copy(progression = 0.5)
        runCurrent()
        assertFalse(coordinator.recordedAway.value)

        book.sentenceVisibility = SentenceVisibilityResult(0.0, false)
        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()

        assertFalse(coordinator.recordedAway.value)
        assertEquals(listOf("s1", "s2"), book.followedSentences)
        coordinator.close()
    }

    @Test
    fun `a real recorded turn survives unknown geometry until the next audio locator`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController().apply { checks = false }
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.sentenceVisibility = SentenceVisibilityResult.UNKNOWN
        book.currentLocator.value = book.currentLocator.value.copy(progression = .5)
        runCurrent()
        assertFalse(coordinator.recordedAway.value, "unknown geometry is not proof a sentence is away")
        advanceTimeBy(6_000)

        audio.narration("chapter-1.xhtml", "s2")
        runCurrent()
        assertEquals(listOf("s1"), book.followedSentences, "unknown geometry must not undo the verified movement")

        // The same native scroll settles at a later locator without a second gesture.
        book.sentenceVisibility = SentenceVisibilityResult(0.0, false)
        book.currentLocator.value = book.currentLocator.value.copy(progression = .75)
        runCurrent()
        audio.narration("chapter-1.xhtml", "s3")
        runCurrent()
        assertTrue(coordinator.recordedAway.value, "the next known check should still honor the user's turn")
        assertEquals(listOf("s1"), book.followedSentences)
        coordinator.close()
    }

    @Test
    fun `a newer recorded turn supersedes an older held visibility check`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController().apply { checks = false }
        val coordinator = ReaderSyncCoordinator(book)
        coordinator.start(backgroundScope, audio)
        runCurrent()
        audio.isPlaying.value = true
        audio.narration("chapter-1.xhtml", "s1")
        runCurrent()

        val oldCheck = CompletableDeferred<SentenceVisibilityResult>()
        book.visibilityGate = oldCheck
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.currentLocator.value = book.currentLocator.value.copy(progression = .5)
        runCurrent()
        book.recordedPageTurnInputs.tryEmit(Unit)
        runCurrent()
        book.visibilityGate = null
        oldCheck.complete(SentenceVisibilityResult(0.0, false))
        runCurrent()
        assertFalse(coordinator.recordedAway.value, "the older page check cannot consume a newer turn")

        book.sentenceVisibility = SentenceVisibilityResult(0.0, false)
        book.currentLocator.value = book.currentLocator.value.copy(progression = .75)
        runCurrent()
        assertTrue(coordinator.recordedAway.value)
        coordinator.close()
    }

    @Test
    fun `chapter completion continues active narration in next chapter`() = runTest {
        // Given
        val bookController = FakeBookController()
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()

        // When
        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()

        // Then
        assertEquals(0, bookController.nextPageCalls)
        assertEquals(1, bookController.chapterNavigationCalls)
        assertEquals("chapter-2.xhtml", narrationController.startedChapterHref)
        assertEquals(1, narrationController.chapterStartCalls)
        classUnderTest.close()
    }

    @Test
    fun `RA-57 a page moved away from the voice stays at the hand-over and the voice goes on`() = runTest {
        val bookController = FakeBookController()
        val narrationController = FakeNarrationController().apply { keepsPage = true }
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()

        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()

        assertEquals(0, bookController.chapterNavigationCalls, "the page was turned to the voice's next chapter")
        assertEquals("chapter-2.xhtml", narrationController.startedChapterHref)
        classUnderTest.close()
    }

    /** RA-48 b): a next chapter whose page never arrives still reaches read aloud, which then reports it. */
    @Test
    fun `a next chapter whose page never arrives is handed to narration after a wait`() = runTest {
        val bookController = FakeBookController(landsOnChapter = false)
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()

        narrationController.emitChapterCompleted("chapter-1.xhtml")
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals("chapter-2.xhtml", narrationController.startedChapterHref, "the hand-over waited forever for the page")
        classUnderTest.close()
    }

    @Test
    fun `one-page completed chapter hands off to the next reading-order chapter`() = runTest {
        val bookController = FakeBookController(
            readingOrder = listOf("chapter-1.xhtml", "chapter-2.xhtml"),
            advanceOnNextPage = false,
        )
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()

        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()

        assertEquals("chapter-2.xhtml", narrationController.startedChapterHref)
        assertEquals(1, narrationController.chapterStartCalls)
        assertEquals(0, bookController.nextPageCalls)
        assertEquals(1, bookController.chapterNavigationCalls)
        classUnderTest.close()
    }

    @Test
    fun `last reading-order chapter takes the sleep timer without starting another chapter`() = runTest {
        val bookController = FakeBookController(readingOrder = listOf("chapter-1.xhtml"))
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        var timerTakes = 0
        classUnderTest.pauseAtChapterEnd = { ++timerTakes == 1 }
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()

        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()

        assertEquals(1, timerTakes)
        assertEquals(null, narrationController.startedChapterHref)
        assertEquals(0, narrationController.chapterStartCalls)
        assertEquals(0, bookController.chapterNavigationCalls)
        classUnderTest.close()
    }
    @Test
    fun `Previous pressed while the next chapter loads takes over the hand-off`() = runTest {
        // Kokoro's last sentence ended: the session is over and chapter 2's page is loading.
        val bookController = FakeBookController(
            readingOrder = listOf("chapter-1.xhtml", "chapter-2.xhtml"),
            landsOnChapter = false,
        )
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()
        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()

        // Nothing plays now, yet a jump is part of the listening session and restarts audio.
        val wasHandingOver = classUnderTest.cancelChapterHandover()
        val pause = ReaderViewState(bookType = BookType.READALOUD, bookUuid = "book", isListening = true, isPlaying = false, isSessionRunning = false)
        assertTrue(wasHandingOver)
        assertTrue(jumpRestartsAudio(pause, wasHandingOver))

        // The dropped hand-off never starts chapter 2 behind the reader's back.
        bookController.land("chapter-2.xhtml")
        runCurrent()
        assertEquals(0, narrationController.chapterStartCalls)
        assertFalse(classUnderTest.cancelChapterHandover())
        classUnderTest.close()
    }

    @Test
    fun `Previous after the whole book finished starts reading again`() = runTest {
        // RA-7: the last chapter's last sentence ended; there is no next chapter to hand to.
        val bookController = FakeBookController(readingOrder = listOf("chapter-1.xhtml", "chapter-2.xhtml"))
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()
        narrationController.emitChapterCompleted("chapter-2.xhtml")
        runCurrent()

        val finished = ReaderViewState(bookType = BookType.READALOUD, bookUuid = "book", isListening = true, isPlaying = false, isSessionRunning = false)
        val wasHandingOver = classUnderTest.cancelChapterHandover(isPrevious = true)
        assertTrue(jumpRestartsAudio(finished, wasHandingOver), "Previous after the book finished stays silent")
        // Only the first jump after the end counts as part of the finished session.
        assertFalse(classUnderTest.cancelChapterHandover(isPrevious = true))
        classUnderTest.close()
    }

    /** RA-7: only Previous reads again after the end; any other move forgets the end, silently. */
    @Test
    fun `after the book finished a Contents jump or a seek or a chapter change does not start reading`() = runTest {
        val bookController = FakeBookController(readingOrder = listOf("chapter-1.xhtml", "chapter-2.xhtml"))
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()
        val finishBook = {
            bookController.land("chapter-2.xhtml")
            narrationController.emitChapterCompleted("chapter-2.xhtml")
            runCurrent()
        }

        finishBook()
        assertFalse(classUnderTest.cancelChapterHandover(), "a Contents jump after the end started reading")
        assertFalse(classUnderTest.cancelChapterHandover(isPrevious = true), "the Contents jump did not clear the end")

        finishBook()
        classUnderTest.forgetBookFinished()
        assertFalse(classUnderTest.cancelChapterHandover(isPrevious = true), "a seek did not clear the end")

        finishBook()
        bookController.land("chapter-1.xhtml")
        runCurrent()
        assertFalse(classUnderTest.cancelChapterHandover(isPrevious = true), "a chapter change did not clear the end")

        finishBook()
        assertTrue(classUnderTest.cancelChapterHandover(isPrevious = true), "Previous after the end stays silent")
        classUnderTest.close()
    }

    @Test
    fun `a jump with no hand-off restarts audio only while the session is active`() {
        val gap = ReaderViewState(bookType = BookType.READALOUD, bookUuid = "book", isListening = true, isPlaying = false, isSessionRunning = true)
        val paused = ReaderViewState(bookType = BookType.READALOUD, bookUuid = "book", isListening = true, isPlaying = false, isSessionRunning = false)
        val starting = paused.copy(isNarrationStartPending = true)

        assertTrue(jumpRestartsAudio(gap, wasHandingOverChapter = false))
        assertTrue(jumpRestartsAudio(starting, wasHandingOverChapter = false))
        assertFalse(jumpRestartsAudio(paused, wasHandingOverChapter = false))
        assertFalse(jumpRestartsAudio(paused.copy(isListening = false), wasHandingOverChapter = true))
    }

    @Test
    fun `a finished hand-off is not taken over`() = runTest {
        val bookController = FakeBookController()
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()
        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()

        assertFalse(classUnderTest.cancelChapterHandover())
        assertEquals(1, narrationController.chapterStartCalls)
        classUnderTest.close()
    }

    // ---- round 3 (run readaloud-place-keeping-fix3) ----

    @Test
    fun `finding 4 - the book's end ends the hand-over`() = runTest {
        val bookController = FakeBookController(readingOrder = listOf("chapter-1.xhtml"))
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()

        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()

        assertEquals(1, narrationController.handOversEnded)
        classUnderTest.close()
    }

    @Test
    fun `finding 8 - End of ch stops at the chapter's end and shows the next chapter`() = runTest {
        val bookController = FakeBookController()
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.pauseAtChapterEnd = { true }
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()

        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()

        assertEquals(null, narrationController.startedChapterHref, "the next chapter started")
        assertEquals(1, bookController.chapterNavigationCalls)
        assertEquals(1, narrationController.handOversEnded)
        assertEquals("chapter-2.xhtml", narrationController.pausedBefore, "round 4: the place becomes the next chapter's start")
        classUnderTest.close()
    }

    // RA-57 round 2: a Contents pick waiting in the hand-over, wired to the coordinator as the reader wires it.
    @Test
    fun `a paused page change reports narration's sentence on it only in its own document`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val sync = ReaderSyncCoordinator(book)
        sync.start(backgroundScope, audio)
        runCurrent()

        audio.narration("chapter-1.xhtml", "s3")
        book.land("chapter-2.xhtml")
        runCurrent()
        book.land("chapter-1.xhtml")
        runCurrent()
        audio.checks = false
        book.land("chapter-2.xhtml")
        runCurrent()
        book.land("chapter-1.xhtml")
        runCurrent()

        assertEquals(listOf("chapter-2.xhtml" to false, "chapter-1.xhtml" to true, "chapter-2.xhtml" to false, "chapter-1.xhtml" to false), audio.pages.drop(1))
        sync.close()
    }

    @Test
    fun `a highlight shown without a page turn is reported only while a skip's page may still come`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val sync = ReaderSyncCoordinator(book)
        sync.start(backgroundScope, audio)
        runCurrent()

        audio.narration("chapter-1.xhtml", "s3")
        runCurrent()
        audio.pending = true
        audio.narration("chapter-1.xhtml", "s4")
        runCurrent()
        audio.narration("chapter-2.xhtml", "s4")
        runCurrent()

        assertEquals(1, audio.shownWithoutTurn)
        sync.close()
    }

    @Test
    fun `a rebuilt reader view tells narration and the first page load does not`() = runTest {
        val book = FakeBookController()
        val audio = FakePageAudioController()
        val sync = ReaderSyncCoordinator(book)
        book.pageReloads.tryEmit(Unit)
        sync.start(backgroundScope, audio)
        runCurrent()
        assertEquals(0, audio.reloads)

        book.pageReloads.tryEmit(Unit)
        runCurrent()

        assertEquals(1, audio.reloads)
        sync.close()
    }

    private class WaitingPick(scope: TestScope, coordinator: ReaderSyncCoordinator) {
        val state = MutableStateFlow(gapState)
        val moves = mutableListOf<String>()
        val pick = ContentsPick(
            scope = scope.backgroundScope,
            state = state,
            isHandingOverChapter = { coordinator.isHandingOverChapter },
            handOverTurningPage = { coordinator.isHandOverTurningPage },
            onUserNavigation = {},
            movePage = { href, _ -> moves += href },
            jump = { _, _ -> },
            followVoice = {},
            waitMs = 12_000L,
        )
    }

    @Test
    fun `RA-57 round 2 a - a swipe into the next chapter before the hand-over turns the page drops a waiting pick`() = runTest {
        val bookController = FakeBookController()
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        val picks = WaitingPick(this, classUnderTest)
        picks.pick.pageMoved("chapter-1.xhtml", 0.9)
        // The hand-over knows its chapter and has not turned the page yet.
        classUnderTest.pauseAtChapterEnd = {
            picks.pick.pick("chapter-5.xhtml", null)
            picks.pick.pageTouched()
            picks.pick.pageMoved("chapter-2.xhtml", 0.0) // the reader's swipe into the hand-over's chapter
            false
        }
        runCurrent()

        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()
        narrationController.voiceStarts()
        picks.state.value = readingState
        runCurrent()

        assertEquals(emptyList(), picks.moves, "the pick took the page away from the reader's swipe")
        classUnderTest.close()
    }

    @Test
    fun `RA-57 round 2 b - the hand-over's walk past a file with no text keeps a waiting pick`() = runTest {
        val bookController = FakeBookController(
            readingOrder = listOf("chapter-1.xhtml", "chapter-2.xhtml", "chapter-3.xhtml"),
            landsOnChapter = false,
        )
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        val picks = WaitingPick(this, classUnderTest)
        picks.pick.pageMoved("chapter-1.xhtml", 0.9)
        runCurrent()

        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent() // the hand-over turns the page; it is loading
        picks.pick.pageTouched() // the tap that opened the controls
        picks.pick.pick("chapter-5.xhtml", null)
        picks.pick.pageTouched() // a tap, not a swipe
        picks.pick.pageMoved("chapter-2.xhtml", 0.0) // the hand-over's goToChapter
        bookController.land("chapter-2.xhtml")
        runCurrent()
        picks.pick.pageMoved("chapter-3.xhtml", 0.0) // chapter 2 has no text: the page path walks on (RA-29)
        narrationController.voiceStarts()
        picks.state.value = readingState
        runCurrent()

        assertEquals(listOf("chapter-5.xhtml"), picks.moves, "the hand-over's own walk lost the pick")
        classUnderTest.close()
    }

    @Test
    fun `RA-57 round 2 c - after a completed hand-over a swipe into its old chapter drops a later waiting pick`() = runTest {
        val bookController = FakeBookController()
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()
        narrationController.emitChapterCompleted("chapter-1.xhtml")
        runCurrent()
        narrationController.voiceStarts()
        runCurrent()

        assertLaterSwipeDropsPick(WaitingPick(this, classUnderTest))
        classUnderTest.close()
    }

    @Test
    fun `RA-57 round 2 c - after a hand-over timed out a swipe into its old chapter drops a later waiting pick`() = runTest {
        val bookController = FakeBookController(landsOnChapter = false)
        val narrationController = FakeNarrationController()
        val classUnderTest = ReaderSyncCoordinator(bookController)
        classUnderTest.startNarration(backgroundScope, narrationController)
        runCurrent()
        narrationController.emitChapterCompleted("chapter-1.xhtml")
        advanceTimeBy(10_000)
        runCurrent()
        narrationController.chapterHandOverEnded() // read aloud could not load the chapter (RA-48 b)
        runCurrent()

        assertLaterSwipeDropsPick(WaitingPick(this, classUnderTest))
        classUnderTest.close()
    }

    private fun TestScope.assertLaterSwipeDropsPick(picks: WaitingPick) {
        picks.state.value = gapState.copy(isNarrationStartPending = true) // Play: a start under way
        picks.pick.pageMoved("chapter-1.xhtml", 0.9)
        picks.pick.pick("chapter-5.xhtml", null)
        picks.pick.pageTouched()
        picks.pick.pageMoved("chapter-2.xhtml", 0.0) // the reader's swipe into the old hand-over's chapter
        picks.state.value = readingState
        runCurrent()
        assertEquals(emptyList(), picks.moves, "a stale hand-over exempted the reader's swipe")
    }
}

private val readingState = ReaderViewState(
    bookType = BookType.EBOOK,
    bookUuid = "book",
    isListening = true,
    isPlaying = true,
    isSessionRunning = true,
    activeSource = ListenSource.DEVICE_VOICE,
)
private val gapState = readingState.copy(isPlaying = false, isSessionRunning = false)

private class FakeNarrationController : NarrationController {

    override val isPlaying: Flow<Boolean> = flowOf(false)
    override val isLoading: Flow<Boolean> = flowOf(false)
    override val chapterCompleted = MutableSharedFlow<String>(extraBufferCapacity = 1)

    var playedFragmentId: String? = null
        private set
    var playedChapterHref: String? = null
        private set
    var startedChapterHref: String? = null
        private set
    var chapterStartCalls: Int = 0
        private set
    var handOversEnded: Int = 0
        private set

    var keepsPage = false
    override val keepsPageAtHandOver: Boolean get() = keepsPage

    /** As the engine's gap (RA-47): from a chapter's end until the next chapter's first sentence or the hand-over's end. */
    val handingOver = MutableStateFlow(false)
    override val isInChapterHandOver: Flow<Boolean> = handingOver

    fun voiceStarts() {
        handingOver.value = false
    }

    override fun chapterHandOverEnded() {
        handOversEnded++
        handingOver.value = false
    }

    var pausedBefore: String? = null
        private set

    override fun pausedAtChapterEnd(nextChapterHref: String) {
        pausedBefore = nextChapterHref
        chapterHandOverEnded()
    }

    fun emitChapterCompleted(chapterHref: String) {
        handingOver.value = true
        chapterCompleted.tryEmit(chapterHref)
    }

    override fun togglePlayback() = Unit

    override fun pause() = Unit

    override fun resume() = Unit

    override fun setPlaybackSpeed(speed: Float) = Unit

    override fun skipForward() = Unit

    override fun skipBackward() = Unit

    override fun playFromSentence(fragmentId: String, chapterHref: String?) {
        playedFragmentId = fragmentId
        playedChapterHref = chapterHref
    }

    override fun playFromChapterStart(chapterHref: String) {
        startedChapterHref = chapterHref
        chapterStartCalls++
    }

    override fun close() = Unit
}

private class FakeBookController(
    private val readingOrder: List<String> = listOf("chapter-1.xhtml", "chapter-2.xhtml"),
    private val advanceOnNextPage: Boolean = true,
    /** False: the page is still loading, as the next chapter is just after a chapter ends. */
    private val landsOnChapter: Boolean = true,
) : BookController {

    override val hasMediaOverlays: Boolean = false
    override val currentLocator = MutableStateFlow(locator("chapter-1.xhtml"))
    override val pageReloads = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
    override val recordedPageTurnInputs = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val pageTouches = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    var sentenceVisibility = SentenceVisibilityResult.FULLY_VISIBLE
    var visibilityGate: CompletableDeferred<SentenceVisibilityResult>? = null
    val followedSentences = mutableListOf<String>()
    val drawnSentences = mutableListOf<String>()
    var followGate: CompletableDeferred<Unit>? = null
    var followMovesPage = false
    var recordedFollowCalls = 0
    var hasScheduledSentenceTurn = false
    var facingRecordedResource: String? = null
    var facingRecordedResourceUnknown = false

    override fun cancelScheduledSentencePageTurn() { hasScheduledSentenceTurn = false }
    override fun hasFacingRecordedResource(href: String): Boolean? =
        if (facingRecordedResourceUnknown) null else facingRecordedResource == href

    override val sentenceDoubleTapEvents = MutableSharedFlow<SentenceDoubleTapEvent>(
        extraBufferCapacity = 1,
    )

    var nextPageCalls: Int = 0
        private set
    var chapterNavigationCalls: Int = 0
        private set

    fun emitDoubleTap(event: SentenceDoubleTapEvent) {
        sentenceDoubleTapEvents.tryEmit(event)
    }

    override fun goToNextPage() {
        nextPageCalls++
        if (advanceOnNextPage) currentLocator.value = locator("chapter-2.xhtml")
    }

    override fun goToPreviousPage() = Unit

    override fun goToChapter(href: String) {
        chapterNavigationCalls++
        if (landsOnChapter) currentLocator.value = locator(href)
    }

    fun land(href: String) {
        currentLocator.value = locator(href)
    }

    override fun goToLocator(locator: LocatorState) = Unit

    override fun setSettings(settings: ReaderSettingsUiModel) = Unit

    override fun goToPosition(position: PositionUiModel) = Unit

    override suspend fun followRecordedSentence(locator: LocatorState, durationMs: Long) {
        recordedFollowCalls++
        applyHighlightWithPageTurn(locator, durationMs)
    }

    override suspend fun drawSentenceHighlight(locator: LocatorState) {
        locator.fragments?.firstOrNull()?.let(drawnSentences::add)
    }

    override suspend fun highlightSentence(
        locator: LocatorState,
        sentenceDurationMs: Long,
        goToSentence: Boolean,
        turnWithVoice: Boolean,
    ) {
        if (!goToSentence && !turnWithVoice) {
            locator.fragments?.firstOrNull()?.let(drawnSentences::add)
        } else {
            super.highlightSentence(locator, sentenceDurationMs, goToSentence, turnWithVoice)
        }
    }

    override suspend fun applyHighlightWithPageTurn(
        locator: LocatorState,
        sentenceDurationMs: Long,
    ) {
        locator.fragments?.firstOrNull()?.let(followedSentences::add)
        followGate?.await()
        if (followMovesPage) land(locator.href)
    }

    override suspend fun checkSentenceVisibility(elementId: String): SentenceVisibilityResult {
        return visibilityGate?.await() ?: sentenceVisibility
    }

    override suspend fun getChapterPageInfo() = null

    override suspend fun getVisibleSentenceId() = null

    override suspend fun readingOrderHrefs(): List<String> = readingOrder

    override fun close() = Unit

    private companion object {
        fun locator(href: String) = LocatorState(
            href = href,
            type = "application/xhtml+xml",
            title = null,
            progression = null,
            position = null,
            totalProgression = null,
            fragments = null,
        )
    }
}

private class FakePageAudioController : AudioController {
    val pages = mutableListOf<Pair<String, Boolean>>()
    val transportCalls = mutableListOf<String>()
    var shownWithoutTurn = 0
    var checks = true
    var pending = false
    override val currentAudioLocator = MutableStateFlow<AudioLocatorState?>(null)

    fun narration(href: String, sentence: String) {
        currentAudioLocator.value = AudioLocatorState(
            LocatorState(href, "application/xhtml+xml", null, null, null, null, listOf(sentence)),
            sentenceDurationMs = 1_000,
        )
    }

    override fun onBookLocationChanged(locator: LocatorState, visibleSentenceId: String?, narrationOnPage: Boolean) {
        pages += locator.href to narrationOnPage
    }

    override fun onNarrationShownWithoutTurn() {
        shownWithoutTurn++
    }

    var reloads = 0
    override fun onPageReload() {
        reloads++
    }

    override fun ownMovePending() = pending
    override fun wantsPageCheck() = checks
    var retained = false
    override fun hasRetainedPlayback() = retained

    override val audioPlaybackState: Flow<AudioPlaybackState> = flowOf()
    override val isPlaying = MutableStateFlow(false)
    override val isLoading: Flow<Boolean> = flowOf(false)
    override val playbackState: Flow<PlaybackState> = flowOf()
    override val showPermissionRationale: Flow<Boolean> = flowOf(false)
    override val chapterAudioCompleted = MutableSharedFlow<String>(extraBufferCapacity = 1)
    override fun togglePlayback() { transportCalls += "toggle" }
    override fun resetPlaybackState() = Unit
    override fun setInitialAudioPosition(positionMs: Long?) = Unit
    override fun pauseAudio() { transportCalls += "pause" }
    override fun seekToAudioPosition(timestampMs: Long) { transportCalls += "seek" }
    override fun setPlaybackSpeed(speed: Float) = Unit
    override fun skipForward() = Unit
    override fun skipBackward() = Unit
    val playedFragments = mutableListOf<String>()
    override fun playFromFragment(fragmentId: String, chapterHref: String?) { transportCalls += "play:$chapterHref"; playedFragments += fragmentId }
    override fun updatePositionForFragment(fragmentId: String) = Unit
    override fun dismissPermissionDeniedDialog() = Unit
    override fun setNowPlayingInfo(bookUuid: String, bookTitle: String, coverUrl: String?) = Unit
    override fun pause() = Unit
    override fun resume() = Unit
    override fun close() = Unit
}
