package com.retro99.analytics.implementation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Web replay is off (owner decision, 2026-11-18, round 3): a web recording of a Compose canvas shows an empty canvas and
 * clicks, and remote config would let the server switch capture on. The lockdown is a JS block no host test runs, so
 * its lines are pinned by source.
 */
class WebReplayLockDownPinTest {
    private val lockDown = File("../../../web/analytics/src/wasmJsMain/kotlin/com/retro99/analytics/implementation/PostHogJsLockDown.kt").readText()

    @Test
    fun recordingIsForcedOff() {
        assertTrue("disable_session_recording: true" in lockDown)
        assertTrue("startSessionRecording" !in lockDown)
    }

    @Test
    fun remoteConfigStaysDisabled() {
        assertTrue("advanced_disable_flags: true" in lockDown)
        assertTrue("advanced_disable_feature_flags" !in lockDown)
        assertTrue("recordsSessions(" !in lockDown && "WebReplayPolicy" !in lockDown)
    }

    @Test
    fun theRestOfTheLockdownStays() {
        listOf("capture_pageview: false", "autocapture: false", "disable_surveys: true", "capture_heatmaps: false", "capture_dead_clicks: false", "capture_performance: false")
            .forEach { assertTrue(it in lockDown, it) }
    }
}
