package com.retro99.analytics.implementation

/**
 * Thins what goes to PostHog (QA-BUG-2082, QA-BUG-2083); Firebase still gets every event. In memory, per app run.
 * [filter] returns the properties to send, or null to send nothing. Not thread safe: [PostHogClient] calls it under its lock.
 */
internal class PostHogEventPolicy(private val nowMs: () -> Long) {
    private var lastSync: Pair<String?, Long>? = null
    private val exposed = mutableSetOf<Pair<Any?, Any?>>()
    private var pendingSummary: Map<String, Any>? = null
    private var lastSummarySentAt: Long? = null
    private var lastScreen: Pair<Any?, Long>? = null

    /** Forgets what was sent, so what a user opts back in to is not held back as a repeat of what they opted out of. */
    fun reset() {
        lastSync = null
        exposed.clear()
        pendingSummary = null
        lastSummarySentAt = null
        lastScreen = null
    }

    fun filter(name: String, properties: Map<String, Any>): Map<String, Any>? {
        val now = nowMs()
        return when (name) {
            in ATTEMPT_EVENTS -> null
            "sync_run_completed" -> properties.takeIf { syncDue(properties["result"] as? String, now) }
            "feature_exposed" -> properties.takeIf { exposed.add(properties["feature_name"] to properties["screen"]) }
            "reading_session_summary" -> summary(properties, now)
            "screen_view" -> properties.takeIf { screenDue(properties, now) }
            else -> properties
        }
    }

    private fun syncDue(result: String?, now: Long): Boolean {
        val last = lastSync
        val due = result != "completed" || last == null || last.first != result || now - last.second >= HOUR_MS
        if (due) lastSync = result to now
        return due
    }

    private fun screenDue(properties: Map<String, Any>, now: Long): Boolean {
        val screen = properties["screen_name"]
        val last = lastScreen
        val repeat = last != null && last.first == screen && now - last.second < SCREEN_REPEAT_MS &&
            properties["navigation_method"] != "tab_reselect"
        if (!repeat) lastScreen = screen to now
        return !repeat
    }

    /** Checkpoints are added together and sent every [SUMMARY_MS]; any other end sends the sum at once. */
    private fun summary(properties: Map<String, Any>, now: Long): Map<String, Any>? {
        val merged = pendingSummary?.let { add(it, properties) } ?: properties
        val sentAt = lastSummarySentAt
        val send = properties["end_reason"] != "checkpoint" || sentAt == null || now - sentAt >= SUMMARY_MS
        if (!send) {
            pendingSummary = merged
            return null
        }
        pendingSummary = null
        lastSummarySentAt = now
        return merged
    }

    private fun add(first: Map<String, Any>, second: Map<String, Any>): Map<String, Any> =
        second + first.filterValues { it is Long }.mapValues { (key, value) -> (value as Long) + (second[key] as? Long ?: 0L) }

    private companion object {
        const val HOUR_MS = 3_600_000L
        const val SUMMARY_MS = 600_000L
        const val SCREEN_REPEAT_MS = 60_000L
        val ATTEMPT_EVENTS = setOf(
            "reader_position_save_attempted", "current_book_target_save_attempted", "statistics_load_attempted",
            "server_list_load_attempted", "welcome_action_attempted",
        )
    }
}
