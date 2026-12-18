package com.retro99.base

import kotlin.test.Test
import kotlin.test.assertEquals

class FormattingTest {
    @Test
    fun percentFloorsAndClamps() {
        assertEquals(71, progressPercentOf(0.716))
        assertEquals(99, progressPercentOf(0.996))
        assertEquals(0, progressPercentOf(null))
        assertEquals(0, progressPercentOf(-0.2))
        assertEquals(100, progressPercentOf(1.4))
    }

    @Test
    fun clockShowsHoursOnlyWhenThereAreHours() {
        assertEquals("4:12:08", formatClockTime(15_128_000))
        assertEquals("1:00:00", formatClockTime(3_600_000))
        assertEquals("59:59", formatClockTime(3_599_999))
        assertEquals("3:05", formatClockTime(185_000))
        assertEquals("0:00", formatClockTime(-1))
    }

    @Test
    fun byteSizesUseBinaryUnitsWithOneDecimal() {
        val cases = listOf(
            -1L to "0 B",
            0L to "0 B",
            1L to "1 B",
            1_023L to "1023 B",
            1_024L to "1 KB",
            1_234L to "1.2 KB",
            1_536L to "1.5 KB",
            940_000L to "918 KB",
            // Rounds to a megabyte, so it is one: never "1024 KB".
            1_048_575L to "1 MB",
            2_450_000L to "2.3 MB",
            24_800_000L to "23.7 MB",
            // The catalogue's 200 MiB file limit and the 256 MiB prepared-audio budget read whole.
            209_715_200L to "200 MB",
            268_435_456L to "256 MB",
            1_073_741_824L to "1 GB",
            3_800_000_000L to "3.5 GB",
        )
        cases.forEach { (bytes, expected) -> assertEquals(expected, formatByteSize(bytes), "formatByteSize($bytes)") }
    }

    @Test
    fun `a measured time left rounds down and says hours from the hour`() {
        assertEquals(TimeLeft.UnderMinute, timeLeftOfMs(59_999))
        assertEquals(TimeLeft.UnderMinute, timeLeftOfMs(-5))
        assertEquals(TimeLeft.Minutes(1), timeLeftOfMs(60_000))
        assertEquals(TimeLeft.Minutes(59), timeLeftOfMs(3_599_999))
        assertEquals(TimeLeft.Hours(1, 0), timeLeftOfMs(3_600_000))
        assertEquals(TimeLeft.Hours(2, 5), timeLeftOf(125))
    }

    @Test
    fun `a playback speed reads as its hundredths without trailing zeros`() {
        assertEquals("1", formatPlaybackRate(1.0))
        assertEquals("2", formatPlaybackRate(2.0f.toDouble()))
        assertEquals("1.25", formatPlaybackRate(1.25))
        assertEquals("0.8", formatPlaybackRate(0.8f.toDouble()))
        assertEquals("1.15", formatPlaybackRate(1.1500001))
    }
}
