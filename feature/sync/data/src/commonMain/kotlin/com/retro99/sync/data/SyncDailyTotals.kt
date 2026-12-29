package com.retro99.sync.data

import com.retro99.analytics.api.BillingAnalyticsEvent
import com.retro99.analytics.api.SyncAnalyticsEvent

/** One local day of sync runs, summed. Pure; [SyncDataRepository] persists [encode] so process death loses nothing. */
data class SyncDailyTotals(
    val day: String,
    val runs: Int = 0,
    val failedRuns: Int = 0,
    val pushed: Int = 0,
    val pulled: Int = 0,
    val destinations: Int = 0,
    val maxDurationMs: Long = 0,
    /** Limit types already sent as `limit_reached` today: a blocked install retries all day, one event is enough. */
    val limitsSent: Set<String> = emptySet(),
) {
    fun plus(failed: Boolean, pushed: Int, pulled: Int, destinations: Int, durationMs: Long) = copy(
        runs = runs + 1,
        failedRuns = failedRuns + if (failed) 1 else 0,
        pushed = this.pushed + pushed,
        pulled = this.pulled + pulled,
        destinations = maxOf(this.destinations, destinations),
        maxDurationMs = maxOf(maxDurationMs, durationMs),
    )

    fun toEvent() = SyncAnalyticsEvent.DailySummary(
        runCountBucket = countBucket(runs),
        failedRunCountBucket = countBucket(failedRuns),
        pushedChangeCountBucket = countBucket(pushed),
        pulledChangeCountBucket = countBucket(pulled),
        destinationCount = destinations,
        maxDurationMs = maxDurationMs,
    )

    fun encode() = listOf(day, runs, failedRuns, pushed, pulled, destinations, maxDurationMs, limitsSent.joinToString(","))
        .joinToString("|")

    companion object {
        fun decode(text: String?): SyncDailyTotals? {
            val p = text?.split("|") ?: return null
            if (p.size != 7 && p.size != 8) return null // 7 parts: written before limitsSent existed
            return SyncDailyTotals(
                p[0], p[1].toIntOrNull() ?: return null, p[2].toIntOrNull() ?: return null,
                p[3].toIntOrNull() ?: return null, p[4].toIntOrNull() ?: return null,
                p[5].toIntOrNull() ?: return null, p[6].toLongOrNull() ?: return null,
                p.getOrNull(7)?.split(",")?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
            )
        }
    }
}

/** The quota a Parrot Cloud sync refusal names (the server's P0001 messages), or null when it is not a quota refusal. */
internal fun cloudLimitType(message: String): String? = when {
    "sync_daily_quota_exceeded" in message -> BillingAnalyticsEvent.LimitReached.CLOUD_SYNC_DAILY
    "cloud_account_storage_limit" in message -> BillingAnalyticsEvent.LimitReached.CLOUD_STORAGE
    else -> null
}

internal fun countBucket(n: Int) = when {
    n <= 0 -> "zero"
    n == 1 -> "one"
    n <= 5 -> "two_to_five"
    n <= 20 -> "six_to_twenty"
    else -> "over_twenty"
}

data class SyncDailyStep(val finished: SyncDailyTotals?, val current: SyncDailyTotals)

/**
 * Adds a run to [stored]. A day is sent only when a later day has a run. When [stored] is from an earlier day it comes back as `finished` (to send)
 * and a new day starts with this run.
 */
fun addSyncRun(
    stored: SyncDailyTotals?,
    today: String,
    failed: Boolean,
    pushed: Int,
    pulled: Int,
    destinations: Int,
    durationMs: Long,
): SyncDailyStep {
    val finished = stored?.takeIf { it.day != today }
    val current = stored?.takeIf { it.day == today } ?: SyncDailyTotals(today)
    return SyncDailyStep(finished, current.plus(failed, pushed, pulled, destinations, durationMs))
}
