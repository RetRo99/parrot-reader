package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.ui.model.PositionConflictUiModel
import com.retro99.reader.ui.model.PositionUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0860, QA-BUG-0901: Home's Listen loads the reader out of sight; what that reader must and must not do. */
class ListenInBackgroundTest {
    @Test
    fun `the reader leaves only when hidden and the voice is on and survives the reader`() {
        assertTrue(leavesReaderAfterListenStart(inBackground = true, listenStarted = true, isReadingOn = true, listeningEndsWithReader = false))
        assertFalse(leavesReaderAfterListenStart(inBackground = false, listenStarted = true, isReadingOn = true, listeningEndsWithReader = false))
        assertFalse(leavesReaderAfterListenStart(inBackground = true, listenStarted = false, isReadingOn = true, listeningEndsWithReader = false))
        assertFalse(leavesReaderAfterListenStart(inBackground = true, listenStarted = true, isReadingOn = false, listeningEndsWithReader = false))
        assertFalse(leavesReaderAfterListenStart(inBackground = true, listenStarted = true, isReadingOn = true, listeningEndsWithReader = true))
    }

    @Test
    fun `Listen goes without a reader only where the voice outlives it and the book has no player`() {
        assertEquals(!listeningEndsWithReader, listensWithoutReader(listenMode = true, requested = true, opensPlayer = false))
        assertFalse(listensWithoutReader(listenMode = false, requested = true, opensPlayer = false))
        assertFalse(listensWithoutReader(listenMode = true, requested = false, opensPlayer = false))
        assertFalse(listensWithoutReader(listenMode = true, requested = true, opensPlayer = true))
    }

    @Test
    fun `a hidden reader acts like no reader`() {
        val hidden = readerHostBehaviour(hidden = true)
        assertFalse(hidden.registersBackHandler)
        assertFalse(hidden.requestsFocus)
        assertFalse(hidden.hidesSystemBars)
        assertFalse(hidden.exposedToAccessibility)
        assertFalse(hidden.countsReadingTime)
    }

    @Test
    fun `a shown reader keeps every one of them`() {
        val shown = readerHostBehaviour(hidden = false)
        assertTrue(shown.registersBackHandler)
        assertTrue(shown.requestsFocus)
        assertTrue(shown.hidesSystemBars)
        assertTrue(shown.exposedToAccessibility)
        assertTrue(shown.countsReadingTime)
    }

    private fun place(percent: Double) = PositionDomainModel(
        bookUuid = "b1", serverId = "server", timestamp = null, createdAt = null, updatedAt = null,
        locatorHref = "c.xhtml", locatorType = null, locatorTitle = null, locatorTarget = null,
        audioTimestampMs = null, chapterIndex = null, progression = percent, totalChapters = null,
        totalDurationMs = null, totalProgression = percent, position = 1, observedAt = "2026-10-01T10:00:00Z",
    )

    private val conflict = PositionConflictUiModel(
        localPosition = PositionUiModel(null, "c.xhtml", "", null, 0.1, null, 0.1, null, null),
        remotePosition = PositionUiModel(null, "c.xhtml", "", null, 0.2, null, 0.2, null, null),
        candidates = ReadingProgressResult.Conflict(place(0.1), place(0.2)),
    )

    private val loaded = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "b1")

    @Test
    fun `a hidden start with nothing in the way has no trouble`() {
        assertNull(listenStartTrouble(loaded))
    }

    @Test
    fun `a position conflict or a linked copy offer needs the user`() {
        assertEquals(ListenTrouble.NeedsUser, listenStartTrouble(loaded.copy(positionConflict = conflict)))
    }

    @Test
    fun `a failed voice start is trouble`() {
        assertEquals(ListenTrouble.Failed, listenStartTrouble(loaded.copy(showTtsPlaybackFailed = true)))
        assertEquals(ListenTrouble.Failed, listenStartTrouble(loaded.copy(ttsChapterUnavailable = true)))
    }

    /**
     * QA-BUG-0911: the hidden reader signalled "voice on" the moment a start was pending, then a rotation reloaded the page
     * under it and the start failed (content unavailable): the failure was never looked at, and the Listen waited out the
     * mini-player's 8 seconds before the visible reader opened.
     */
    @Test
    fun `a start that fails after the voice was signalled on is still trouble`() {
        val failed = loaded.copy(showTtsPlaybackFailed = true)
        assertEquals(ListenTrouble.Failed, hiddenListenTrouble(hidden = true, state = failed))
    }

    @Test
    fun `a reader the user sees reports no trouble to a host`() {
        assertNull(hiddenListenTrouble(hidden = false, state = loaded.copy(showTtsPlaybackFailed = true)))
        assertNull(hiddenListenTrouble(hidden = true, state = loaded))
    }

    // Round 4, item 4: what the close of a hidden reader writes.
    @Test
    fun `the close of a hidden reader records no reading statistics and no closed book`() {
        val hidden = closeWrites(hidden = true)
        assertFalse(hidden.statistics)
        assertFalse(hidden.recap)
        assertFalse(hidden.bookClosedEvent)
    }

    @Test
    fun `the close of a reader the user sees writes all it always did`() {
        val visible = closeWrites(hidden = false)
        assertTrue(visible.statistics)
        assertTrue(visible.recap)
        assertTrue(visible.bookClosedEvent)
    }

    @Test
    fun `a hidden close syncs only when it saved a position`() {
        assertFalse(syncsAtClose(hidden = true, positionSaved = false))
        assertTrue(syncsAtClose(hidden = true, positionSaved = true))
        assertTrue(syncsAtClose(hidden = false, positionSaved = false))
    }

    // Round 4, item 5: the hidden reader of a cancelled Listen takes the voice that was turning on with it.
    @Test
    fun `a hidden reader cleared before it closed stops the voice it started`() {
        assertTrue(stopsVoiceWhenCleared(hidden = true, closeRequested = false, isListening = true))
        assertFalse(stopsVoiceWhenCleared(hidden = true, closeRequested = true, isListening = true))
        assertFalse(stopsVoiceWhenCleared(hidden = true, closeRequested = false, isListening = false))
        assertFalse(stopsVoiceWhenCleared(hidden = false, closeRequested = false, isListening = true))
    }

    // Round 4, item 7 (QA-BUG-0911): a start asked for before a rotation that is not reading after the reload.
    @Test
    fun `a reload that leaves the asked-for start pending is trouble once the grace is over`() {
        assertEquals(
            ListenTrouble.Failed,
            hiddenListenTrouble(hidden = true, state = loaded, startStalledAfterReload = startStalledAfterReload(startedBeforeThisComposition = true, graceOver = true, isReadingOn = false)),
        )
        assertNull(hiddenListenTrouble(hidden = true, state = loaded, startStalledAfterReload = startStalledAfterReload(true, graceOver = false, isReadingOn = false)))
        assertNull(hiddenListenTrouble(hidden = true, state = loaded, startStalledAfterReload = startStalledAfterReload(true, graceOver = true, isReadingOn = true)))
        assertNull(hiddenListenTrouble(hidden = true, state = loaded, startStalledAfterReload = startStalledAfterReload(false, graceOver = true, isReadingOn = false)))
    }

    @Test
    fun `a start asked for in this composition is never stalled by the reload rule`() {
        assertFalse(startStalledAfterReload(startedBeforeThisComposition = false, graceOver = true, isReadingOn = false))
    }
}
