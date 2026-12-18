package com.retro99.base

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class CalendarDateLabelTest {
    @Test
    fun `recent date labels use calendar days in the local timezone`() {
        // Given
        val now = Instant.parse("2026-10-01T22:30:00Z").toEpochMilliseconds()
        // When / Then: it is already October 2 in Ljubljana.
        assertEquals(CalendarDateLabel.Today,
            calendarDateLabel("2026-10-02", now, "Europe/Ljubljana"))
        assertEquals(CalendarDateLabel.Today,
            calendarDateLabel("2026-10-02T12:30:00", now, "Europe/Ljubljana"))
        assertEquals(CalendarDateLabel.Yesterday,
            calendarDateLabel("2026-10-01T20:00:00Z", now, "Europe/Ljubljana"))
        assertEquals(CalendarDateLabel.Today,
            calendarDateLabel("2026-10-01T23:00:00+02:00", now, "UTC"))
    }

    @Test
    fun `yesterday remains yesterday across the daylight saving change`() {
        // Given: 25 hours later, but only one calendar day later.
        val now = Instant.parse("2026-10-25T12:00:00Z").toEpochMilliseconds()
        // When
        val label = calendarDateLabel("2026-10-24T11:00:00Z", now, "Europe/Ljubljana")
        // Then
        assertEquals(CalendarDateLabel.Yesterday, label)
    }

    @Test
    fun `missing and invalid dates are hidden instead of showing raw ISO text`() {
        // Given / When / Then
        assertNull(calendarDateLabel(null))
        assertNull(calendarDateLabel(""))
        assertNull(calendarDateLabel("not-a-date"))
        assertNull(calendarDateLabel("2026-02-30"))
    }

    @Test
    fun `a day and a bit ago is yesterday or two days never one day`() {
        val now = kotlin.time.Instant.parse("2026-10-25T00:30:00Z").toEpochMilliseconds()
        val hour = 3_600_000L
        // 25 hours back is two calendar days back here.
        assertEquals(TimeAgo.Days(2), timeAgo(now - 25 * hour, now, "UTC"))
        assertEquals(TimeAgo.Yesterday, timeAgo(now - 24 * hour - 10 * 60_000, now + 12 * hour, "UTC"))
        assertEquals(TimeAgo.Hours(23), timeAgo(now - 23 * hour, now, "UTC"))
    }

    @Test
    fun `over 24 hours ago on a 25 hour day is still hours ago`() {
        // Given: clocks go back on 2026-10-25 in Ljubljana; 00:10 to 23:40 local is 24.5 hours.
        val then = Instant.parse("2026-10-24T22:10:00Z").toEpochMilliseconds()
        val now = Instant.parse("2026-10-25T22:40:00Z").toEpochMilliseconds()
        // When / Then
        assertEquals(TimeAgo.Hours(24), timeAgo(then, now, "Europe/Ljubljana"))
    }

    @Test
    fun `this year is the local year on new years eve`() {
        // Given: already 2027 in UTC, still 2026 in Los Angeles.
        val then = Instant.parse("2026-12-20T20:00:00Z").toEpochMilliseconds()
        val now = Instant.parse("2027-01-01T00:30:00Z").toEpochMilliseconds()
        // When
        val ago = timeAgo(then, now, "America/Los_Angeles")
        // Then
        assertEquals(false, "2026" in (ago as TimeAgo.OnDate).date)
    }

    @Test
    fun `a recent date drops this year and keeps another`() {
        val now = Instant.parse("2026-10-25T12:00:00Z").toEpochMilliseconds()
        val thisYear = formatRecentDate(Instant.parse("2026-10-14T12:00:00Z").toEpochMilliseconds(), now, "UTC")
        val lastYear = formatRecentDate(Instant.parse("2025-10-14T12:00:00Z").toEpochMilliseconds(), now, "UTC")
        assertEquals(false, "2026" in thisYear)
        assertEquals(true, "14" in thisYear)
        assertEquals(true, "2025" in lastYear)
        assertEquals(CalendarDateLabel.Yesterday, calendarDateLabel(now - 86_400_000L, now, "UTC"))
    }
}
