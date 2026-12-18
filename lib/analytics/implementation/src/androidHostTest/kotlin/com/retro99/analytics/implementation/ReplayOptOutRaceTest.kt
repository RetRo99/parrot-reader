package com.retro99.analytics.implementation

import android.app.Application
import com.posthog.PostHog
import com.posthog.PostHogConfig
import com.posthog.PostHogEvent
import com.posthog.PostHogInterface
import com.posthog.android.PostHogAndroidConfig
import com.posthog.internal.PostHogMemoryPreferences
import com.posthog.internal.PostHogQueueInterface
import com.posthog.internal.PostHogSessionManager
import com.posthog.internal.replay.PostHogSessionReplayHandler
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files.createTempDirectory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * QA-BUG-1180 round 2. Runs the real core SDK, with the Android config (so the replay queue is the Android wrapper with its
 * buffer, as in the app), against a server on 127.0.0.1 only: nothing leaves the machine. [productionPostHogSdk] is the
 * wiring the app uses: posthog-kmp holds a secondary instance from PostHogAndroid.with, not the PostHog companion.
 */
class ReplayOptOutRaceTest {
    /** [started] is when the request reached the server, [nanos] when its body was read. */
    private class Arrival(val started: Long, val nanos: Long, val body: String)

    @Volatile
    private var hold: CountDownLatch? = null

    @Volatile
    private var holdTaggedResponse: (Arrival) -> CountDownLatch? = { null }

    private val arrivals = CopyOnWriteArrayList<Arrival>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val started = System.nanoTime()
            val raw = exchange.requestBody.readBytes()
            val bytes = if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) GZIPInputStream(ByteArrayInputStream(raw)).readBytes() else raw
            val arrival = Arrival(started, System.nanoTime(), bytes.decodeToString())
            arrivals += arrival
            val responseHold = hold ?: holdTaggedResponse(arrival)
            responseHold?.await(10, TimeUnit.SECONDS) // a slow network: the upload is on the wire, the replay thread waits for the answer
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        start()
    }
    private val opened = mutableListOf<PostHogInterface>()
    private val application: Application = run {
        val field = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        (field.get(null) as sun.misc.Unsafe).allocateInstance(Application::class.java) as Application
    }

    /** The gate production puts in the SDK after each setup (PostHogKmpSdk.afterSetup); the tests that run the production wiring share it. */
    private val replayGate = ReplayUploadGate()

    private fun newInstance(batchSize: Int = 50, gate: ReplayUploadGate? = replayGate): PostHogInterface = PostHog.with(
        PostHogAndroidConfig(apiKey = "phc_test", host = "http://127.0.0.1:${server.address.port}").apply {
            cachePreferences = PostHogMemoryPreferences()
            remoteConfig = false
            preloadFeatureFlags = false
            sendFeatureFlagEvent = false
            storagePrefix = createTempDirectory("ph-events").toString()
            replayStoragePrefix = createTempDirectory("ph-replay").toString()
            maxBatchSize = batchSize
            flushAt = 1000
            flushIntervalSeconds = 3600
        },
    ).also {
        opened += it
        gate?.install(it)
    }

    @AfterTest
    fun close() {
        setKmpInstance(null)
        opened.forEach { it.close() }
        server.stop(0)
    }

    private fun frame(posthog: PostHogInterface, id: String) = posthog.capture(
        "\$snapshot",
        properties = mapOf("\$snapshot_data" to listOf(mapOf("type" to 2)), "\$snapshot_source" to "mobile", "\$session_id" to "s1", "\$window_id" to id),
    )

    private fun replayExecutor(posthog: PostHogInterface) =
        PostHog::class.java.getDeclaredField("replayExecutor").apply { isAccessible = true }.get(posthog) as ExecutorService

    /** Returns once every task already queued on the replay thread has finished. */
    private fun drain(posthog: PostHogInterface) {
        replayExecutor(posthog).submit {}.get(10, TimeUnit.SECONDS)
    }

    /** Returns once every task already queued for the analytics events (a separate thread from the replay's) has finished. */
    private fun drainEvents(posthog: PostHogInterface) {
        (PostHog::class.java.getDeclaredField("queueExecutor").apply { isAccessible = true }.get(posthog) as ExecutorService).submit {}.get(10, TimeUnit.SECONDS)
    }

    /** Installs [posthog] where posthog-kmp keeps the instance PostHogAndroid.with built, which is what its optOut reaches. */
    private fun setKmpInstance(posthog: PostHogInterface?) {
        Class.forName("com.posthog.kmp.PostHog_jvmCommonKt")
            .getMethod("setPostHogInstance", PostHogInterface::class.java)
            .invoke(null, posthog)
    }

    private fun reached(id: String) = arrivals.filter { id in it.body }

    @Test
    fun theFallbackSendsNothingWhenTheReflectionFails() {
        val real = newInstance()
        // Not a PostHog object, so reading the private replayQueue of it throws: the fallback runs.
        val wrapped = object : PostHogInterface by real {}
        frame(real, "old-frame")
        drain(real)
        val lines = CopyOnWriteArrayList<String>()
        real.optOut()
        dropQueuedReplay(wrapped, log = { lines += it })
        real.flush()
        drain(real)
        assertFalse(arrivals.any { "old-frame" in it.body }, "a frame queued before the opt-out was uploaded")
        // The delete off the caller holds the flushes until it has run: a flush before that sends nothing (a loaded machine runs it late).
        assertTrue(awaitLine(lines, "(now, off the caller)"), "the delete off the caller never ran")
        real.optIn()
        cancelPendingReplayDrop() // what ReplayOptOutControl.onOptIn does: without it the late delete off the caller still sees "opted out"
        frame(real, "new-frame")
        real.flush()
        drain(real)
        assertEquals(1, reached("new-frame").size, "the SDK was closed or stopped sending")
    }

    @Test
    fun anOptOutThroughTheProductionWiringDropsTheQueuedFrames() {
        val real = newInstance()
        setKmpInstance(real)
        frame(real, "old-frame")
        drain(real)
        productionPostHogSdk(application, replayGate).optOut()
        real.flush()
        drain(real)
        assertFalse(arrivals.any { "old-frame" in it.body }, "a frame queued before the opt-out was uploaded")
    }

    @Test
    fun aFlushScheduledBeforeTheOptOutSendsNothing() {
        val real = newInstance()
        setKmpInstance(real)
        frame(real, "old-frame")
        drain(real)
        val gate = CountDownLatch(1)
        replayExecutor(real).submit { gate.await(10, TimeUnit.SECONDS) }
        real.flush() // queued behind the gate, so it starts only after the opt-out below
        thread { Thread.sleep(300); gate.countDown() }
        productionPostHogSdk(application, replayGate).optOut()
        drain(real)
        assertFalse(arrivals.any { "old-frame" in it.body }, "a flush scheduled before the opt-out uploaded a frame")
    }

    @Test
    fun aFrameStillBeingAddedWhenTheOptOutRunsIsDropped() {
        val real = newInstance()
        setKmpInstance(real)
        val gate = CountDownLatch(1)
        replayExecutor(real).submit { gate.await(10, TimeUnit.SECONDS) }
        frame(real, "old-frame") // its add is queued behind the gate and lands after the first drop
        thread { Thread.sleep(300); gate.countDown() }
        productionPostHogSdk(application, replayGate).optOut()
        real.flush()
        drain(real)
        assertFalse(arrivals.any { "old-frame" in it.body }, "a frame added during the opt-out was uploaded")
    }

    @Test
    fun theOptOutReturnsAtOnceWhileTheReplayThreadIsBusy() {
        val real = newInstance()
        setKmpInstance(real)
        val gate = CountDownLatch(1)
        replayExecutor(real).submit { gate.await(10, TimeUnit.SECONDS) } // an upload on a slow network
        frame(real, "old-frame")
        val began = System.nanoTime()
        productionPostHogSdk(application, replayGate).optOut() // the settings screen calls this on the main thread
        val tookMs = (System.nanoTime() - began) / 1_000_000
        gate.countDown()
        drain(real)
        assertTrue(tookMs < 500, "the opt-out blocked the caller for $tookMs ms while the replay thread was busy")
    }

    @Test
    fun aFrameQueuedBehindALongTaskIsDroppedEvenWhenItLandsAfterTwoSeconds() {
        val real = newInstance()
        setKmpInstance(real)
        val gate = CountDownLatch(1)
        replayExecutor(real).submit { gate.await(10, TimeUnit.SECONDS) }
        frame(real, "old-frame") // its add lands only when the gate opens
        thread { Thread.sleep(2_500); gate.countDown() }
        productionPostHogSdk(application, replayGate).optOut()
        Thread.sleep(3_000)
        drain(real)
        real.flush()
        drain(real)
        assertFalse(arrivals.any { "old-frame" in it.body }, "a frame whose add landed after two seconds was uploaded by a later flush")
    }

    @Test
    fun anOptInWithinTheFallbackDelayKeepsTheFramesRecordedAfterIt() {
        val real = newInstance()
        val wrapped = object : PostHogInterface by real {} // reading the private fields fails: the fallback runs
        val control = ReplayOptOutControl.forPostHog(instance = { wrapped })
        real.optOut()
        control.onOptOut()
        real.optIn()
        control.onOptIn()
        frame(real, "new-frame")
        drain(real)
        Thread.sleep(5_500) // past the fallback's second pass
        real.flush()
        drain(real)
        assertEquals(1, reached("new-frame").size, "the fallback's delayed delete removed a frame recorded after the opt-in")
    }

    @Test
    fun aFlushAlreadyRunningSendsNoFurtherBatchesAfterTheOptOut() {
        val real = newInstance(batchSize = 1)
        setKmpInstance(real)
        repeat(5) { frame(real, "old-frame$it") }
        drain(real)
        hold = CountDownLatch(1)
        real.flush()
        repeat(100) { if (arrivals.isEmpty()) Thread.sleep(50) }
        assertEquals(1, arrivals.size, "the first batch never reached the server")
        productionPostHogSdk(application, replayGate).optOut() // returns while the first upload still waits for its answer
        hold!!.countDown()
        drain(real)
        assertEquals(1, arrivals.size, "a flush already running sent ${arrivals.size - 1} more batches after the opt-out")
    }

    @Test
    fun aQuickOptOutThenOptInLeavesTheSdkOpen() {
        val open = java.util.concurrent.atomic.AtomicBoolean(true)
        val control = ReplayOptOutControl.forPostHog(
            instance = { null },
            closeLive = { Thread.sleep(300); open.set(false) }, // the close still running on the daemon thread when the opt-in comes
            reopen = { open.set(true) },
        )
        control.onOptOut()
        control.onOptIn()
        Thread.sleep(1_500)
        assertTrue(open.get(), "a late close shut the SDK the opt-in had just reopened: analytics and replay stay dark while the switch says on")
    }

    @Test
    fun anOptInBeforeTheCloseRanClosesAndSetsUpNothing() {
        val deferred = CopyOnWriteArrayList<() -> Unit>()
        var closes = 0
        var reopened = 0
        val control = ReplayOptOutControl.forPostHog(instance = { null }, closeLive = { closes++ }, reopen = { reopened++ }, background = { deferred += it })
        control.onOptOut()
        control.onOptIn()
        deferred.forEach { it() }
        assertEquals(0, closes + reopened, "the SDK was closed ($closes) or set up ($reopened) though the opt-in came before the close ran")
    }

    @Test
    fun theReopenRunsOffTheCallerAndOnce() {
        val deferred = CopyOnWriteArrayList<() -> Unit>()
        var reopened = 0
        val control = ReplayOptOutControl.forPostHog(instance = { null }, closeLive = {}, reopen = { reopened++ }, background = { deferred += it })
        control.onOptOut()
        deferred.forEach { it() } // the close has run
        deferred.clear()
        control.onOptIn()
        assertEquals(0, reopened, "the SDK was set up on the caller (the main thread)")
        deferred.forEach { it() }
        control.onOptOut() // nothing closed again, so a second opt-in has nothing to set up
        control.onOptIn()
        deferred.forEach { it() }
        assertEquals(1, reopened, "the SDK was set up $reopened times")
    }

    @Test
    fun aFlushHoldIsReleasedWithAWarningWhenTheReplayThreadStalls() {
        val real = newInstance()
        setKmpInstance(real)
        val gate = CountDownLatch(1)
        replayExecutor(real).submit { gate.await(30, TimeUnit.SECONDS) } // a stalled replay thread: the delete task never runs
        val warnings = CopyOnWriteArrayList<String>()
        val control = ReplayOptOutControl.forPostHog(instance = { real }, warn = { warnings += it }, holdTimeoutMs = 300)
        real.optOut()
        control.onOptOut()
        val config = real.getConfig<PostHogConfig>()!!
        repeat(60) { if (config.networkStatus?.isConnected() == false) Thread.sleep(50) }
        val connected = config.networkStatus?.isConnected() != false
        gate.countDown()
        drain(real)
        assertTrue(connected, "every flush stayed blocked while the replay thread was stalled")
        assertTrue(warnings.any { "hold" in it }, "no warning that the hold was released by the timeout: $warnings")
    }

    @Test
    fun aLateFirstDeleteKeepsAFrameWrittenInTheSameMillisecondAsTheOptIn() {
        val real = newInstance()
        setKmpInstance(real)
        frame(real, "old-frame")
        drain(real)
        val deferred = CopyOnWriteArrayList<() -> Unit>() // the thread is not scheduled yet
        val control = ReplayOptOutControl.forPostHog(instance = { null }, closeLive = {}, replayRoots = { replayRoots(real) }, background = { deferred += it })
        real.optOut()
        control.onOptOut()
        real.optIn()
        control.onOptIn()
        frame(real, "new-frame")
        drain(real)
        replayRoots(real).flatMap { it.walkTopDown().filter(File::isFile).toList() }.forEach { it.setLastModified(optedInSince.get()) } // the same tick
        deferred.forEach { it() }
        real.flush()
        drain(real)
        assertEquals(1, reached("new-frame").size, "the late delete removed a frame written in the opt-in's millisecond")
    }

    private class FakeHandler(@Volatile var active: Boolean) : PostHogSessionReplayHandler {
        override fun start(resumeCurrent: Boolean) { active = true }
        override fun stop() { active = false }
        override fun isActive() = active
        override fun onEvent(event: String, properties: Map<String, Any>?) {}
        override fun onSessionIdChanged() {}
    }

    private fun privateFieldOf(target: Any, name: String) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }

    private fun replayRoots(posthog: PostHogInterface): List<File> {
        val prefix = posthog.getConfig<PostHogConfig>()!!.replayStoragePrefix!!
        return listOf(File(prefix), File("$prefix-buffer"))
    }

    private fun awaitLine(lines: List<String>, text: String): Boolean {
        repeat(100) {
            if (lines.any { text in it }) return true
            Thread.sleep(50)
        }
        return false
    }

    private fun failClosed(lookup: () -> PostHogInterface?, warning: String) {
        val real = newInstance()
        setKmpInstance(real) // the live SDK, which only posthog-kmp's own public API still reaches
        frame(real, "old-frame")
        drain(real)
        val lines = CopyOnWriteArrayList<String>()
        val warnings = CopyOnWriteArrayList<String>()
        val closedLine = CountDownLatch(1)
        val control = ReplayOptOutControl.forPostHog(
            log = { lines += it; if ("closed the live SDK" in it) closedLine.countDown() },
            warn = { warnings += it },
            instance = lookup,
            replayRoots = { replayRoots(real) },
            closeLive = { com.posthog.kmp.PostHog.close() },
            gate = replayGate,
        )
        real.optOut() // what posthog-kmp's optOut already did
        control.onOptOut()
        assertTrue(closedLine.await(10, TimeUnit.SECONDS), "the live SDK was never closed: $lines")
        real.flush()
        frame(real, "later-frame")
        real.flush()
        Thread.sleep(500)
        assertFalse(arrivals.any { "old-frame" in it.body }, "a frame queued before the opt-out was uploaded")
        assertFalse(arrivals.any { "later-frame" in it.body }, "the recorder of the live SDK kept recording")
        assertTrue(warnings.any { "posthog-kmp" in it && warning in it && "fail-closed" in it }, "no warning that names the path: $warnings")
    }

    @Test
    fun whenTheKmpInstanceCannotBeReadTheLiveSdkIsClosedAndNothingOldIsUploaded() =
        failClosed({ error("the getter was renamed") }, "could not be read")

    @Test
    fun whenTheKmpInstanceIsNotFoundTheLiveSdkIsClosedAndNothingOldIsUploaded() = failClosed({ null }, "not found")

    @Test
    fun anOptInAfterTheFailClosedPathSetsTheSdkUpAgain() {
        val reopened = java.util.concurrent.atomic.AtomicInteger()
        val closed = java.util.concurrent.atomic.AtomicInteger()
        val closeRan = CountDownLatch(1)
        val reopenRan = CountDownLatch(1)
        val control = ReplayOptOutControl.forPostHog(
            instance = { null },
            closeLive = { closed.incrementAndGet(); closeRan.countDown() },
            reopen = { reopened.incrementAndGet(); reopenRan.countDown() },
        )
        control.onOptOut()
        assertTrue(closeRan.await(10, TimeUnit.SECONDS), "the fail-closed opt-out never closed the live SDK")
        assertEquals(1, closed.get(), "the close must have run exactly once before the opt-in, or the opt-in has nothing to set up")
        control.onOptIn()
        assertTrue(reopenRan.await(10, TimeUnit.SECONDS), "the SDK closed by the opt-out was never set up again by the opt-in")
        assertEquals(1, reopened.get(), "the SDK closed by the opt-out was not set up exactly once by the opt-in")
    }

    /**
     * QA-BUG-1211: a frame whose add was queued on the replay thread before the opt-out lands after the file delete, and the
     * flush inside close() would upload it. The gate, installed in the SDK at setup, answers that upload locally.
     */
    @Test
    fun aFrameAddedLateIsNeverUploadedByTheFlushInsideTheFailClosedClose() {
        val real = newInstance()
        setKmpInstance(real)
        val stall = CountDownLatch(1)
        replayExecutor(real).submit { stall.await(10, TimeUnit.SECONDS) }
        frame(real, "late-frame") // its add is queued behind the stall: it lands only after the files were deleted and the SDK closed
        val closedLine = CountDownLatch(1)
        val control = ReplayOptOutControl.forPostHog(
            log = { if ("closed the live SDK" in it) closedLine.countDown() },
            instance = { null },
            replayRoots = { replayRoots(real) },
            closeLive = { com.posthog.kmp.PostHog.close() },
            gate = replayGate,
        )
        control.onBeforeOptOut()
        real.optOut()
        control.onOptOut()
        assertTrue(closedLine.await(10, TimeUnit.SECONDS), "the live SDK was never closed")
        stall.countDown()
        drain(real)
        assertFalse(arrivals.any { "late-frame" in it.body }, "the flush inside close() uploaded a frame added after the opt-out's delete")
    }

    @Test
    fun withoutTheGateTheFailClosedPathStillDeletesAFrameThatLandsWithinTheSettleTimeBeforeClosing() {
        val real = newInstance(gate = null) // no gate in the SDK: only the file delete and the settle time stand between the late add and close()
        setKmpInstance(real)
        val stall = CountDownLatch(1)
        replayExecutor(real).submit { stall.await(10, TimeUnit.SECONDS) }
        frame(real, "late-frame")
        thread { Thread.sleep(20); stall.countDown() } // the add lands 20 ms after the opt-out
        val closedLine = CountDownLatch(1)
        val control = ReplayOptOutControl.forPostHog(
            log = { if ("closed the live SDK" in it) closedLine.countDown() },
            instance = { null },
            replayRoots = { replayRoots(real) },
            closeLive = { com.posthog.kmp.PostHog.close() },
        )
        real.optOut()
        control.onOptOut()
        assertTrue(closedLine.await(10, TimeUnit.SECONDS), "the live SDK was never closed")
        drain(real)
        assertFalse(arrivals.any { "late-frame" in it.body }, "a frame that landed within the settle time was flushed by close()")
    }

    @Test
    fun analyticsRequestsAreNotTouchedByTheGateWhileSharingIsOnOrReplayIsShut() {
        val real = newInstance()
        frame(real, "frame-a")
        real.capture("plain-a")
        drainEvents(real)
        real.flush()
        drainEvents(real)
        drain(real)
        assertEquals(1, reached("frame-a").size, "a replay frame was blocked while usage sharing is on")
        assertEquals(1, reached("plain-a").size, "an analytics event was blocked while usage sharing is on")
        replayGate.close() // replay blocked, nothing else changes
        frame(real, "frame-b")
        real.capture("plain-b")
        drainEvents(real)
        real.flush()
        drainEvents(real)
        drain(real)
        assertEquals(1, reached("plain-b").size, "an analytics request was touched by the replay gate")
        assertTrue(reached("frame-b").isEmpty(), "a replay frame went out with the gate shut")
    }

    /** QA-BUG-1210 at its sharpest: the upload of a batch read before the switch starts only after the user turned sharing on again. */
    @Test
    fun aBatchReadBeforeTheOptOutIsDroppedEvenWhenItsUploadStartsAfterAnOptIn() {
        val real = newInstance(batchSize = 1)
        setKmpInstance(real)
        val sdk = productionPostHogSdk(application, replayGate)
        frame(real, "old-frame")
        drain(real)
        val (entered, release) = delayReplayUploads(real)
        real.flush() // the flush thread reads the batch and stops in front of the gate
        assertTrue(entered.await(10, TimeUnit.SECONDS), "the flush never reached the upload")
        sdk.optOut()
        Thread.sleep(10)
        sdk.optIn()
        Thread.sleep(10)
        frame(real, "new-frame")
        release.countDown() // the old batch goes on: sharing is on again
        drain(real)
        real.flush()
        drain(real)
        assertFalse(arrivals.any { "old-frame" in it.body }, "a batch read before the opt-out was uploaded after the opt-in")
        assertEquals(1, reached("new-frame").size, "a frame recorded after the opt-in did not arrive")
    }

    /** Puts an interceptor in front of everything else that holds each replay upload until the returned latch opens. */
    private fun delayReplayUploads(posthog: PostHogInterface): Pair<CountDownLatch, CountDownLatch> {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = posthog.getConfig<PostHogConfig>()!!.remoteConfigHolder!!
        val api = privateFieldOf(holder, "api").get(holder)!!
        val field = privateFieldOf(api, "client")
        val client = field.get(api) as okhttp3.OkHttpClient
        val builder = client.newBuilder()
        builder.interceptors().add(0, okhttp3.Interceptor { chain ->
            if (chain.request().url.encodedPath == "/s/") {
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
            chain.proceed(chain.request())
        })
        field.set(api, builder.build())
        return entered to release
    }

    @Test
    fun anOptInRestartsTheRecorderWhenTheHandlerWasActiveButNoSessionWas() {
        val real = newInstance()
        PostHogSessionManager.endSession()
        val handler = FakeHandler(active = true)
        privateFieldOf(real, "sessionReplayHandler").set(real, handler)
        assertFalse(real.isSessionReplayActive(), "the premise: a handler that is active while no session is")
        val lines = CopyOnWriteArrayList<String>()
        val control = ReplayOptOutControl.forPostHog(instance = { real }, log = { lines += it })
        control.onOptOut()
        assertFalse(handler.active, "the opt-out did not stop the recorder")
        control.onOptIn()
        assertTrue(lines.any { "replay opt-in" in it && "recorder restarted" in it }, "the opt-in did not restart a recorder the opt-out stopped: $lines")
    }

    @Test
    fun aHoldOnTheFlushesIsReleasedEvenWhenTheQueueClearThrows() {
        val real = newInstance()
        setKmpInstance(real)
        val field = privateFieldOf(real, "replayQueue")
        @Suppress("UNCHECKED_CAST")
        val original = field.get(real) as PostHogQueueInterface<PostHogEvent>
        field.set(real, object : PostHogQueueInterface<PostHogEvent> by original {
            override fun clear() = throw IllegalStateException("clear failed")
        })
        val thrown = runCatching { productionPostHogSdk(application, replayGate).optOut() }.exceptionOrNull()
        val config = real.getConfig<PostHogConfig>()!!
        repeat(100) { if (config.networkStatus?.isConnected() == false) Thread.sleep(50) }
        val connected = config.networkStatus?.isConnected() != false
        assertTrue(connected && thrown == null, "a throwing queue clear left the flush hold up (connected=$connected) or reached the caller ($thrown)")
    }

    @Test
    fun aDeleteThatRunsAfterAnOptInKeepsTheFramesRecordedAfterIt() {
        val real = newInstance()
        setKmpInstance(real)
        frame(real, "old-frame")
        drain(real)
        val deferred = CopyOnWriteArrayList<() -> Unit>() // the delete off the caller, late: the thread is not scheduled yet
        val control = ReplayOptOutControl.forPostHog(instance = { real }, background = { deferred += it })
        real.optOut()
        control.onOptOut()
        Thread.sleep(50)
        real.optIn()
        control.onOptIn()
        frame(real, "new-frame")
        drain(real)
        deferred.forEach { it() }
        real.flush()
        drain(real)
        assertFalse(arrivals.any { "old-frame" in it.body }, "a frame queued before the opt-out was uploaded")
        assertEquals(1, reached("new-frame").size, "the late delete removed a frame recorded after the opt-in")
    }

    /** The replay queue's buffer path (awaiting the first remote config or a minimum duration): its delegate says buffering. */
    private fun bufferInstall(real: PostHogInterface, buffering: () -> Boolean): Pair<Any, () -> Unit> {
        val queue = privateFieldOf(real, "replayQueue").get(real)!!
        val delegateType = Class.forName("com.posthog.android.replay.PostHogReplayBufferDelegate")
        val delegate = java.lang.reflect.Proxy.newProxyInstance(delegateType.classLoader, arrayOf(delegateType)) { _, method, _ ->
            when (method.name) {
                "isBuffering" -> buffering()
                "isActive" -> true
                else -> null
            }
        }
        queue.javaClass.methods.first { it.name.startsWith("setBufferDelegate") }.invoke(queue, delegate)
        val migrate = queue.javaClass.methods.first { it.name.startsWith("migrateBufferToQueue") }
        return queue to { migrate.invoke(queue) }
    }

    @Test
    fun framesBufferedBeforeAnOptOutAreNotMigratedAndUploadedAfterIt() {
        repeat(30) { n ->
            val iterationGate = ReplayUploadGate() // one per iteration: a gate left shut by the last one would hide a leak here
            val real = newInstance(gate = iterationGate)
            setKmpInstance(real)
            val buffering = java.util.concurrent.atomic.AtomicBoolean(true)
            val (_, migrate) = bufferInstall(real) { buffering.get() }
            val tag = "it$n-"
            repeat(3) { frame(real, "${tag}buffered$it") }
            drain(real)
            val bufferDir = File("${real.getConfig<PostHogConfig>()!!.replayStoragePrefix}-buffer", "phc_test")
            assertEquals(3, bufferDir.listFiles()?.size, "the buffer path was not driven: nothing was buffered")
            val gate = CountDownLatch(1)
            replayExecutor(real).submit { gate.await(10, TimeUnit.SECONDS) } // the SDK's own clear waits behind this
            val migration = thread { migrate() } // the integration's migration, on its own executor; it reloads the queue on the replay thread
            productionPostHogSdk(application, iterationGate).optOut()
            thread { Thread.sleep(100); gate.countDown() }
            migration.join()
            buffering.set(false) // the integration flips this when it migrates
            drain(real)
            real.flush()
            drain(real)
            assertFalse(arrivals.any { tag in it.body }, "iteration $n: a frame buffered before the opt-out was migrated and uploaded after it")
            real.close()
            setKmpInstance(null)
        }
    }

    private fun awaitDeletedCount(lines: List<String>): Int? {
        val found = Regex("deleted (\\d+) queued replay file")
        repeat(100) {
            lines.firstNotNullOfOrNull { found.find(it)?.groupValues?.get(1)?.toInt() }?.let { return it }
            Thread.sleep(50)
        }
        return null
    }

    @Test
    fun theFallbackLogSaysHowManyFilesItDeleted() {
        val real = newInstance()
        val wrapped = object : PostHogInterface by real {}
        frame(real, "old-frame")
        drain(real)
        val lines = CopyOnWriteArrayList<String>()
        ReplayOptOutControl.forPostHog(instance = { wrapped }, log = { lines += it }).onOptOut()
        assertEquals(1, awaitDeletedCount(lines), "the log never said how many queued files were deleted: $lines")
    }

    @Test
    fun theLogNamesTheInstanceItFoundAndWhenNothingWasFoundSaysSo() {
        val real = newInstance()
        setKmpInstance(real)
        frame(real, "old-frame")
        drain(real)
        val lines = CopyOnWriteArrayList<String>()
        ReplayOptOutControl.forPostHog(log = { lines += it }).onOptOut()
        assertTrue(lines.any { "reflection" in it && "com.posthog.PostHog@" in it }, "the log did not name the instance: $lines")
        assertEquals(1, awaitDeletedCount(lines), "the log never said how many queued files were deleted: $lines")
        lines.clear()
        val warnings = CopyOnWriteArrayList<String>()
        setKmpInstance(null) // posthog-kmp holds no instance: the dead companion is all that is left
        ReplayOptOutControl.forPostHog(log = { lines += it }, warn = { warnings += it }).onOptOut()
        assertEquals(0, awaitDeletedCount(lines), "the log never said that nothing was deleted: $lines")
        assertTrue(warnings.any { "posthog-kmp" in it && "not found" in it }, "no warning that the kmp instance was not found: $warnings")
        assertTrue(lines.any { "fallback" in it }, "the file fallback did not run: $lines")
    }

    /**
     * Frames are recorded and flushed by two threads while the opt-out runs; one frame per upload (batch size 1), so every upload
     * names the frame it carries. Strict (round 6, no "one batch already read" allowance any more): no replay request may pass
     * the upload gate's wire check after the opt-out shut the gate, which is the moment an upload starts (a flush that read its
     * batch before the switch is stopped there, QA-BUG-1210); nothing may arrive after the replay thread processed the opt-out;
     * and no frame whose capture began after the call may arrive at all. The clock for "started" is the gate's own wire check,
     * not the test server's handler: on loopback the handler starts 5 to 2,000 microseconds after the bytes left, and the whole
     * call takes 150 to 300, so a request on the wire before the call began can be seen by the server after it returned (printed
     * below as "arrived after the return"; such a request cannot be recalled by anything).
     */
    @Test
    fun noFrameRecordedBeforeAnOptOutReachesTheServerAfterItReturns() = stress(batchSize = 1)

    /** The same with the app's default batch size (50): an in-flight batch then carries several frames, and none may arrive. */
    @Test
    fun noFrameRecordedBeforeAnOptOutReachesTheServerAfterItReturnsWithTheDefaultBatchSize() = stress(batchSize = 50)

    private fun stress(batchSize: Int) {
        val iterations = 200
        var framesInBatchesAfterReturn = 0
        var largestBatchAfterReturn = 0
        var leaked = 0
        var duringTheCall = 0
        var afterTheReturn = 0
        var totalWirePasses = 0
        var totalUnexplained = 0
        val problems = mutableListOf<String>()
        repeat(iterations + 1) { n ->
            val iterationGate = ReplayUploadGate() // one per iteration, as a fresh app start has
            val wirePasses = CopyOnWriteArrayList<Long>()
            iterationGate.onWirePass = { wirePasses += System.nanoTime() }
            val real = newInstance(batchSize = batchSize, gate = iterationGate)
            setKmpInstance(real)
            val sdk = productionPostHogSdk(application, iterationGate)
            val tag = "it$n-"
            // Keep all the timed races. In one more, close consent while a real replay flush is awaiting its response.
            val inFlight = if (n == iterations) CountDownLatch(1) else null
            val responseHold = inFlight?.let { CountDownLatch(1) }
            if (inFlight != null) holdTaggedResponse = { arrival ->
                if (tag in arrival.body) {
                    inFlight.countDown()
                    responseHold
                } else null
            }
            val captureStarted = java.util.concurrent.ConcurrentHashMap<String, Long>()
            fun record(id: String) { captureStarted[id] = System.nanoTime(); frame(real, id) }
            // The held response leaves at least one more batch waiting in either batch size.
            repeat(if (inFlight == null) 3 else batchSize + 1) { record("${tag}pre$it") }
            val go = CountDownLatch(1)
            val stopping = java.util.concurrent.atomic.AtomicBoolean(false)
            val recorder = thread {
                go.await()
                var k = 0
                while (!stopping.get() && k < 30) { record("${tag}rec${k++}"); Thread.sleep(0, 300_000) }
            }
            val flusher = thread {
                go.await()
                while (!stopping.get()) { real.flush(); Thread.sleep(0, 300_000) }
            }
            go.countDown()
            val began: Long
            val returned: Long
            val processed: Long
            try {
                if (inFlight == null) {
                    Thread.sleep(0, 100_000 * (n % 7))
                } else {
                    assertTrue(inFlight.await(10, TimeUnit.SECONDS), "a tagged replay batch never reached the loopback server")
                    assertTrue(wirePasses.isNotEmpty(), "the in-flight replay batch bypassed the upload gate")
                }
                began = System.nanoTime()
                sdk.optOut()
                returned = System.nanoTime()
                responseHold?.countDown()
                // Queued behind the opt-out's clear and delete: once it returns, the replay thread has processed the opt-out.
                replayExecutor(real).submit {}.get(10, TimeUnit.SECONDS)
                processed = System.nanoTime()
            } finally {
                responseHold?.countDown()
                stopping.set(true)
                recorder.join()
                flusher.join()
                if (responseHold != null) holdTaggedResponse = { null }
            }
            drain(real)
            val mine = arrivals.filter { tag in it.body }
            duringTheCall += mine.count { it.started in began..returned }
            val afterReturn = mine.filter { it.started > returned }
            afterTheReturn += afterReturn.size
            afterReturn.forEach { arrival ->
                val frames = Regex("\"" + tag + "(pre|rec)\\d+\"").findAll(arrival.body).count()
                framesInBatchesAfterReturn += frames
                largestBatchAfterReturn = maxOf(largestBatchAfterReturn, frames)
            }
            val late = mine.filter { it.started > processed }
            val tooNew = mine.filter { arrival -> captureStarted.any { (id, at) -> at > returned && "\"$id\"" in arrival.body } }
            val startedAfterShut = wirePasses.count { it > iterationGate.closedAtNanos }
            // An arrival after the return is only excusable if the request passed the wire check before the gate shut; one the gate never
            // saw (no gate in the SDK, or bypassed) is a leak. Without this a missing gate would pass the test with no passes counted.
            val unexplained = afterReturn.size - wirePasses.count { it <= iterationGate.closedAtNanos }
            totalWirePasses += wirePasses.size
            totalUnexplained += maxOf(unexplained, 0)
            if (late.isNotEmpty() || startedAfterShut > 0 || unexplained > 0 || tooNew.isNotEmpty()) {
                leaked++
                problems += "iteration $n: ${late.size} upload(s) after the replay thread processed the opt-out, $startedAfterShut passed the wire check after the gate shut, ${afterReturn.size} arrived after the return of which $unexplained never passed the gate before it shut, ${tooNew.size} carrying a frame recorded after the call"
            }
            real.close()
        }
        println("QA-BUG-1180 stress (batch $batchSize): ${iterations + 1} iterations, $leaked failed, $duringTheCall uploads started during the call, $afterTheReturn arrived after the return, $totalUnexplained of them never passed the gate before it shut, $totalWirePasses wire checks passed in all, carrying $framesInBatchesAfterReturn pre-opt-out frames in all (largest batch $largestBatchAfterReturn)")
        assertTrue(totalWirePasses > 0, "the upload gate saw no replay request at all: it is not in the SDK, so this test proves nothing")
        assertTrue(leaked == 0, "a replay request left after the opt-out shut the gate, or reached the server after the replay thread processed it, or carried a frame recorded after the call: ${problems.take(5)}")
    }

    /**
     * The replay thread is busy (a slow upload on it) when the opt-out runs, so no flush has read a batch: nothing may reach the
     * server once the call began, whatever flushes and frames were queued ahead of it. No exception here.
     */
    @Test
    fun withTheReplayThreadBusyNothingRecordedBeforeAnOptOutReachesTheServerOnceItBegan() {
        val iterations = 200
        val problems = mutableListOf<String>()
        repeat(iterations) { n ->
            val iterationGate = ReplayUploadGate()
            val real = newInstance(batchSize = 1, gate = iterationGate)
            setKmpInstance(real)
            val sdk = productionPostHogSdk(application, iterationGate)
            val tag = "busy$n-"
            val gate = CountDownLatch(1)
            replayExecutor(real).submit { gate.await(10, TimeUnit.SECONDS) }
            repeat(3) { frame(real, "${tag}pre$it") }
            repeat(3) { real.flush() }
            val began = System.nanoTime()
            sdk.optOut()
            gate.countDown()
            replayExecutor(real).submit {}.get(10, TimeUnit.SECONDS)
            drain(real)
            real.flush()
            drain(real)
            val after = arrivals.filter { tag in it.body && it.started > began }
            if (after.isNotEmpty()) problems += "iteration $n: ${after.size} upload(s) started after the opt-out began"
            real.close()
        }
        println("QA-BUG-1180 stress (replay thread busy): $iterations iterations, ${problems.size} failed")
        assertTrue(problems.isEmpty(), "uploads started after the opt-out with no batch in hand: ${problems.take(5)}")
    }
}
