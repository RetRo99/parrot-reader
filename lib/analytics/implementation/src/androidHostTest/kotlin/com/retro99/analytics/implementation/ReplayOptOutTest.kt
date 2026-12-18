package com.retro99.analytics.implementation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Usage sharing off means no recording (owner, 2026-11-18). On Android the replay is configured inside PostHog's setup
 * and stopped by its optOut, so the two calls PostHogClient makes are what is pinned here.
 */
class ReplayOptOutTest {
    private val sdk = RecordingPostHogSdk()
    private var created = 0
    private val client = PostHogClient("phc_test", "android", { created++; sdk })

    @Test
    fun `with usage sharing off from the start no replay is ever set up`() {
        client.applyConsent(false)
        client.capture("app_open", emptyMap())
        assertEquals(0, created)
        assertEquals(emptyList(), sdk.calls)
    }

    @Test
    fun `turning usage sharing off mid session opts the SDK out and a later on opts it in`() {
        client.applyConsent(true)
        client.applyConsent(false)
        assertEquals("optOut", sdk.calls.last())
        client.applyConsent(true)
        assertEquals("optIn", sdk.calls.last())
        assertEquals(1, sdk.calls.count { it.startsWith("setup") })
    }

    @Test
    fun `the SDK wrapper hands the opt out to PostHog and builds the replay config only where recordsSessions says so`() {
        val sdkSource = File("src/postHogKmp/kotlin/com/retro99/analytics/implementation/PostHogKmpSdk.kt").readText()
        assertTrue("PostHog.optOut()\n        afterOptOut()" in sdkSource)
        assertTrue("PostHog.optIn()\n        afterOptIn()" in sdkSource)
        assertTrue("if (recordsSessions(analyticsPlatform, isInternalDevice))" in sdkSource)
    }
}
