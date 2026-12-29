package com.retro99.analytics.api

/** Privacy-safe operational metrics for shared synchronization runs. */
sealed interface SyncAnalyticsEvent : AnalyticsEvent {
    /** One per install per day: the previous day's sync runs, summed (replaces one event per run). */
    data class DailySummary(
        val runCountBucket: String,
        val failedRunCountBucket: String,
        val pushedChangeCountBucket: String,
        val pulledChangeCountBucket: String,
        val destinationCount: Int,
        val maxDurationMs: Long,
    ) : SyncAnalyticsEvent {
        override val name: String = "sync_daily_summary"
        override val parameters: Map<String, Any> = mapOf(
            "run_count_bucket" to runCountBucket,
            "failed_run_count_bucket" to failedRunCountBucket,
            "pushed_change_count_bucket" to pushedChangeCountBucket,
            "pulled_change_count_bucket" to pulledChangeCountBucket,
            "destination_count" to destinationCount,
            "max_duration_ms" to maxDurationMs,
        )
    }
}
