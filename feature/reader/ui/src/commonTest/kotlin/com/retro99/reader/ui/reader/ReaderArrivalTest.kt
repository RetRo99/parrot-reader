package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.ConflictDecision
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.ui.model.PositionConflictUiModel
import com.retro99.server.api.KOSYNC_SOURCE_DEVICE_PREFIX
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.toUiModel
import com.retro99.reader.ui.publication.PublicationState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Spec examples 9, 10 and 11: a position arrives while the book is open. */
class ReaderArrivalTest {
    private val state = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", conflictServerName = "Parrot Cloud", thisDeviceName = "This phone")
    private val mine = place(0.9, block = 900, observedAt = "2026-10-01T10:00:00Z")

    private fun place(percent: Double, block: Int, observedAt: String) = PositionDomainModel(
        bookUuid = "book", serverId = "server", timestamp = null, createdAt = null, updatedAt = null,
        locatorHref = "c.xhtml", locatorType = null, locatorTitle = null, locatorTarget = null,
        audioTimestampMs = null, chapterIndex = null, progression = percent, totalChapters = null,
        totalDurationMs = null, totalProgression = percent, position = block, observedAt = observedAt,
    )

    @Test fun `example 9 - a position further behind keeps the screen and shows the Kept your place bar`() {
        val bar = assertNotNull(readerArrivalBar(state, mine, place(0.03, 30, "2026-10-01T11:00:00Z")))
        assertFalse(bar.movedToOther)
        assertEquals(0.9, bar.candidates.localPosition.totalProgression)
        assertEquals(0.03, bar.candidates.remotePosition.totalProgression)
        assertEquals("Parrot Cloud", bar.remoteName)
        assertEquals("This phone", bar.thisDeviceName)
    }

    @Test fun `a position further ahead also keeps the screen and shows the bar`() {
        val bar = assertNotNull(readerArrivalBar(state, place(0.03, 30, "2026-10-01T10:00:00Z"), place(0.95, 950, "2026-10-01T11:00:00Z")))
        assertFalse(bar.movedToOther)
        assertEquals(0.95, bar.candidates.remotePosition.totalProgression)
    }

    @Test fun `the same place shows nothing`() {
        assertNull(readerArrivalBar(state, mine, place(0.9, 903, "2026-10-01T11:00:00Z")))
    }

    @Test fun `an arrival never interrupts a dialog - a linked offer or a choice being written`() {
        val arrived = place(0.03, 30, "2026-10-01T11:00:00Z")
        val conflict = PositionConflictUiModel(
            localPosition = PositionUiModel(null, "c.xhtml", "", null, 0.1, null, 0.1, null, null),
            remotePosition = PositionUiModel(null, "c.xhtml", "", null, 0.2, null, 0.2, null, null),
            candidates = ReadingProgressResult.Conflict(mine, arrived),
        )
        assertNull(readerArrivalBar(state.copy(positionConflict = conflict), mine, arrived))
        assertNull(readerArrivalBar(state.copy(isResolvingConflict = true), mine, arrived))
    }

    @Test fun `example 10 - reading on is saved as usual while the bar is up`() {
        val bar = readerArrivalBar(state, mine, place(0.03, 30, "2026-10-01T11:00:00Z"))
        assertFalse(state.copy(positionSettleBar = bar).blocksPositionSave)
    }

    @Test fun `saved-place Undo temporarily hides an independent return strip`() {
        val arrived = place(0.03, 30, "2026-10-01T11:00:00Z")
        val otherJump = requireNotNull(state.rememberReadingPlace(mine.toUiModel(), JumpKind.CONTENTS))
        val offer = requireNotNull(readerArrivalBar(state, mine, arrived))
        val switched = state.copy(
            publicationState = PublicationState(null, ReaderSettingsUiModel(), arrived.toUiModel()),
            journeyReturn = otherJump,
            positionSettleBar = offer.copy(movedToOther = true),
        )

        assertNull(switched.visibleReadingReturn)
        assertEquals(otherJump, switched.copy(positionSettleBar = null).visibleReadingReturn)
        assertEquals(otherJump, switched.copy(positionSettleBar = offer).visibleReadingReturn)
        assertNull(switched.copy(
            positionSettleBar = offer,
            publicationState = switched.publicationState?.copy(position = mine.toUiModel()),
        ).visibleReadingReturn)
    }

    @Test fun `a dialog stops saving until it is answered`() {
        val arrived = place(0.03, 30, "2026-10-01T11:00:00Z")
        val conflict = PositionConflictUiModel(
            localPosition = PositionUiModel(null, "c.xhtml", "", null, 0.1, null, 0.1, null, null),
            remotePosition = PositionUiModel(null, "c.xhtml", "", null, 0.2, null, 0.2, null, null),
            candidates = ReadingProgressResult.Conflict(mine, arrived),
        )
        assertTrue(state.copy(positionConflict = conflict).blocksPositionSave)
    }

    @Test fun `example 11 - closing without moving saves nothing - so both positions stay`() {
        val here = PositionUiModel(null, "c.xhtml", "", null, 0.9, 900, 0.9, null, null)
        val guard = RestoredPositionSaveGuard()
        guard.restored(here)
        assertNotNull(readerArrivalBar(state, mine, place(0.03, 30, "2026-10-01T11:00:00Z")))
        assertFalse(guard.shouldSave(here, null))
        assertTrue(guard.shouldSave(here.copy(progression = 0.91, totalProgression = 0.91), null))
    }

    @Test fun `example 11 after reading on - the arrival marks the place - so closing without moving still saves nothing`() {
        val opened = PositionUiModel(null, "c.xhtml", "", null, 0.5, 500, 0.5, null, null)
        val here = opened.copy(progression = 0.9, position = 900, totalProgression = 0.9)
        val guard = RestoredPositionSaveGuard()
        guard.restored(opened)
        assertTrue(guard.shouldSave(here, null))
        // What the reader does when the bar shows (ReaderViewModel.observeArrivedPositions).
        guard.restored(here.copy(audioTimestampMs = null))
        assertFalse(guard.shouldSave(here, null))
        assertTrue(guard.shouldSave(here.copy(progression = 0.91, totalProgression = 0.91), null))
    }

    // ---- a place from KOReader sync that arrives after the open's 3 second wait ------------------------

    private fun fromKoreader(percent: Double, block: Int, observedAt: String) =
        place(percent, block, observedAt).copy(sourceDeviceId = KOSYNC_SOURCE_DEVICE_PREFIX + "kobo-1")

    private val earlyRead = place(0.3, 300, "2026-10-01T10:00:00Z")

    @Test fun `a newer place further on from KOReader moves a reader the person has not touched`() {
        assertTrue(readerArrivalMovesOpenReader(state, earlyRead, fromKoreader(0.6, 600, "2026-10-01T11:00:00Z"), OpenActivity()))
    }

    @Test fun `once a page was turned the same place is offered and not moved to`() {
        val arrived = fromKoreader(0.6, 600, "2026-10-01T11:00:00Z")

        assertFalse(readerArrivalMovesOpenReader(state, earlyRead, arrived, OpenActivity(pageTurned = true)))
        assertNotNull(readerArrivalBar(state, earlyRead, arrived), "the existing bar offers it")
    }

    @Test fun `a place further back from KOReader is offered and never moved to`() {
        val arrived = fromKoreader(0.1, 100, "2026-10-01T11:00:00Z")

        assertFalse(readerArrivalMovesOpenReader(state, earlyRead, arrived, OpenActivity()))
        assertNotNull(readerArrivalBar(state, earlyRead, arrived))
    }

    @Test fun `an older place from KOReader further on is not moved to`() {
        assertFalse(readerArrivalMovesOpenReader(state, mine, fromKoreader(0.95, 950, "2026-10-01T09:00:00Z"), OpenActivity()))
    }

    @Test fun `the same place from KOReader moves nothing`() {
        assertFalse(readerArrivalMovesOpenReader(state, earlyRead, fromKoreader(0.3, 301, "2026-10-01T11:00:00Z"), OpenActivity()))
    }

    @Test fun `a place from any other server moves a reader the person has not touched`() {
        assertTrue(readerArrivalMovesOpenReader(state, earlyRead, place(0.6, 600, "2026-10-01T11:00:00Z"), OpenActivity()))
    }

    @Test fun `a place that beats a first open with no place moves the untouched reader`() {
        val arrived = place(0.57, 570, "2026-10-01T11:00:00Z")
        assertTrue(readerArrivalMovesOpenReader(state, null, arrived, OpenActivity()))
        assertFalse(readerArrivalMovesOpenReader(state, null, arrived, OpenActivity(pageTurned = true)))
    }

    @Test fun `a waiting prompt or a choice being written is never moved under`() {
        val arrived = fromKoreader(0.6, 600, "2026-10-01T11:00:00Z")
        val conflict = PositionConflictUiModel(
            localPosition = PositionUiModel(null, "c.xhtml", "", null, 0.1, null, 0.1, null, null),
            remotePosition = PositionUiModel(null, "c.xhtml", "", null, 0.2, null, 0.2, null, null),
            candidates = ReadingProgressResult.Conflict(earlyRead, arrived),
        )

        assertFalse(readerArrivalMovesOpenReader(state.copy(positionConflict = conflict), earlyRead, arrived, OpenActivity()))
        assertFalse(readerArrivalMovesOpenReader(state.copy(isResolvingConflict = true), earlyRead, arrived, OpenActivity()))
    }

    @Test fun `the place weighed against a late arrival is the one the open showed with its own reading time`() {
        val stored = place(0.3, 300, "2026-10-01T10:00:00Z")
        val remote = place(0.6, 600, "2026-10-01T11:00:00Z")

        assertEquals(stored, ReadingProgressResult.Resolved(stored).placeOnOpen())
        assertEquals(stored, ReadingProgressResult.Conflict(stored, remote, ConflictDecision.Ask).placeOnOpen())
        assertEquals(remote, ReadingProgressResult.Conflict(stored, remote, ConflictDecision.MoveToOther(stored)).placeOnOpen())
    }

    // ---- the late move: touched, too late, and the way back ----------------------------------------------

    private val late = fromKoreader(0.6, 600, "2026-10-01T11:00:00Z")

    private fun moves(activity: OpenActivity, current: ReaderViewState = state) = readerArrivalMovesOpenReader(current, earlyRead, late, activity)

    @Test fun `any panel the person opened since the book opened counts as touching it`() {
        val used = listOf(
            state.copy(isContentsVisible = true), state.copy(isBookSearchVisible = true), state.copy(isFindBarVisible = true),
            state.copy(isSettingsVisible = true), state.copy(listenPanel = ListenPanelState.Listen), state.copy(isChapterAudioQueueVisible = true),
            state.copy(listenPanel = ListenPanelState.Voice), state.copy(bookSearchQuery = "monster"), state.copy(isListening = true),
            state.copy(saved = state.saved.copy(selection = com.retro99.reader.ui.reader.saved.ReaderTextSelection("c.xhtml", null, com.retro99.reader.ui.navigator.PageText("x")))),
            state.copy(saved = state.saved.copy(detailId = "highlight-1")),
            state.copy(saved = state.saved.copy(noteEditorId = "highlight-1")),
        )
        used.forEachIndexed { at, panel -> assertTrue(panel.isInUse(), "case $at") }
        assertFalse(state.isInUse())
    }

    @Test fun `a panel used since the open stops the move even after it closed`() {
        assertTrue(moves(OpenActivity()))
        assertFalse(moves(OpenActivity(panelUsed = true)))
    }

    @Test fun `an answer more than ten seconds after the open asks instead of moving`() {
        assertTrue(moves(OpenActivity(sinceRequestMillis = LATE_ARRIVAL_WINDOW_MILLIS)))
        assertFalse(moves(OpenActivity(sinceRequestMillis = LATE_ARRIVAL_WINDOW_MILLIS + 1)))
    }

    @Test fun `a book that has been open more than twenty seconds asks instead of moving`() {
        assertTrue(moves(OpenActivity(openForMillis = OPEN_TOO_LONG_MILLIS)))
        assertFalse(moves(OpenActivity(openForMillis = OPEN_TOO_LONG_MILLIS + 1)))
    }

    @Test fun `a move that is refused still offers the place in the bar`() {
        val tooLate = OpenActivity(sinceRequestMillis = LATE_ARRIVAL_WINDOW_MILLIS + 1)
        assertFalse(moves(tooLate))
        assertNotNull(readerArrivalBar(state, earlyRead, late))
    }

    @Test fun `a move shows the Moved to bar with the way back to the place the person had`() {
        val bar = lateMoveBar(state, earlyRead, late)

        assertTrue(bar.movedToOther)
        assertTrue(bar.whileOpen)
        assertEquals(earlyRead, bar.candidates.localPosition)
        assertEquals(late, bar.candidates.remotePosition)
        assertEquals(ConflictDecision.MoveToOther(earlyRead), bar.candidates.decision)
        assertEquals("Parrot Cloud", bar.remoteName)
        assertEquals("This phone", bar.thisDeviceName)
    }

    // ---- what counts as a page turned: a locator without a progression is a move --------------------------

    @Test fun `a new chapter is a move`() {
        assertTrue(openPlaceMoved("c1.xhtml" to 0.2, "c2.xhtml", 0.2))
    }

    @Test fun `a progression that changed is a move and a hair of change is not`() {
        assertTrue(openPlaceMoved("c1.xhtml" to 0.2, "c1.xhtml", 0.3))
        assertFalse(openPlaceMoved("c1.xhtml" to 0.2, "c1.xhtml", 0.20001))
    }

    @Test fun `a locator with no progression is a move and not the same place`() {
        assertTrue(openPlaceMoved("c1.xhtml" to 0.2, "c1.xhtml", null))
        assertTrue(openPlaceMoved("c1.xhtml" to null, "c1.xhtml", 0.4))
        assertTrue(openPlaceMoved("c1.xhtml" to null, "c1.xhtml", null))
    }
}
