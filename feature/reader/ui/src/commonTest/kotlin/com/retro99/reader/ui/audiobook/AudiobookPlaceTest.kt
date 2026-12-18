package com.retro99.reader.ui.audiobook

import com.retro99.reader.domain.audio.buildAudiobookPosition
import com.retro99.reader.domain.model.ReadingProgressResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The place shown before the open decision's sync is back (QA-BUG-0377). */
class AudiobookPlaceTest {
    private val durations = listOf(100_000L, 100_000L)
    private fun at(track: Int, offsetMs: Long) = buildAudiobookPosition("b", "s", track, offsetMs, 2, durations, timestamp = 1)

    @Test
    fun `no result has no place to show early`() {
        assertNull(null.localPlace())
    }

    @Test
    fun `a resolved place is shown early`() {
        assertEquals(at(1, 5_000), ReadingProgressResult.Resolved(at(1, 5_000)).localPlace())
    }

    @Test
    fun `a conflict shows this device's place early`() {
        assertEquals(at(0, 7_000), ReadingProgressResult.Conflict(at(0, 7_000), at(1, 9_000)).localPlace())
    }

    @Test
    fun `a book with nothing saved shows no place`() {
        assertNull(ReadingProgressResult.Resolved(null).localPlace())
    }

    @Test
    fun `a decision with no place puts the screen back at the start of the book`() {
        assertEquals(0 to 0L, placeToShow(null, durations, 2))
    }

    @Test
    fun `a decided place replaces the early one`() {
        assertEquals(1 to 5_000L, placeToShow(at(1, 5_000), durations, 2))
    }

    @Test
    fun `a failed second read keeps the early place instead of Track 1`() {
        assertEquals(at(1, 5_000), resumeAfterOpenRead(readFailed = true, decided = null, early = at(1, 5_000)))
    }

    @Test
    fun `a second read that worked decides even when it finds nothing`() {
        assertNull(resumeAfterOpenRead(readFailed = false, decided = null, early = at(1, 5_000)))
        assertEquals(at(0, 7_000), resumeAfterOpenRead(readFailed = false, decided = at(0, 7_000), early = at(1, 5_000)))
    }
}
