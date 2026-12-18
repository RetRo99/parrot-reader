package com.retro99.analytics.api

/** The smaller features `feature_used` names. Values match `feature_exposed` where both exist. */
enum class FeatureName(val value: String) {
    Bookmarks("bookmarks"),
    Highlights("highlights"),
    SavedWords("saved_words"),
    Dictionary("dictionary"),
    SleepTimer("sleep_timer"),
    AudioOnlyMode("audio_only_mode"),
    Favorites("favorites"),
    OfflineCopy("offline_copy"),
    CustomFonts("custom_fonts"),
    LibraryFilter("library_filter"),
    LibrarySort("library_sort"),
    LibraryViewMode("library_view_mode"),
    SourceFilter("source_filter"),
    StatisticsPeriod("statistics_period"),
    StatisticsDetail("statistics_detail"),
    ContinueReading("continue_reading"),
    DiagnosticsLogs("diagnostics_logs"),
}

/** What was done with the feature. */
enum class FeatureAction(val value: String) {
    Added("added"),
    Removed("removed"),
    Opened("opened"),
    Started("started"),
    Cancelled("cancelled"),
    Enabled("enabled"),
    Disabled("disabled"),
    Changed("changed"),
    Imported("imported"),
    Cleared("cleared"),
    Shared("shared"),
    LookedUp("looked_up"),
}

/**
 * One use of a smaller feature. [option] is a bounded choice (a sort order, a statistics period,
 * a sleep timer length bucket); the sanitizer drops any value it does not list.
 */
data class FeatureUsed(
    val feature: FeatureName,
    val action: FeatureAction,
    val screen: AppScreen,
    val option: String? = null,
    val mediaType: String? = null,
) : AnalyticsEvent {
    override val name: String = "feature_used"
    override val parameters: Map<String, Any> = buildMap {
        put("feature_name", feature.value)
        put("action", action.value)
        put("screen", screen.value)
        option?.let { put("option", it) }
        mediaType?.let { put("media_type", it) }
    }
}
