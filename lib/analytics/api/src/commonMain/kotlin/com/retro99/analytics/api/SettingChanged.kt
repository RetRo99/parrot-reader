package com.retro99.analytics.api

/** Which group of settings a `setting_changed` belongs to. */
enum class SettingScope(val value: String) {
    Reader("reader"),
    Tts("tts"),
    App("app"),
    ContinueReading("continue_reading"),
}

/**
 * One saved preference change, sent once the change is stored, never on the attempt.
 *
 * [settingName] must be one the sanitizer lists. [newValue] is the raw value: the sanitizer turns
 * it into a bounded `value_bucket` for that setting and never passes it on. [isEnabled] is for
 * on/off settings.
 */
data class SettingChanged(
    val scope: SettingScope,
    val settingName: String,
    val newValue: String? = null,
    val isEnabled: Boolean? = null,
    val isUndo: Boolean = false,
    val isRetry: Boolean = false,
) : AnalyticsEvent {
    override val name: String = "setting_changed"
    override val parameters: Map<String, Any> = buildMap {
        put("setting_scope", scope.value)
        put("setting_name", settingName)
        newValue?.let { put("new_value", it) }
        isEnabled?.let { put("is_enabled", it) }
        put("is_undo", isUndo)
        put("is_retry", isRetry)
    }
}
