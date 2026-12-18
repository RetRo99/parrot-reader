package com.retro99.reader.ui.tts

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.assertEquals
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtsAutomaticPreparationStatusTest {
    private val zone = TimeZone.of("America/Los_Angeles")

    @Test
    fun `last-night status includes the evening run through noon and then expires`() {
        val completed = localTime(2026, 10, 12, 20, 0)

        assertTrue(isAutomaticCompletionLastNight(completed, localTime(2026, 10, 13, 8, 0), zone))
        assertTrue(isAutomaticCompletionLastNight(completed, localTime(2026, 10, 13, 12, 0), zone))
        assertFalse(isAutomaticCompletionLastNight(completed, localTime(2026, 10, 13, 12, 1), zone))
    }

    @Test
    fun `only completions from 18 through 06 qualify in local time`() {
        assertFalse(isAutomaticCompletionLastNight(localTime(2026, 10, 12, 17, 59), localTime(2026, 10, 13, 8, 0), zone))
        assertTrue(isAutomaticCompletionLastNight(localTime(2026, 10, 13, 6, 0), localTime(2026, 10, 13, 8, 0), zone))
        assertFalse(isAutomaticCompletionLastNight(localTime(2026, 10, 13, 6, 1), localTime(2026, 10, 13, 8, 0), zone))
    }

    @Test
    fun `a completion from 18 belongs to the night of the next day`() {
        assertEquals("2026-10-13", automaticPreparationNightKey(localTime(2026, 10, 12, 18, 0), zone))
        assertEquals("2026-10-12", automaticPreparationNightKey(localTime(2026, 10, 12, 17, 59), zone))
        assertEquals("2026-10-13", automaticPreparationNightKey(localTime(2026, 10, 13, 5, 0), zone))
    }

    private fun localTime(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime(year, month, day, hour, minute).toInstant(zone).toEpochMilliseconds()
}
