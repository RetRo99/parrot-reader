package com.retro99.books.ui.detail

import com.retro99.hardcover.HardcoverBookHit
import com.retro99.hardcover.HardcoverResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class BookDetailHardcoverRowTest {
    @Test
    fun theRatingStepsInHalvesFromHalfToFiveAndBelowHalfRemovesIt() {
        assertEquals(3.0, steppedRating(null, up = true))
        assertEquals(3.0, steppedRating(null, up = false))
        assertEquals(4.5, steppedRating(4.0, up = true))
        assertEquals(5.0, steppedRating(5.0, up = true))
        assertEquals(3.5, steppedRating(4.0, up = false))
        assertEquals(0.5, steppedRating(1.0, up = false))
        assertNull(steppedRating(0.5, up = false))
    }

    @Test
    fun aRatingReadsAsPeopleWriteIt() {
        assertEquals("4", ratingText(4.0))
        assertEquals("4.5", ratingText(4.5))
        assertEquals("0.5", ratingText(0.5))
    }

    private val hit = HardcoverBookHit(7, 900, "The Hobbit", "Tolkien", 300, 1937, true)

    @Test
    fun theMatchSheetShowsHitsNothingFoundOfflineOrTrouble() {
        assertEquals(HardcoverMatchState.Hits(listOf(hit)), hardcoverMatchStateOf(HardcoverResult.Ok(listOf(hit))))
        assertEquals(HardcoverMatchState.Empty, hardcoverMatchStateOf(HardcoverResult.Ok(emptyList())))
        assertEquals(HardcoverMatchState.Offline, hardcoverMatchStateOf(HardcoverResult.Offline))
        assertIs<HardcoverMatchState.Trouble>(hardcoverMatchStateOf(HardcoverResult.Unavailable))
        assertIs<HardcoverMatchState.Trouble>(hardcoverMatchStateOf(HardcoverResult.Unauthorized))
        assertIs<HardcoverMatchState.Trouble>(hardcoverMatchStateOf(HardcoverResult.Unexpected))
        assertIs<HardcoverMatchState.Trouble>(hardcoverMatchStateOf(HardcoverResult.RetryAfter(5)))
    }
}
