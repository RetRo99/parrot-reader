package com.retro99.analytics.implementation

import com.posthog.PostHog
import com.posthog.PostHogBeforeSend
import com.posthog.PostHogConfig
import com.posthog.internal.PostHogMemoryPreferences
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The privacy page says Parrot stops recording when usage sharing is off. The Android replay hands every frame to the SDK as a
 * "$snapshot" event (PostHogReplayIntegration.kt:816), and the SDK's capture drops everything while opted out (PostHog.kt:789),
 * so no frame is queued. This runs the real core SDK (no network, no flush) and watches what reaches the queue through beforeSend.
 */
class ReplaySnapshotOptOutTest {
    private val queued = mutableListOf<String>()
    private val posthog = PostHog.with(
        PostHogConfig(apiKey = "phc_test", host = "http://127.0.0.1:9").apply {
            cachePreferences = PostHogMemoryPreferences()
            remoteConfig = false
            preloadFeatureFlags = false
            sendFeatureFlagEvent = false
            flushAt = 1000
            flushIntervalSeconds = 3600
            addBeforeSend(PostHogBeforeSend { event -> queued += event.event; event })
        },
    )

    @AfterTest
    fun close() = posthog.close()

    private fun frame() = posthog.capture(
        "\$snapshot",
        properties = mapOf("\$snapshot_data" to listOf(mapOf("type" to 2)), "\$snapshot_source" to "mobile", "\$session_id" to "s1", "\$window_id" to "s1"),
    )

    @Test
    fun aFrameIsQueuedWhileOptedInSoTheWatcherCanSeeOne() {
        frame()
        assertEquals(listOf("\$snapshot"), queued)
    }

    @Test
    fun noFrameIsQueuedAfterTheOptOutAndFramesComeBackAfterTheOptIn() {
        posthog.optOut()
        frame()
        frame()
        assertEquals(emptyList(), queued)
        posthog.optIn()
        frame()
        assertEquals(listOf("\$snapshot"), queued)
    }

    @Test
    fun anOptOutThatIsOnFromTheStartQueuesNoFrameEither() {
        posthog.optOut()
        posthog.capture("app_open")
        frame()
        assertEquals(emptyList(), queued)
    }
}
