package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ContentsPickTest {
    private val reading = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        isListening = true,
        isPlaying = true,
        isSessionRunning = true,
        activeSource = ListenSource.DEVICE_VOICE,
    )

    @Test
    fun `RA-41 a Contents pick while the voice reads moves only the page`() {
        assertTrue(contentsPickMovesOnlyPage(reading, isHandingOverChapter = false))
        assertFalse(contentsPickWaitsForVoice(reading, isHandingOverChapter = false))
    }

    @Test
    fun `RA-41 a pick in the chapter hand-over gap leaves the voice going on to its chapter`() {
        val gap = reading.copy(isPlaying = false, isSessionRunning = false)
        assertTrue(contentsPickMovesOnlyPage(gap, isHandingOverChapter = true))
        assertTrue(contentsPickWaitsForVoice(gap, isHandingOverChapter = true), "the page moves once the voice speaks")
        val starting = gap.copy(isNarrationStartPending = true)
        assertTrue(contentsPickMovesOnlyPage(starting, isHandingOverChapter = false))
        assertTrue(contentsPickWaitsForVoice(starting, isHandingOverChapter = false))
    }

    @Test
    fun `RA-41 narration and a stopped or paused voice keep the jump as before`() {
        assertFalse(contentsPickMovesOnlyPage(reading.copy(activeSource = ListenSource.NARRATION), isHandingOverChapter = false))
        assertFalse(contentsPickMovesOnlyPage(reading.copy(isListening = false), isHandingOverChapter = false))
        val paused = reading.copy(isPlaying = false, isSessionRunning = false)
        assertFalse(contentsPickMovesOnlyPage(paused, isHandingOverChapter = false))
    }

    // Drives ContentsPick as the reader does: movePage is the page move, jump the stop-and-restart jump.
    private class Picks(scope: TestScope, initial: ReaderViewState, var handingOver: Boolean) {
        /** The hand-over's chapter while it turns the page there (RA-57). */
        var target: String? = null
        val state = MutableStateFlow(initial)
        val moves = mutableListOf<String>()
        val jumps = mutableListOf<String>()
        var userNavigations = 0
        var follows = 0
        val pick = ContentsPick(
            scope = scope.backgroundScope,
            state = state,
            isHandingOverChapter = { handingOver },
            handOverTurningPage = { target != null },
            onUserNavigation = { userNavigations++ },
            movePage = { href, _ -> moves += href },
            jump = { href, _ -> jumps += href },
            followVoice = { follows++ },
            waitMs = 12_000L,
        )
    }

    private val gap = reading.copy(isPlaying = false, isSessionRunning = false)

    @Test
    fun `RA-41 a pick while the voice reads moves the page at once and does not stop the voice`() = runTest {
        val picks = Picks(this, reading, handingOver = false)
        picks.pick.pick("c5.xhtml", null)
        assertEquals(listOf("c5.xhtml"), picks.moves)
        assertEquals(emptyList(), picks.jumps, "no stop and restart")
    }

    @Test
    fun `RA-41 a pick in the hand-over gap moves the page once when the voice speaks`() = runTest {
        val picks = Picks(this, gap, handingOver = true)
        picks.pick.pick("c5.xhtml", null)
        runCurrent()
        assertEquals(emptyList(), picks.moves, "the hand-over still needs its page")
        assertEquals(emptyList(), picks.jumps, "the hand-over is not cancelled and the voice not stopped")
        picks.handingOver = false
        picks.state.value = reading
        runCurrent()
        advanceTimeBy(20_000L)
        assertEquals(listOf("c5.xhtml"), picks.moves)
    }

    @Test
    fun `RA-41 a second pick in the gap cancels the first and only the last lands`() = runTest {
        val picks = Picks(this, gap, handingOver = true)
        picks.pick.pick("c2.xhtml", null)
        picks.pick.pick("c5.xhtml", null)
        picks.handingOver = false
        picks.state.value = reading
        runCurrent()
        advanceTimeBy(20_000L)
        assertEquals(listOf("c5.xhtml"), picks.moves)
    }

    @Test
    fun `RA-41 the user's own page turn cancels a pick waiting in the gap`() = runTest {
        val picks = Picks(this, gap, handingOver = true)
        picks.pick.pick("c5.xhtml", null)
        runCurrent()
        picks.pick.userNavigated()
        advanceTimeBy(20_000L)
        assertEquals(emptyList(), picks.moves, "no late jump after the user moved the page")
    }

    @Test
    fun `RA-41 Back to the voice cancels a pick waiting in the gap`() = runTest {
        val picks = Picks(this, gap, handingOver = true)
        picks.pick.pick("c5.xhtml", null)
        runCurrent()
        picks.pick.backToVoice()
        picks.handingOver = false
        picks.state.value = reading
        runCurrent()
        advanceTimeBy(20_000L)
        assertEquals(1, picks.follows)
        assertEquals(emptyList(), picks.moves, "the page stays with the voice")
    }

    @Test
    fun `RA-41 closing the reader cancels a pick waiting in the gap`() = runTest {
        val picks = Picks(this, gap, handingOver = true)
        picks.pick.pick("c5.xhtml", null)
        runCurrent()
        picks.pick.close()
        picks.handingOver = false
        picks.state.value = reading
        runCurrent()
        advanceTimeBy(20_000L)
        assertEquals(emptyList(), picks.moves, "no page move while the reader closes")
    }

    @Test
    fun `RA-41 a gap pick does not land while the hand-over runs even if the reader still shows playing`() = runTest {
        // The view state's isPlaying can lag the engine at the chapter's end.
        val picks = Picks(this, gap, handingOver = true)
        picks.pick.pick("c5.xhtml", null)
        picks.state.value = reading.copy(ttsSentenceCount = 1)
        runCurrent()
        assertEquals(emptyList(), picks.moves)
        picks.handingOver = false
        picks.state.value = reading.copy(ttsSentenceCount = 2)
        runCurrent()
        assertEquals(listOf("c5.xhtml"), picks.moves)
    }

    @Test
    fun `RA-57 case 6 - a swipe drops a pick waiting in the hand-over gap`() = runTest {
        val picks = Picks(this, gap, handingOver = true)
        picks.pick.pageMoved("c1.xhtml", 0.9)
        picks.pick.pick("c5.xhtml", null)
        picks.pick.pageTouched()
        picks.pick.pageMoved("c1.xhtml", 1.0) // Readium turned the page the reader swiped
        picks.handingOver = false
        picks.state.value = reading
        runCurrent()
        assertEquals(emptyList(), picks.moves, "the swipe's page stays")
    }

    @Test
    fun `RA-57 case 6 - a page move with no touch before it - the hand-over's own - keeps the waiting pick`() = runTest {
        val picks = Picks(this, gap, handingOver = true)
        picks.pick.pageTouched()
        advanceTimeBy(2_000) // a touch long before is not this move's
        picks.pick.pick("c5.xhtml", null)
        picks.pick.pageMoved("c2.xhtml", 0.0)
        picks.handingOver = false
        picks.state.value = reading
        runCurrent()
        assertEquals(listOf("c5.xhtml"), picks.moves)
    }

    @Test
    fun `RA-57 round 1 - a touch before the pick and the hand-over's own page moves keep the waiting pick`() = runTest {
        val picks = Picks(this, gap, handingOver = true).apply { target = "c2.xhtml" }
        picks.pick.pageMoved("c1.xhtml", 0.9)
        picks.pick.pageTouched() // the tap that opened the controls
        picks.pick.pick("c5.xhtml", null)
        picks.pick.pageMoved("c2.xhtml", 0.0) // the hand-over's goToChapter
        picks.pick.pageMoved("c2.xhtml", 0.0) // Readium's late second locator
        picks.handingOver = false
        picks.state.value = reading
        runCurrent()
        assertEquals(listOf("c5.xhtml"), picks.moves, "a touch before the pick lost it")
    }

    @Test
    fun `RA-57 round 1 - a tap after the pick with no swipe keeps the waiting pick through the hand-over's moves`() = runTest {
        val picks = Picks(this, gap, handingOver = true).apply { target = "c2.xhtml" }
        picks.pick.pageMoved("c1.xhtml", 0.9)
        picks.pick.pick("c5.xhtml", null)
        picks.pick.pageTouched() // a tap, not a swipe
        picks.pick.pageMoved("c1.xhtml", 0.9) // the same page reported again
        picks.pick.pageMoved("c2.xhtml", 0.0) // the hand-over's goToChapter
        picks.pick.pageMoved("c2.xhtml", 0.0)
        picks.handingOver = false
        picks.state.value = reading
        runCurrent()
        assertEquals(listOf("c5.xhtml"), picks.moves, "a page move that was not the reader's lost the pick")
    }
}
