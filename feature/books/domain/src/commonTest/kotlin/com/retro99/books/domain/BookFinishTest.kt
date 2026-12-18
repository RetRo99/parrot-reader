package com.retro99.books.domain

import com.retro99.books.domain.BookReadingState.Finished
import com.retro99.books.domain.BookReadingState.NotStarted
import com.retro99.books.domain.BookReadingState.Started
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookFinishTest {
    private val finished = BookFinishMark(finished = true, atMillis = 10)
    private val unread = BookFinishMark(finished = false, atMillis = 20)

    @Test
    fun `a book opened and left at zero percent is not started`() {
        assertEquals(NotStarted, BookFinish.state(0.0, null, opened = true))
        assertEquals(NotStarted, BookFinish.state(null, null, opened = true))
        assertEquals(Started, BookFinish.state(0.01, null, opened = true))
    }

    @Test
    fun `hand finished at 10 percent is finished`() {
        assertTrue(BookFinish.isFinished(0.10, finished))
        assertEquals(Finished, BookFinish.state(0.10, finished, opened = true))
    }

    @Test
    fun `unread at 100 percent is not finished`() {
        assertFalse(BookFinish.isFinished(1.0, unread))
        assertEquals(Started, BookFinish.state(1.0, unread, opened = true))
    }

    @Test
    fun `unread then finished is finished`() {
        // The repository hands over the latest mark: the finish made after the unread.
        assertTrue(BookFinish.isFinished(0.3, BookFinishMark(finished = true, atMillis = 30)))
    }

    @Test
    fun `no mark at 97_9 percent is not finished and at 98 percent is`() {
        assertFalse(BookFinish.isFinished(0.979, null))
        assertEquals(Started, BookFinish.state(0.979, null, opened = true))
        assertTrue(BookFinish.isFinished(0.98, null))
        assertEquals(Finished, BookFinish.state(0.98, null, opened = true))
    }

    @Test
    fun `never opened is not started`() {
        assertEquals(NotStarted, BookFinish.state(null, null, opened = false))
        assertEquals(NotStarted, BookFinish.state(0.0, null, opened = false))
    }

    @Test
    fun `the unread at 0 that Undo writes counts as no mark`() {
        val none = BookFinishMark(finished = false, atMillis = 0)
        assertTrue(BookFinish.isFinished(0.99, none))
        assertFalse(BookFinish.isFinished(0.5, none))
    }

    // The latest of (the latest hand mark, the time the saved position at 98% or more was read) decides.

    @Test
    fun `unread then read past 98 percent later is finished`() {
        assertTrue(BookFinish.isFinished(0.99, unread, positionAtMillis = 30))
        assertEquals(Finished, BookFinish.state(0.99, unread, opened = true, positionAtMillis = 30))
    }

    @Test
    fun `read past 98 percent then marked unread is not finished`() {
        assertFalse(BookFinish.isFinished(0.99, unread, positionAtMillis = 15))
        // Reading on later that stays under 98 percent keeps the unread mark.
        assertFalse(BookFinish.isFinished(0.97, unread, positionAtMillis = 30))
        // A position with no known time leaves the mark to decide, as before.
        assertFalse(BookFinish.isFinished(0.99, unread, positionAtMillis = null))
    }

    @Test
    fun `a position at 98 percent read at the same time as an unread mark is finished`() {
        assertTrue(BookFinish.isFinished(0.98, unread, positionAtMillis = unread.atMillis))
    }

    @Test
    fun `a position's time is when its reading happened`() {
        assertEquals(1_000L, BookFinish.positionMillis("1970-01-01T00:00:01Z", 5, "1970-01-01T00:00:09Z"))
        assertEquals(5L, BookFinish.positionMillis(null, 5, "1970-01-01T00:00:09Z"))
        assertEquals(9_000L, BookFinish.positionMillis("not a time", null, "1970-01-01T00:00:09Z"))
        assertEquals(null, BookFinish.positionMillis(null, null, null))
    }

    @Test
    fun `marks made at the same time keep finished whatever their order`() {
        val done = BookFinishMark(finished = true, atMillis = 5)
        val notDone = BookFinishMark(finished = false, atMillis = 5)
        assertEquals(done, BookFinishMarks.latest(listOf(done, notDone)))
        assertEquals(done, BookFinishMarks.latest(listOf(notDone, done)))
        assertEquals(BookFinishMark(false, 6), BookFinishMarks.latest(listOf(done, BookFinishMark(false, 6))))
    }

    // Finished by words (owner, 2026-10-24): at most 1,500 words left on the copy's own text.

    @Test
    fun `a 500000-word book at 98 point 5 percent is not finished and with 1000 words left it is`() {
        val big = BookLength(words = 500_000)
        assertEquals(1_500L, BookFinish.WORDS_LEFT)
        assertFalse(BookFinish.isFinished(0.985, null, length = big))
        assertEquals(Started, BookFinish.state(0.985, null, opened = true, length = big))
        assertTrue(BookFinish.isFinished(1.0 - 1_000.0 / 500_000, null, length = big))
        assertTrue(BookFinish.isFinished(1.0 - 1_500.0 / 500_000, null, length = big))
        assertFalse(BookFinish.isFinished(1.0 - 1_600.0 / 500_000, null, length = big))
    }

    @Test
    fun `a 3000-word book on its last page at 96 percent is finished`() {
        assertFalse(BookFinish.isFinished(0.96, null))
        assertTrue(BookFinish.isFinished(0.96, null, length = BookLength(words = 3_000)))
        assertEquals(Finished, BookFinish.state(0.96, null, opened = true, length = BookLength(words = 3_000)))
    }

    @Test
    fun `with no length the 98 percent line stays`() {
        for (length in listOf(null, BookLength(), BookLength(words = 0, pages = 0))) {
            assertFalse(BookFinish.isFinished(0.979, null, length = length))
            assertTrue(BookFinish.isFinished(0.98, null, length = length))
        }
    }

    @Test
    fun `a PDF or comic is finished on its last page and not before`() {
        // A PDF saves (page - 1) / pages: page 10 of 10 is 0.9.
        val pdf = BookLength(pages = 10)
        assertTrue(BookFinish.isFinished(9.0 / 10, null, length = pdf))
        assertFalse(BookFinish.isFinished(8.0 / 10, null, length = pdf))
        // A comic saves index / (pages - 1): page 99 of 100 is past 98 percent but not the last.
        val comic = BookLength(pages = 100)
        assertFalse(BookFinish.isFinished(98.0 / 99, null, length = comic))
        assertTrue(BookFinish.isFinished(1.0, null, length = comic))
        assertTrue(BookFinish.isFinished(0.0, null, length = BookLength(pages = 1)))
    }

    @Test
    fun `a Gutenberg licence after the story does not count as words left`() {
        // War and Peace: 566,794 words, the last 2,909 the licence; the story's last page at 99.49 percent.
        val withLicence = BookLength(words = 566_794, backMatterWords = 2_909)
        assertTrue(BookFinish.isFinished(0.9949, null, length = withLicence))
        assertFalse(BookFinish.isFinished(0.9949, null, length = BookLength(words = 566_794)))
        assertFalse(BookFinish.isFinished(0.985, null, length = withLicence))
    }

    @Test
    fun `a book whose position is at its start is not finished by words`() {
        assertFalse(BookFinish.isFinished(0.0, null, length = BookLength(words = 1_000)))
        assertFalse(BookFinish.isFinished(null, null, length = BookLength(words = 1_000)))
        assertEquals(NotStarted, BookFinish.state(null, null, opened = false, length = BookLength(words = 1_000)))
    }

    @Test
    fun `hand marks and their time order stay the same with a length`() {
        val big = BookLength(words = 500_000)
        assertTrue(BookFinish.isFinished(0.10, finished, length = big))
        assertFalse(BookFinish.isFinished(1.0, unread, positionAtMillis = 10, length = big))
        assertTrue(BookFinish.isFinished(0.999, unread, positionAtMillis = 30, length = big))
        assertFalse(BookFinish.isFinished(0.985, unread, positionAtMillis = 30, length = big))
    }

    @Test
    fun `reached is the test the goal uses`() {
        assertTrue(BookFinish.reached(0.999, BookLength(words = 500_000)))
        assertFalse(BookFinish.reached(0.985, BookLength(words = 500_000)))
        assertTrue(BookFinish.reached(0.98, null))
        assertFalse(BookFinish.reached(null, null))
    }

    // Fix round 1: the limit is the smaller of 1,500 words and 20 percent of the story (overseer, 2026-10-24).

    @Test
    fun `a 4000-word story with its licence is not finished half-way and is on its last page`() {
        val story = BookLength(words = 4_000 + 2_910, backMatterWords = 2_910)
        // Half-way through the story: 2,000 words left.
        assertFalse(BookFinish.isFinished(2_000.0 / 6_910, null, length = story))
        // Two thirds through: 1,330 words left, under 1,500 but over a fifth of the story.
        assertFalse(BookFinish.isFinished(2_670.0 / 6_910, null, length = story))
        // Its last page: about 300 words left.
        assertTrue(BookFinish.isFinished(3_700.0 / 6_910, null, length = story))
        assertTrue(BookFinish.isFinished(3_200.0 / 6_910, null, length = story))
    }

    @Test
    fun `a 2000-word story at 70 percent is not finished and at 85 percent is`() {
        val story = BookLength(words = 2_000)
        assertFalse(BookFinish.isFinished(0.70, null, length = story))
        assertTrue(BookFinish.isFinished(0.85, null, length = story))
    }

    @Test
    fun `War and Peace keeps the 1500-word line`() {
        val book = BookLength(words = 566_794, backMatterWords = 2_909)
        assertTrue(BookFinish.isFinished(1.0 - (1_400.0 + 2_909) / 566_794, null, length = book))
        assertTrue(BookFinish.isFinished(1.0 - (1_500.0 + 2_909) / 566_794, null, length = book))
        assertFalse(BookFinish.isFinished(1.0 - (1_600.0 + 2_909) / 566_794, null, length = book))
    }

    @Test
    fun `back matter at or above the book's words leaves the length unknown`() {
        for (length in listOf(BookLength(words = 3_000, backMatterWords = 3_000), BookLength(words = 3_000, backMatterWords = 5_000))) {
            assertFalse(BookFinish.isFinished(0.5, null, length = length))
            assertFalse(BookFinish.isFinished(0.979, null, length = length))
            assertTrue(BookFinish.isFinished(0.98, null, length = length))
        }
    }

    @Test
    fun `a progression above 1 counts as the end and below 0 as the start`() {
        val big = BookLength(words = 500_000)
        assertTrue(BookFinish.reached(1.2, big))
        assertTrue(BookFinish.reached(1.2, null))
        assertTrue(BookFinish.reached(1.2, BookLength(pages = 10)))
        assertFalse(BookFinish.reached(-0.2, big))
        assertFalse(BookFinish.reached(-0.2, null))
        assertFalse(BookFinish.reached(-0.2, BookLength(pages = 10)))
        assertEquals(NotStarted, BookFinish.state(-0.2, null, opened = false, length = big))
    }

    // Fix round 2: the words rule needs at least 1,000 story words or Gutenberg back matter (overseer, 2026-10-24).

    @Test
    fun `a 100-word picture book is not finished at 80 percent and is at 98`() {
        val manga = BookLength(words = 100)
        assertFalse(BookFinish.isFinished(0.80, null, length = manga))
        assertFalse(BookFinish.isFinished(0.979, null, length = manga))
        assertTrue(BookFinish.isFinished(0.98, null, length = manga))
    }

    @Test
    fun `The Gift of the Magi keeps its 441-word line`() {
        val magi = BookLength(words = 5_115, backMatterWords = 2_908)
        assertFalse(BookFinish.isFinished(0.26667, null, length = magi))
        assertTrue(BookFinish.isFinished(0.46667, null, length = magi))
    }

    @Test
    fun `a 900-word story with its licence is finished on its last story page`() {
        val story = BookLength(words = 900 + 2_900, backMatterWords = 2_900)
        assertTrue(BookFinish.isFinished(900.0 / 3_800, null, length = story))
        assertFalse(BookFinish.isFinished(600.0 / 3_800, null, length = story))
    }

    // Fix round 3: an EPUB stores its pages too; the words rule still wins where it applies.

    @Test
    fun `War and Peace and The Gift of the Magi keep the words rule with pages stored`() {
        val war = BookLength(words = 566_794, backMatterWords = 2_909, pages = 1_789)
        assertFalse(BookFinish.isFinished(1.0 - (1_600.0 + 2_909) / 566_794, null, length = war))
        assertTrue(BookFinish.isFinished(1.0 - (1_400.0 + 2_909) / 566_794, null, length = war))
        val magi = BookLength(words = 5_115, backMatterWords = 2_908, pages = 15)
        assertFalse(BookFinish.isFinished(0.26667, null, length = magi))
        assertTrue(BookFinish.isFinished(0.46667, null, length = magi))
    }

    @Test
    fun `a short story without back matter and with pages falls to the pages rule`() {
        val story = BookLength(words = 600, pages = 6)
        assertFalse(BookFinish.isFinished(4.0 / 6, null, length = story))
        assertTrue(BookFinish.isFinished(5.0 / 6, null, length = story))
    }

    // finished-everywhere item 3: the shown percent leaves the licence out.

    @Test
    fun theGiftOfTheMagisLastStoryPageShows100Percent() {
        val magi = BookLength(words = 5_115, backMatterWords = 2_908)
        assertEquals(1.0, BookFinish.storyProgression(2_207.0 / 5_115, magi)!!, 1e-9)
        assertEquals(1.0, BookFinish.storyProgression(0.9, magi))
    }

    @Test
    fun halfwayThroughTheStoryShowsAboutHalf() {
        val magi = BookLength(words = 5_115, backMatterWords = 2_908)
        assertEquals(0.5, BookFinish.storyProgression(0.5 * 2_207 / 5_115, magi)!!, 1e-9)
    }

    @Test
    fun aBookWithoutStoredBackMatterShowsTheRawPercent() {
        assertEquals(0.42, BookFinish.storyProgression(0.42, null))
        assertEquals(0.42, BookFinish.storyProgression(0.42, BookLength(words = 9_000)))
        assertEquals(0.42, BookFinish.storyProgression(0.42, BookLength(pages = 12)))
        assertEquals(null, BookFinish.storyProgression(null, BookLength(words = 5_115, backMatterWords = 2_908)))
    }

    @Test
    fun backMatterAsLongAsTheBookShowsTheRawPercent() {
        assertEquals(0.3, BookFinish.storyProgression(0.3, BookLength(words = 2_000, backMatterWords = 2_000)))
    }

    @Test
    fun `the shown percent floors the story share`() {
        val magi = BookLength(words = 5_115, backMatterWords = 2_908)
        assertEquals(100, BookFinish.shownPercent(2_207.0 / 5_115, magi))
        assertEquals(43, BookFinish.shownPercent(2_207.0 / 5_115, null))
        assertEquals(71, BookFinish.shownPercent(0.716, null))
        assertEquals(0, BookFinish.shownPercent(null, magi))
    }
}
