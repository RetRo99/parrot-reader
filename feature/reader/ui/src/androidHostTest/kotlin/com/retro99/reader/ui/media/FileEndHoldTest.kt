package com.retro99.reader.ui.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Round 4 item b's hold on position updates, and round 5's ways out of it. */
class FileEndHoldTest {

    @Test
    fun `a start past its file's end moves to the chapter's start once the length is known`() {
        val hold = FileEndHold()
        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        assertNull(hold.lengthKnown(0, null))
        assertTrue(hold.holding)
        assertEquals(0 to 0L, hold.lengthKnown(0, 37_567L))
        assertFalse(hold.holding)
    }

    @Test
    fun `a seek by the person during the load wins over the repair`() {
        val hold = FileEndHold()
        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        hold.userSeek()
        assertFalse(hold.holding, "the person's seek still waits for the file's length")
        assertNull(hold.lengthKnown(0, 37_567L), "the repair would undo the person's seek")
    }

    @Test
    fun `a length that never comes ends the hold when its wait runs out`() {
        val hold = FileEndHold()
        val id = hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        assertTrue(hold.waitRanOut(id))
        assertFalse(hold.holding, "position updates would stay off for good")
    }

    @Test
    fun `a length arriving after the wait ran out still repairs a start past the file's end`() {
        // Round 6: the wait ends only the hold on position updates, not the repair.
        val hold = FileEndHold()
        val id = hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        hold.waitRanOut(id)
        assertTrue(hold.repairArmed)
        assertEquals(0 to 0L, hold.lengthKnown(0, 37_567L))
        assertFalse(hold.repairArmed)
    }

    @Test
    fun `a notification or service seek during the load wins over the repair`() {
        val hold = FileEndHold()
        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        hold.ownSeek(track = 0, targetMs = 60_000L) // since round 7 the reader marks its own seek to the held start
        hold.seekSeen(track = 0, positionMs = 60_000L) // ... which the player then reports
        assertTrue(hold.repairArmed)
        hold.seekSeen(track = 0, positionMs = 70_000L) // Forward 10 seconds from the notification
        assertFalse(hold.holding)
        assertNull(hold.lengthKnown(0, 37_567L), "the repair would undo the notification's seek")
    }

    @Test
    fun `an older wait running out does not end a newer hold`() {
        val hold = FileEndHold()
        val first = hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        hold.arm(track = 1, startMs = 70_000L, chapterStartInFileMs = 0L)
        assertFalse(hold.waitRanOut(first))
        assertTrue(hold.holding)
    }

    @Test
    fun `a player error ends the hold`() {
        val hold = FileEndHold()
        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        assertTrue(hold.playerFailed())
        assertFalse(hold.holding)
        assertFalse(hold.repairArmed)
    }
}
