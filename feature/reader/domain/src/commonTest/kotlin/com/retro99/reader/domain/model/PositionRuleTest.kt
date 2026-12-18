package com.retro99.reader.domain.model

import com.retro99.database.api.books.PositionRule
import com.retro99.database.api.books.ReadingPlace
import com.retro99.database.api.books.isSamePlace
import com.retro99.database.api.books.positionRule
import com.retro99.sync.domain.ObservedTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The spec's "same place" and its four rules (docs/position-ask-backward-spec.md). */
class PositionRuleTest {

    private fun page(n: Int, href: String = "c12.xhtml", percent: Double = n / 4000.0) =
        ReadingPlace(locatorHref = href, position = n, totalProgression = percent)

    private fun audio(ms: Long, percent: Double? = null) =
        ReadingPlace(locatorHref = "track", bookTimeMs = ms, totalProgression = percent)

    // --- same place ------------------------------------------------------------------------

    @Test
    fun `five blocks apart is the same place - six is not`() {
        assertTrue(isSamePlace(page(3000), page(2995)))
        assertFalse(isSamePlace(page(3000), page(2994)))
    }

    @Test
    fun `blocks count across the whole book - chapter boundaries make no difference`() {
        assertTrue(isSamePlace(page(2000, href = "c11.xhtml"), page(2005, href = "c12.xhtml")))
        assertFalse(isSamePlace(page(2000, href = "c11.xhtml"), page(2006, href = "c12.xhtml")))
    }

    @Test
    fun `example 15 - ten pages back into the previous chapter of a 1200-page book asks`() {
        // 1,200 pages at 2-3 blocks a page: about 3,000 blocks; 10 pages is about 25 blocks, under 1%.
        val a = ReadingPlace(locatorHref = "c12.xhtml", position = 2000, totalProgression = 2000 / 3000.0)
        val b = ReadingPlace(locatorHref = "c11.xhtml", position = 1975, totalProgression = 1975 / 3000.0)
        assertFalse(isSamePlace(a, b))
        assertEquals(PositionRule.Ask, positionRule(a, 1_000, b, 2_000))
    }

    @Test
    fun `59 seconds of book time is the same place - 61 is not`() {
        assertTrue(isSamePlace(audio(600_000), audio(541_000)))
        assertFalse(isSamePlace(audio(600_000), audio(539_000)))
    }

    @Test
    fun `audiobook positions in different tracks are compared in book time`() {
        val endOfTrack3 = ReadingPlace(locatorHref = "track-3.mp3", bookTimeMs = 3_599_000)
        val startOfTrack4 = ReadingPlace(locatorHref = "track-4.mp3", bookTimeMs = 3_630_000)
        val laterInTrack4 = ReadingPlace(locatorHref = "track-4.mp3", bookTimeMs = 3_700_000)
        assertTrue(isSamePlace(endOfTrack3, startOfTrack4))
        assertFalse(isSamePlace(endOfTrack3, laterInTrack4))
    }

    @Test
    fun `a position without page or book time falls back to one percent`() {
        val noPage = ReadingPlace(locatorHref = "c12.xhtml", totalProgression = 0.500)
        assertTrue(isSamePlace(noPage, page(2000, percent = 0.509)))
        assertFalse(isSamePlace(noPage, page(2000, percent = 0.512)))
    }

    @Test
    fun `in a short book five blocks over five percent apart are different places`() {
        assertFalse(isSamePlace(page(10, percent = 0.20), page(15, percent = 0.30)))
        assertTrue(isSamePlace(page(10, percent = 0.20), page(15, percent = 0.25)))
        assertFalse(isSamePlace(page(10, percent = 0.20), page(15, percent = 0.251)))
    }

    @Test
    fun `Lantern Stories - one block a chapter - 25 and 75 percent are different places`() {
        val parrotB = ReadingPlace(locatorHref = "ch2.xhtml", position = 2, totalProgression = 0.25)
        val samsung = ReadingPlace(locatorHref = "ch4.xhtml", position = 4, totalProgression = 0.75)
        assertFalse(isSamePlace(parrotB, samsung))
        assertEquals(PositionRule.MoveToOther, positionRule(parrotB, 1_000, samsung, 2_000))
    }

    @Test
    fun `two blocks and three points apart is still the same place`() {
        assertTrue(isSamePlace(page(10, percent = 0.20), page(12, percent = 0.23)))
        assertEquals(PositionRule.SamePlace, positionRule(page(10, percent = 0.20), 1_000, page(12, percent = 0.23), 2_000))
    }

    @Test
    fun `an offset in one audio file without book time is not a place in the book`() {
        val car = ReadingPlace(locatorHref = "track-7.mp3")
        val phone = ReadingPlace(locatorHref = "track-7.mp3", bookTimeMs = 10_000, totalProgression = 0.4)
        assertFalse(isSamePlace(car, phone))
        assertTrue(isSamePlace(car, car.copy()))
    }

    // --- Android Auto: a file and an offset in it, no book time ---------------------------------

    private fun car(chapter: Int, offsetMs: Long) =
        ReadingPlace(locatorHref = "c$chapter.xhtml", audioOffsetMs = offsetMs, trackIndex = chapter)

    @Test
    fun `two offsets in the same file compare by offset - 30 seconds is the same place - 5 minutes is not`() {
        assertTrue(isSamePlace(car(40, 600_000), car(40, 570_000)))
        assertFalse(isSamePlace(car(40, 600_000), car(40, 300_000)))
        assertEquals(PositionRule.MoveToOther, positionRule(car(40, 300_000), 1_000, car(40, 600_000), 2_000))
        assertEquals(PositionRule.Ask, positionRule(car(40, 600_000), 1_000, car(40, 300_000), 2_000))
    }

    @Test
    fun `offsets in different files are ordered by the file order - never the same place`() {
        assertFalse(isSamePlace(car(40, 3_590_000), car(41, 1_000)))
        assertEquals(PositionRule.MoveToOther, positionRule(car(40, 3_590_000), 1_000, car(41, 1_000), 2_000))
        assertEquals(PositionRule.Ask, positionRule(car(41, 1_000), 1_000, car(40, 3_590_000), 2_000))
    }

    @Test
    fun `a car save and a reader row in the same file compare by offset`() {
        val reader = ReadingPlace(locatorHref = "c40.xhtml", position = 2000, totalProgression = 0.5, audioOffsetMs = 300_000, trackIndex = 3)
        assertEquals(PositionRule.MoveToOther, positionRule(reader, 1_000, car(40, 600_000), 2_000))
    }

    @Test
    fun `a reader row's file index is not trusted across files`() {
        // The reader keeps chapterIndex from an earlier save, so it may name another file than its href.
        val reader = ReadingPlace(locatorHref = "c45.xhtml", position = 2000, totalProgression = 0.5, audioOffsetMs = 300_000, trackIndex = 3)
        assertEquals(PositionRule.Ask, positionRule(reader, 1_000, car(41, 600_000), 2_000))
    }

    // --- the rule ---------------------------------------------------------------------------

    private val mine = page(3600) // 90%
    private val behind = page(120) // 3%
    private val ahead = page(3800) // 95%

    @Test
    fun `the other newer and further ahead moves to it`() {
        assertEquals(PositionRule.MoveToOther, positionRule(mine, 1_000, ahead, 2_000))
    }

    @Test
    fun `this device newer and further ahead keeps it`() {
        assertEquals(PositionRule.KeepThis, positionRule(mine, 2_000, behind, 1_000))
    }

    @Test
    fun `the other newer but further behind asks`() {
        assertEquals(PositionRule.Ask, positionRule(mine, 1_000, behind, 2_000))
    }

    @Test
    fun `this device newer but further behind asks`() {
        assertEquals(PositionRule.Ask, positionRule(mine, 2_000, ahead, 1_000))
    }

    @Test
    fun `a missing reading time on either side asks - in all four combinations`() {
        listOf(ahead, behind).forEach { other ->
            assertEquals(PositionRule.Ask, positionRule(mine, null, other, 2_000), "mine missing, other=$other")
            assertEquals(PositionRule.Ask, positionRule(mine, 2_000, other, null), "other missing, other=$other")
        }
    }

    @Test
    fun `the same place settles whatever the times say`() {
        assertEquals(PositionRule.SamePlace, positionRule(mine, null, page(3595), 2_000))
    }

    @Test
    fun `equal reading times ask`() {
        assertEquals(PositionRule.Ask, positionRule(mine, 1_000, behind, 1_000))
    }

    @Test
    fun `further unknown asks`() {
        assertEquals(PositionRule.Ask, positionRule(ReadingPlace(locatorHref = "track-7.mp3"), 2_000, audio(10_000), 1_000))
    }

    @Test
    fun `example 14 - the other clock an hour behind never moves backward silently`() {
        val hour = 3_600_000L
        val now = 10 * hour
        // B goes back to 3% half an hour after A read, but B's clock says an hour earlier.
        assertEquals(PositionRule.KeepThis, positionRule(mine, now, behind, now + hour / 2 - hour))
        // B reads ahead to 95% after A, with the same slow clock: at worst an extra question.
        assertEquals(PositionRule.Ask, positionRule(mine, now, ahead, now + hour / 2 - hour))
    }

    // --- reading times ---------------------------------------------------------------------

    @Test
    fun `reading times compare observation times when both have one`() {
        val (a, b) = ObservedTime.readingTimes("2026-10-14T10:00:00Z", 5L, "2026-10-14T09:00:00Z", 9L)
        assertTrue(a!! > b!!)
    }

    @Test
    fun `reading times fall back to save timestamps when one observation time is missing`() {
        assertEquals(9L to 5L, ObservedTime.readingTimes(null, 9L, "2026-10-14T09:00:00Z", 5L))
        assertEquals(null to 1_760_000_000_000L, ObservedTime.readingTimes(null, null, "2025-10-09T08:53:20Z", null))
    }
}
