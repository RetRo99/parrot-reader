package com.retro99.reader.ui.reader

import com.retro99.base.TimeLeft
import com.retro99.base.timeLeftOf
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The design's estimate wording: `<time>` is "under a minute", "about <n> min" or
 * "about <n> h <m> min", and `<size>` is "kB/MB with one decimal under 10 MB".
 *
 * The one decimal is the design's prose (PREPARE_PROMPT.md, "Estimates"), which the board
 * `prep-idle-night` does not follow — it shows a whole "7 MB" where `prep-ready-night`
 * shows "7.1 MB" for the same chapter. The prose is built, so the row's two sizes agree
 * instead of looking like the contradiction the design set out to remove.
 */
class PreparedChapterEstimateFormatTest {

    // --- the size label --------------------------------------------------------------

    @Test fun `under a megabyte is whole kilobytes`() {
        assertEquals("210 KB", preparedChapterEstimateSizeLabel(219_000))
    }

    @Test fun `a very small chapter never says zero`() {
        assertEquals("10 KB", preparedChapterEstimateSizeLabel(1))
    }

    @Test fun `just under a megabyte is still kilobytes`() {
        assertEquals("970 KB", preparedChapterEstimateSizeLabel(994_000))
    }

    @Test fun `a megabyte takes one decimal`() {
        assertEquals("1.5 MB", preparedChapterEstimateSizeLabel(1_572_864))
    }

    @Test fun `the board's chapter reads the same as its stored size does`() {
        // The Ready row writes this chapter's stored size with the same formatter: "6.8 MB".
        assertEquals("6.8 MB", preparedChapterEstimateSizeLabel(7_100_000))
    }

    @Test fun `one decimal right up to ten megabytes`() {
        assertEquals("9.9 MB", preparedChapterEstimateSizeLabel(10_380_000))
    }

    @Test fun `ten megabytes and above drop the decimal`() {
        assertEquals("10 MB", preparedChapterEstimateSizeLabel(10_485_760))
    }

    @Test fun `a large chapter is whole megabytes`() {
        assertEquals("13 MB", preparedChapterEstimateSizeLabel(13_400_000))
    }

    @Test fun `rounding up to ten megabytes drops the decimal too`() {
        // 9.96 MB rounds to 10.0, which must not print as "10.0 MB".
        assertEquals("10 MB", preparedChapterEstimateSizeLabel(10_443_571))
    }

    // --- the time label, shared with the time left while preparing --------------------

    @Test fun `under three quarters of a minute is under a minute`() {
        assertEquals(TimeLeft.UnderMinute, timeLeftOf(roundedMinutes(44_000)))
    }

    @Test fun `a minute is a minute`() {
        assertEquals(TimeLeft.Minutes(1), timeLeftOf(roundedMinutes(60_000)))
    }

    @Test fun `ten minutes - as the boards show`() {
        assertEquals(TimeLeft.Minutes(10), timeLeftOf(roundedMinutes(600_000)))
    }

    @Test fun `an hour is said in hours and minutes`() {
        assertEquals(TimeLeft.Hours(1, 0), timeLeftOf(60))
    }

    @Test fun `an hour and a half`() {
        assertEquals(TimeLeft.Hours(1, 30), timeLeftOf(90))
    }

    @Test fun `zero minutes is under a minute - never "about 0 min"`() {
        assertEquals(TimeLeft.UnderMinute, timeLeftOf(0))
    }

    @Test fun `the time left while preparing uses the very same labels`() {
        assertEquals(timeLeftOf(roundedMinutes(600_000)), preparedTimeLeftLabel(600_000))
    }
}
