package com.retro99.hardcover

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HardcoverTest {
    @Test
    fun theStatusFollowsTheReading() {
        assertEquals(1, Hardcover.targetStatus(null, false))
        assertEquals(1, Hardcover.targetStatus(0.0, false))
        assertEquals(2, Hardcover.targetStatus(0.01, false))
        assertEquals(3, Hardcover.targetStatus(0.3, true))
        assertEquals(3, Hardcover.targetStatus(null, true))
    }

    @Test
    fun aPageIsRoundedClampedAndNeverGuessed() {
        assertEquals(150, Hardcover.pageFor(0.5, 300))
        assertEquals(1, Hardcover.pageFor(0.0001, 300)) // started: at least page 1
        assertEquals(0, Hardcover.pageFor(0.0, 300))
        assertEquals(300, Hardcover.pageFor(1.7, 300)) // past the end
        assertEquals(0, Hardcover.pageFor(-0.2, 300))
        assertNull(Hardcover.pageFor(0.5, null))
        assertNull(Hardcover.pageFor(0.5, 0))
    }

    @Test
    fun progressIsWorthSendingOnlyOnceItMovedAPercentForward() {
        assertTrue(Hardcover.progressWorthSending(null, 5, 300))
        assertFalse(Hardcover.progressWorthSending(10, 12, 300)) // 2 pages of 300: under 1%
        assertTrue(Hardcover.progressWorthSending(10, 13, 300))
        assertFalse(Hardcover.progressWorthSending(10, 10, 300))
        assertFalse(Hardcover.progressWorthSending(50, 40, 300)) // never backwards
        assertTrue(Hardcover.progressWorthSending(1, 2, 50)) // a short book: one page is enough
        assertFalse(Hardcover.progressWorthSending(null, 0, 300))
    }

    @Test
    fun backoffDoublesFromAMinuteUpToAnHour() {
        assertEquals(0, Hardcover.backoffSeconds(0))
        assertEquals(60, Hardcover.backoffSeconds(1))
        assertEquals(120, Hardcover.backoffSeconds(2))
        assertEquals(240, Hardcover.backoffSeconds(3))
        assertEquals(3600, Hardcover.backoffSeconds(7))
        assertEquals(3600, Hardcover.backoffSeconds(500))
    }

    @Test
    fun isbnsAreNormalisedAndWrongOnesRefused() {
        assertEquals("9780547928227", Hardcover.normaliseIsbn("978-0-547-92822-7"))
        assertEquals("9780547928227", Hardcover.normaliseIsbn("urn:isbn:9780547928227"))
        assertEquals("054792822X", Hardcover.normaliseIsbn("0-547-92822-x"))
        assertEquals("080442957X", Hardcover.normaliseIsbn("0-8044-2957-x"))
        assertNull(Hardcover.normaliseIsbn("9780547928228")) // wrong check digit
        assertNull(Hardcover.normaliseIsbn("1234567890123"))
        assertNull(Hardcover.normaliseIsbn("12345"))
        assertNull(Hardcover.normaliseIsbn(""))
        assertNull(Hardcover.normaliseIsbn(null))
    }

    private val link = HardcoverLink(bookId = 7, pages = 300)
    private val none = HardcoverPush(bookId = 7)

    @Test
    fun nothingIsDueWhenWhatWasSentIsStillTrue() {
        val sent = HardcoverPush(1, 2, 150, null, 7)
        assertFalse(HardcoverPlan.needed(link, sent, HardcoverReading(0.5, false)))
        assertFalse(HardcoverPlan.needed(link, sent, HardcoverReading(0.505, false))) // two pages: under 1%
        assertFalse(HardcoverPlan.needed(link, sent, HardcoverReading(0.2, false))) // backwards: nothing
        assertFalse(HardcoverPlan.needed(link, HardcoverPush(1, 3, null, -1.0, 7), HardcoverReading(1.0, true)))
    }

    @Test
    fun aFirstSendAStatusStepForwardNewProgressAndANewRatingAreDue() {
        assertTrue(HardcoverPlan.needed(link, none, HardcoverReading(null, false)))
        assertTrue(HardcoverPlan.needed(link, HardcoverPush(1, 1, null, null, 7), HardcoverReading(0.1, false)))
        assertTrue(HardcoverPlan.needed(link, HardcoverPush(1, 2, 30, null, 7), HardcoverReading(0.6, false)))
        assertTrue(HardcoverPlan.needed(link, HardcoverPush(1, 2, 30, null, 7), HardcoverReading(1.0, true)))
        val rated = link.copy(rating = 4.5)
        assertTrue(HardcoverPlan.needed(rated, HardcoverPush(1, 3, null, -1.0, 7), HardcoverReading(1.0, true), ratingEdited = true))
        assertFalse(HardcoverPlan.needed(rated, HardcoverPush(1, 3, null, 4.5, 7), HardcoverReading(1.0, true)))
        // removing a rating that was sent
        assertTrue(HardcoverPlan.needed(link, HardcoverPush(1, 3, null, 4.0, 7), HardcoverReading(1.0, true), ratingEdited = true))
        // a rating on a book that is not finished waits
        assertFalse(HardcoverPlan.needed(rated, HardcoverPush(1, 2, 150, null, 7), HardcoverReading(0.5, false), ratingEdited = true))
    }

    @Test
    fun statusOnlyMovesForwardAndIgnoredIsNeverTouched() {
        assertTrue(HardcoverPlan.shouldSetStatus(1, 2))
        assertTrue(HardcoverPlan.shouldSetStatus(2, 3))
        assertTrue(HardcoverPlan.shouldSetStatus(4, 2)) // paused, reading again
        assertTrue(HardcoverPlan.shouldSetStatus(5, 2)) // did not finish, reading again
        assertFalse(HardcoverPlan.shouldSetStatus(3, 2)) // Read stays Read: a downgrade would start a spurious re-read
        assertFalse(HardcoverPlan.shouldSetStatus(3, 1))
        assertFalse(HardcoverPlan.shouldSetStatus(2, 2))
        assertFalse(HardcoverPlan.shouldSetStatus(6, 3)) // ignored
    }

    @Test
    fun ratingsAreHalfStepsFromHalfToFive() {
        assertEquals(4.5, HardcoverPlan.cleanRating(4.4))
        assertEquals(5.0, HardcoverPlan.cleanRating(9.0))
        assertEquals(0.5, HardcoverPlan.cleanRating(0.1))
        assertNull(HardcoverPlan.cleanRating(0.0))
        assertNull(HardcoverPlan.cleanRating(null))
    }
}
