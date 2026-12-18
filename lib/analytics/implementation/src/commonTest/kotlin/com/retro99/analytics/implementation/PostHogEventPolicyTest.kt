package com.retro99.analytics.implementation

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-2082 and QA-BUG-2083: what PostHog is sent, thinned (Firebase is not touched by it). */
class PostHogEventPolicyTest {
    private val sdk = RecordingPostHogSdk()
    private var now = 0L
    private val client = PostHogClient("phc_test", "android", { sdk }, nowMs = { now }).also { it.applyConsent(true) }

    private fun sent(name: String) = sdk.calls.count { it.startsWith("capture $name ") }
    private fun screens() = sdk.calls.count { it.startsWith("screen ") }

    private fun sync(result: String) = client.capture("sync_run_completed", mapOf("result" to result))
    private fun summary(reason: String, reading: Long = 1000L) = client.capture(
        "reading_session_summary",
        mapOf("reading_duration_ms" to reading, "foreground_duration_ms" to reading, "end_reason" to reason),
    )

    @Test
    fun `a repeated completed sync is sent once an hour`() {
        sync("completed"); now += 60_000; sync("completed"); now += 60_000; sync("completed")
        assertEquals(1, sent("sync_run_completed"))
        now += 3_600_000; sync("completed")
        assertEquals(2, sent("sync_run_completed"))
    }

    @Test
    fun `a sync that fails or changes result is always sent`() {
        sync("completed"); sync("failed"); sync("failed"); sync("offline"); sync("completed")
        assertEquals(5, sent("sync_run_completed"))
    }

    @Test
    fun `a feature exposure is sent once per feature and screen`() {
        val book = mapOf("feature_name" to "x", "screen" to "book_detail")
        client.capture("feature_exposed", book)
        client.capture("feature_exposed", book)
        client.capture("feature_exposed", mapOf("feature_name" to "x", "screen" to "series"))
        client.capture("feature_exposed", mapOf("feature_name" to "y", "screen" to "book_detail"))
        assertEquals(3, sent("feature_exposed"))
    }

    @Test
    fun `checkpoint summaries are merged into one event every ten minutes`() {
        repeat(5) { summary("checkpoint"); now += 60_000 }
        assertEquals(1, sent("reading_session_summary"))
        now += 600_000; summary("checkpoint")
        assertEquals(2, sent("reading_session_summary"))
    }

    @Test
    fun `a session end sends at once and carries the merged durations`() {
        summary("checkpoint", 1000); summary("checkpoint", 2000); summary("checkpoint", 4000)
        summary("background", 8000)
        val last = sdk.calls.last { it.startsWith("capture reading_session_summary ") }
        assertEquals(true, "reading_duration_ms=14000" in last && "end_reason=background" in last, last)
    }

    @Test
    fun `the same screen again within a minute is dropped but another one and a reselect are not`() {
        fun view(name: String, method: String = "open") =
            client.capture("screen_view", mapOf("screen_name" to name, "navigation_method" to method))
        view("home"); now += 10_000; view("home")
        assertEquals(1, screens())
        view("reader"); view("home")
        assertEquals(3, screens())
        view("home", "tab_reselect")
        assertEquals(4, screens())
        now += 61_000; view("home")
        assertEquals(5, screens())
    }

    @Test
    fun `an attempt event is not sent but its result events are`() {
        listOf(
            "reader_position_save_attempted", "current_book_target_save_attempted", "statistics_load_attempted",
            "server_list_load_attempted", "welcome_action_attempted",
        ).forEach { client.capture(it, emptyMap()) }
        client.capture("reader_position_save_succeeded", emptyMap())
        client.capture("book_opened", emptyMap())
        assertEquals(0, sdk.calls.count { it.contains("_attempted") })
        assertEquals(1, sent("reader_position_save_succeeded"))
        assertEquals(1, sent("book_opened"))
    }

    @Test
    fun `after an opt-out and an opt-in the same events are sent again at once`() {
        val book = mapOf("feature_name" to "x", "screen" to "book_detail")
        val screen = mapOf("screen_name" to "reader")
        sync("completed"); client.capture("feature_exposed", book); client.capture("screen_view", screen)
        client.applyConsent(false); client.applyConsent(true)
        sync("completed"); client.capture("feature_exposed", book); client.capture("screen_view", screen)
        assertEquals(2, sent("sync_run_completed"))
        assertEquals(2, sent("feature_exposed"))
        assertEquals(2, screens())
    }

    @Test
    fun `a sign-out reset also starts the thinning over`() {
        val book = mapOf("feature_name" to "x", "screen" to "book_detail")
        client.identify("user-1")
        client.capture("feature_exposed", book)
        client.identify(null)
        client.capture("feature_exposed", book)
        assertEquals(2, sent("feature_exposed"))
    }
}
