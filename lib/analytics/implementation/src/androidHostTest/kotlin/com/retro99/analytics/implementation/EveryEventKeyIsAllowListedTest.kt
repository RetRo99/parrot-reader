package com.retro99.analytics.implementation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-2200: the sanitizer drops any key it does not list, silently. This reads every main source that defines an
 * AnalyticsEvent and fails when a literal key (`put("key"` or `"key" to`) survives for no plausible value.
 */
class EveryEventKeyIsAllowListedTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    private companion object {
        const val DROPPED = "dropped_on_purpose" // identifier-shaped, so only the key allow list can drop it
    }

    /**
     * Keys the generic sample cannot exercise: a value that must survive, or [DROPPED] (a server address never leaves the device).
     * Value-listed keys carry one value taken from the sanitizer's own list, so renaming it fails the second test.
     * Not covered: a key built from a variable or a helper (`put(name, ...)`); only literal keys are seen.
     */
    private val byDesign: Map<String, Any> = mapOf(
        "endpoint" to DROPPED,
        "setting_name" to "theme", "new_value" to DROPPED, "field" to "email",
        "tts_action" to "controls", "tts_outcome" to "failed", "tts_reason_code" to "player_error",
        "backup_error_category" to "rejected", "backup_scope" to "single", "failed_count_bucket" to "zero",
        "queued_count_bucket" to "zero", "feature_name" to "tts", "media_type" to "ebook",
        "navigation_method" to "toc", "limit_type" to "cloud_storage", "plan" to "plus", "option" to "favorites", "previous_screen" to "reader",
        // Private on purpose (an identifier or free text; tests elsewhere assert they never leave): book_uuid, voice_id, error_message.
        "book_uuid" to DROPPED, "voice_id" to DROPPED, "error_message" to DROPPED,
        "completion_method" to "automatic", "consent_kind" to "account_terms", "content_access" to "on_device",
        "discovery_destination" to "book", "discovery_route" to "library", "end_reason" to "paused",
        "interruption_count_bucket" to "zero", "result_count_bucket" to "zero", "result_position_bucket" to "zero",
        "target_count_bucket" to "zero", "load_kind" to "initial_observation", "observation" to "auth_state",
        "previous_server_type" to "local", "server_type" to "local", "previous_usage_mode" to "reading",
        "usage_mode" to "reading", "usage_action" to "import", "search_scope" to "library", "voice_kind" to "neural",
        "screen_class" to com.retro99.analytics.api.AppScreen.entries.first().screenClass, "screen_name" to "reader", "setting_scope" to "reader",
    )

    @Test
    fun everyKeyAnEventPutsSurvivesTheSanitizerForSomeValue() {
        // Every main source that defines or builds an AnalyticsEvent, and both literal-key forms: put("key" and "key" to.
        val keyForm = Regex("""put\("([a-z][a-z_0-9]*)"|"([a-z][a-z_0-9]*)"\s+to\b""")
        val keys = root.walkTopDown()
            .onEnter { it.name !in setOf("build", ".git", ".claude", "node_modules", "kotlin-js-store") }
            .filter { it.isFile && it.extension == "kt" && "/src/" in it.path && "Test" !in it.path && "/src/debug/" !in it.path }
            .map { it to it.readText() }
            .filter { (_, text) -> "AnalyticsEvent" in text && "override val parameters" in text }
            .flatMap { (_, text) ->
                keyForm.findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
            }
            .toSet() - byDesign.keys
        val samples = listOf<Any>("Ok_value", 1L, 1, true, 0.5f)
        val dropped = keys.filter { key -> samples.none { sanitizeAnalyticsParameters(mapOf(key to it)).isNotEmpty() } }
        assertEquals(emptyList(), dropped.sorted())
    }

    @Test
    fun everyKeyKeptOnlyForListedValuesKeepsAValueTheSanitizerAccepts() {
        byDesign.forEach { (key, value) ->
            val kept = sanitizeAnalyticsParameters(mapOf(key to value))
            if (value == DROPPED) assertEquals(emptyMap(), kept, key) else assertEquals(true, kept.isNotEmpty(), key)
        }
    }
}
