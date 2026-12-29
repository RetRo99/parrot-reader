package com.retro99.sync.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncDailyTotalsTest {
    @Test
    fun runsOnTheSameDayAreSummedAndNothingIsSent() {
        var stored: SyncDailyTotals? = null
        repeat(3) {
            val step = addSyncRun(stored, "2026-12-10", failed = it == 2, pushed = 2, pulled = 1, destinations = 2, durationMs = 100L * (it + 1))
            assertNull(step.finished)
            stored = step.current
        }
        assertEquals(SyncDailyTotals("2026-12-10", 3, 1, 6, 3, 2, 300), stored)
    }

    @Test
    fun theFirstRunOfANewDaySendsTheOldDayAndStartsAFreshOne() {
        val old = SyncDailyTotals("2026-12-09", runs = 7, failedRuns = 1, pushed = 30, pulled = 0, destinations = 1, maxDurationMs = 900)
        val step = addSyncRun(old, "2026-12-10", failed = false, pushed = 1, pulled = 0, destinations = 1, durationMs = 5)
        assertEquals(old, step.finished)
        assertEquals(SyncDailyTotals("2026-12-10", 1, 0, 1, 0, 1, 5), step.current)
        val event = step.finished!!.toEvent()
        assertEquals("sync_daily_summary", event.name)
        assertEquals("six_to_twenty", event.parameters["run_count_bucket"])
        assertEquals("one", event.parameters["failed_run_count_bucket"])
        assertEquals("over_twenty", event.parameters["pushed_change_count_bucket"])
        assertEquals("zero", event.parameters["pulled_change_count_bucket"])
        assertEquals(900L, event.parameters["max_duration_ms"])
    }

    @Test
    fun theRunningDaySurvivesProcessDeathAsText() {
        val totals = SyncDailyTotals("2026-12-10", 4, 1, 5, 6, 2, 777)
        assertEquals(totals, SyncDailyTotals.decode(totals.encode()))
        assertNull(SyncDailyTotals.decode("garbage"))
        assertNull(SyncDailyTotals.decode(null))
    }

    @Test
    fun quotaRefusalsNameTheirLimitAndOtherFailuresNone() {
        assertEquals("cloud_sync_daily", cloudLimitType("P0001: sync_daily_quota_exceeded"))
        assertEquals("cloud_storage", cloudLimitType("cloud_account_storage_limit"))
        assertNull(cloudLimitType("timeout"))
    }

    @Test
    fun bucketsFollowThePlan() {
        assertEquals(
            listOf("zero", "one", "two_to_five", "two_to_five", "six_to_twenty", "six_to_twenty", "over_twenty"),
            listOf(0, 1, 2, 5, 6, 20, 21).map(::countBucket),
        )
    }
}
