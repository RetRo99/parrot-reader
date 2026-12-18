package com.retro99.analytics.implementation

import com.posthog.PostHog
import com.posthog.PostHogConfig
import com.posthog.internal.PostHogMemoryPreferences
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.nio.file.Files.createTempDirectory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * QA-BUG-1180: frames queued before an opt-out were still uploaded at the next flush. This runs the real core SDK against a
 * server on 127.0.0.1 (nothing leaves the machine) and reads what reaches the wire.
 */
class ReplayQueueDroppedOnOptOutTest {
    private val bodies = CopyOnWriteArrayList<String>()
    private val newFrameArrived = CountDownLatch(1)
    private val oldFrameArrived = CountDownLatch(1)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val raw = exchange.requestBody.readBytes()
            val bytes = if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) GZIPInputStream(ByteArrayInputStream(raw)).readBytes() else raw
            val text = bytes.decodeToString()
            bodies += text
            if ("old-frame" in text) oldFrameArrived.countDown()
            if ("new-frame" in text) newFrameArrived.countDown()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        start()
    }
    private val posthog = PostHog.with(
        PostHogConfig(apiKey = "phc_test", host = "http://127.0.0.1:${server.address.port}").apply {
            cachePreferences = PostHogMemoryPreferences()
            remoteConfig = false
            preloadFeatureFlags = false
            sendFeatureFlagEvent = false
            storagePrefix = createTempDirectory("ph-events").toString()
            replayStoragePrefix = createTempDirectory("ph-replay").toString()
            flushAt = 1000
            flushIntervalSeconds = 3600
        },
    )

    @AfterTest
    fun close() {
        posthog.close()
        server.stop(0)
    }

    private fun frame(id: String) = posthog.capture(
        "\$snapshot",
        properties = mapOf("\$snapshot_data" to listOf(mapOf("type" to 2)), "\$snapshot_source" to "mobile", "\$session_id" to "s1", "\$window_id" to id),
    )

    /**
     * QA-BUG-1777 (second cause, see the opt-in below): capture() hands a frame to the SDK's replay executor, and flush() runs on another one, so a flush right after
     * a capture could run before the frame was queued and miss it. Waiting for the replay executor to drain makes the order
     * what the test means: queued, then flushed.
     */
    private fun waitForQueuedFrames() {
        val executor = PostHog::class.java.getDeclaredField("replayExecutor").apply { isAccessible = true }.get(posthog) as java.util.concurrent.ExecutorService
        executor.submit {}.get(10, TimeUnit.SECONDS)
    }

    @Test
    fun aFrameQueuedBeforeAnOptOutIsUploadedByAFlushWhenNothingDropsIt() {
        frame("old-frame")
        waitForQueuedFrames()
        posthog.optOut()
        posthog.flush()
        assertTrue(oldFrameArrived.await(10, TimeUnit.SECONDS), "the watcher saw no upload at all")
    }

    @Test
    fun framesQueuedBeforeAnOptOutAreDroppedAndNeverSent() {
        frame("old-frame")
        waitForQueuedFrames()
        posthog.optOut()
        dropQueuedReplay(posthog)
        posthog.optIn()
        // What ReplayOptOutControl.onOptIn does: without it the opt-out's delete off the caller (a daemon thread, no wait) may
        // run after the new frame is on disk and remove it, since optedInSince still says "opted out" (QA-BUG-1777's flake).
        cancelPendingReplayDrop()
        frame("new-frame")
        waitForQueuedFrames()
        posthog.flush()
        assertTrue(newFrameArrived.await(10, TimeUnit.SECONDS), "the frame recorded after the opt-in never arrived")
        assertFalse(bodies.any { "old-frame" in it }, "a frame queued before the opt-out was uploaded")
        assertEquals(1, bodies.count { "new-frame" in it })
    }
}

class ReplayOptOutControlTest {
    private val calls = mutableListOf<String>()
    private val control = ReplayOptOutControl({ true }, { calls += "stop" }, { calls += "drop" }, { calls += "start" })

    @Test
    fun theSdkFieldsTheDropReachesStillExistAndTheProguardRuleKeepsThem() {
        PostHog::class.java.getDeclaredField("replayQueue")
        PostHog::class.java.getDeclaredField("replayExecutor")
        PostHog::class.java.getDeclaredField("sessionReplayHandler")
        Class.forName("com.posthog.kmp.PostHog_jvmCommonKt").getMethod("getPostHogInstance")
        Class.forName("com.posthog.android.replay.PostHogReplayQueue").getDeclaredField("innerQueue")
        Class.forName("com.posthog.internal.PostHogQueue").run {
            getDeclaredField("deque")
            getDeclaredField("dequeLock")
        }
        Class.forName("com.posthog.internal.PostHogRemoteConfig").getDeclaredField("api")
        Class.forName("com.posthog.internal.PostHogApi").getDeclaredField("client")
        val rules = java.io.File("../../../androidApp/proguard-rules.pro").readText()
        assertTrue("private ** replayQueue;" in rules && "private ** replayExecutor;" in rules)
        assertTrue("private ** sessionReplayHandler;" in rules, "the proguard rule for the recorder handler field is missing")
        assertTrue("class com.posthog.android.replay.PostHogReplayQueue" in rules && "private ** innerQueue;" in rules)
        assertTrue("class com.posthog.internal.PostHogQueue" in rules && "private ** deque;" in rules && "private ** dequeLock;" in rules)
        assertTrue("class com.posthog.internal.PostHogRemoteConfig" in rules && "private ** api;" in rules, "the proguard rule for the upload gate's api field is missing")
        assertTrue("class com.posthog.internal.PostHogApi" in rules && "private ** client;" in rules, "the proguard rule for the upload gate's client field is missing")
        assertTrue("-keep class com.posthog.kmp.PostHog_jvmCommonKt" in rules && "getPostHogInstance();" in rules)
    }

    @Test
    fun theOptOutAndTheOptInEachLogWhatTheyDidToTheRecorder() {
        val lines = mutableListOf<String>()
        var running = true
        val control = ReplayOptOutControl({ running }, { running = false }, {}, { running = true }, log = { lines += it })
        control.onOptIn()
        control.onOptOut()
        control.onOptIn()
        assertTrue(lines.any { "replay opt-in" in it && "nothing to restart" in it }, "no opt-in line for an opt-in with no stopped recorder: $lines")
        assertTrue(lines.any { "replay opt-out" in it && "recorder running=true" in it }, "no opt-out line saying the recorder was running: $lines")
        assertTrue(lines.any { "replay opt-in" in it && "recorder restarted" in it }, "no opt-in line for the restart: $lines")
    }

    @Test
    fun anOptOutStopsTheRecorderBeforeItDropsTheQueue() {
        control.onOptOut()
        assertEquals(listOf("stop", "drop"), calls)
    }

    @Test
    fun anOptInDoesNotStartARecorderThatWasNeverRunning() {
        val idle = ReplayOptOutControl({ false }, { calls += "stop" }, { calls += "drop" }, { calls += "start" })
        idle.onOptOut()
        idle.onOptIn()
        assertEquals(listOf("stop", "drop"), calls)
    }

    @Test
    fun anOptInStartsTheRecorderOnlyIfTheOptOutStoppedIt() {
        control.onOptIn()
        assertEquals(emptyList(), calls)
        control.onOptOut()
        control.onOptIn()
        control.onOptIn()
        assertEquals(listOf("stop", "drop", "start"), calls)
    }
}
