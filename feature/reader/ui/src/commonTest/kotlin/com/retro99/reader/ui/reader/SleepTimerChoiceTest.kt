package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** Round 3 (run readaloud-place-keeping-fix3): the sleep timer's choice and its "Pauses in" (findings 8, 9). */
class SleepTimerChoiceTest {

    @Test
    fun `finding 9 - the running timer's choice is marked - after a reopen too`() {
        assertEquals(SleepChip.SHORT, sleepChipFor(remainingMs = 14 * 60_000L, chosenMs = 15 * 60_000L, atChapterEnd = false))
        assertEquals(SleepChip.LONG, sleepChipFor(remainingMs = 10 * 60_000L, chosenMs = 30 * 60_000L, atChapterEnd = false))
        assertEquals(SleepChip.END_OF_CHAPTER, sleepChipFor(remainingMs = null, chosenMs = null, atChapterEnd = true))
        assertEquals(SleepChip.OFF, sleepChipFor(remainingMs = null, chosenMs = null, atChapterEnd = false))
        // The reader's own minutes, or a timer extended since.
        assertEquals(SleepChip.CUSTOM, sleepChipFor(remainingMs = 40 * 60_000L, chosenMs = 45 * 60_000L, atChapterEnd = false))
        assertEquals(SleepChip.CUSTOM, sleepChipFor(remainingMs = 5 * 60_000L, chosenMs = null, atChapterEnd = false))
    }

    @Test
    fun `finding 8 - End of ch says it pauses when the chapter ends`() {
        assertEquals(600_000L, sleepPausesInMs(sleepRemainingMs = null, atChapterEnd = true, remainingInChapterMs = 600_000L))
        assertEquals(840_000L, sleepPausesInMs(sleepRemainingMs = 840_000L, atChapterEnd = false, remainingInChapterMs = 600_000L))
    }
}
