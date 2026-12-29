package com.retro99.analytics.implementation

import android.app.Application
import android.util.Log
import com.posthog.PostHog
import com.posthog.PostHogConfig
import com.posthog.PostHogInterface
import com.posthog.internal.PostHogNetworkStatus
import com.posthog.internal.PostHogQueueInterface
import com.posthog.internal.replay.PostHogSessionReplayHandler
import com.posthog.kmp.PostHogContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * What an opt-out must do to the session replay beyond PostHog's own optOut (QA-BUG-1180): stop the recorder at once, and drop
 * the frames already queued, since the SDK's flush uploads them whatever the opt-out. An opt-in starts the recorder again,
 * but only if it was running and this stopped it, and cancels a drop still waiting to run its second pass.
 */
internal class ReplayOptOutControl(
    private val isRunning: () -> Boolean,
    private val stop: () -> Unit,
    private val drop: () -> Unit,
    private val start: () -> Unit,
    private val cancelDrop: () -> Unit = {},
    private val log: (String) -> Unit = {},
    /** True when the drop closed the SDK: the opt-in must set it up again whether or not a recorder ran. */
    private val mustRestart: () -> Boolean = { false },
    /** The last gate before the network (QA-BUG-1180 round 6): shut first thing in an opt-out, opened by an opt-in. */
    private val gate: ReplayUploadGate = ReplayUploadGate(),
    /** Puts [gate] in the SDK instance that was just set up (the first setup and every reopen). */
    private val install: () -> Unit = {},
) {
    @Volatile
    private var stopped = false

    /** Called before PostHog's own optOut, so no replay request leaves from this moment on. */
    fun onBeforeOptOut() = gate.close()

    /** Called after each setup of the SDK: the gate goes into the new instance. */
    fun onSetup() {
        try {
            install()
        } catch (e: Throwable) {
            runCatching { log("replay upload gate: installing it failed ($e)") }
        }
    }

    fun onOptOut() {
        gate.close() // again: a caller that skipped onBeforeOptOut is covered
        val wasRunning = isRunning()
        runCatching { log("replay opt-out: recorder running=$wasRunning, stopping it") }
        stop() // first, so no new frame is built while the queue is emptied
        drop()
        if (wasRunning) stopped = true
    }

    fun onOptIn() {
        gate.open() // frames recorded before this moment stay blocked
        cancelDrop()
        if (!stopped && !mustRestart()) {
            runCatching { log("replay opt-in: the opt-out stopped no recorder, nothing to restart") }
            return
        }
        stopped = false
        start()
        runCatching { log("replay opt-in: recorder restarted") }
    }

    companion object {
        /**
         * [instance] is posthog-kmp's live SDK, null when it is not found; if it throws or answers null the opt-out takes the
         * fail-closed path: the queued files under [replayRoots] are deleted and the live SDK is closed through [closeLive]
         * (posthog-kmp's public close(), which needs no reflection), because the recorder cannot be stopped any other way.
         * [reopen] sets that SDK up again on an opt-in. [background] runs the off-the-caller work (a daemon thread): the close and
         * the reopen both run there, under one lock, and each carries the epoch of the opt-out or opt-in that queued it, so a close
         * that has not run when the user opts in again is cancelled (it never shuts a reopened SDK), and a reopen runs only if a
         * close really ran, once. A flush hold the replay thread does not release within [holdTimeoutMs] is released with a warning.
         */
        fun forPostHog(
            log: (String) -> Unit = {},
            warn: (String) -> Unit = {},
            instance: () -> PostHogInterface? = ::kmpPostHogInstance,
            replayRoots: () -> List<File> = { emptyList() },
            closeLive: () -> Unit = { com.posthog.kmp.PostHog.close() },
            reopen: () -> Unit = {},
            background: (() -> Unit) -> Unit = ::onDaemonThread,
            holdTimeoutMs: Long = HOLD_TIMEOUT_MS,
            gate: ReplayUploadGate = ReplayUploadGate(),
        ): ReplayOptOutControl {
            val closed = AtomicBoolean(false)
            val failure = AtomicReference<Throwable?>(null) // read on the caller, written by whichever thread looked the instance up
            val lifecycle = Any() // close and reopen of the live SDK never overlap
            val epoch = AtomicInteger() // bumped by every fail-closed opt-out and every reopening opt-in
            val sdkClosed = AtomicBoolean(false) // the close really ran, and no reopen since
            fun live(): PostHogInterface? = try {
                instance().also { failure.set(null) }
            } catch (e: Throwable) {
                failure.set(e)
                null
            }
            return ReplayOptOutControl(
                // Unknown instance: assume the recorder runs, so an opt-in sets the closed SDK up again.
                isRunning = { live()?.let { it.isSessionReplayActive() || handlerActive(it) } ?: true },
                stop = { live()?.stopSessionReplay() },
                drop = {
                    val posthog = live()
                    val problem = failure.get()
                    val dropped = posthog != null && try {
                        dropQueuedReplay(posthog, log, background, warn, holdTimeoutMs)
                        true
                    } catch (e: Throwable) {
                        warn("replay opt-out: dropping the queued frames through the SDK failed ($e)")
                        false
                    }
                    if (!dropped) {
                        warn(
                            if (posthog != null) "replay opt-out: fail-closed, closing the live SDK through posthog-kmp"
                            else if (problem != null) "replay opt-out: posthog-kmp's instance could not be read ($problem): fail-closed, deleting the queued files and closing the live SDK through posthog-kmp's close()"
                            else "replay opt-out: posthog-kmp's instance was not found (null): fail-closed, deleting the queued files and closing the live SDK through posthog-kmp's close()",
                        )
                        closed.set(true)
                        val mine = epoch.incrementAndGet()
                        val closeIfStillWanted: () -> Unit = {
                            synchronized(lifecycle) {
                                if (epoch.get() != mine) runCatching { log("replay opt-out: the opt-in came first, the live SDK is not closed") }
                                else if (!sdkClosed.get()) {
                                    closeLive()
                                    sdkClosed.set(true)
                                }
                            }
                        }
                        dropReplayWithoutInstance(replayRoots, closeIfStillWanted, log, background)
                    }
                },
                start = {
                    if (closed.getAndSet(false) || sdkClosed.get()) {
                        val mine = epoch.incrementAndGet() // cancels a close not run yet
                        background {
                            synchronized(lifecycle) {
                                if (epoch.get() == mine && sdkClosed.getAndSet(false)) reopen()
                            }
                        }
                    } else {
                        // No active session (the handler was active, the session expired): start a new one, or nothing would record.
                        live()?.let { it.startSessionReplay(resumeCurrent = it.getSessionId() != null) }
                    }
                },
                cancelDrop = ::cancelPendingReplayDrop,
                log = log,
                mustRestart = { closed.get() || sdkClosed.get() },
                gate = gate,
                install = { live()?.let { gate.install(it, log, warn) } },
            )
        }
    }
}

/** The SDK the app really uses: [PostHogSdk] goes through posthog-kmp, which holds the instance PostHogAndroid.with built, not the PostHog companion. */
internal fun productionPostHogSdk(application: Application, gate: ReplayUploadGate = ReplayUploadGate()): PostHogKmpSdk {
    lateinit var sdk: PostHogKmpSdk
    val replay = ReplayOptOutControl.forPostHog(
        gate = gate,
        log = { runCatching { Log.i(LOG_TAG, it) } },
        warn = { runCatching { Log.w(LOG_TAG, it) } },
        // PostHogAndroid.with puts the replay queue in the cache dir, per project key, with "-buffer" beside it.
        replayRoots = { listOf(File(application.cacheDir, "posthog-disk-replay-queue"), File(application.cacheDir, "posthog-disk-replay-queue-buffer")) },
        reopen = { sdk.reopen() },
    )
    sdk = PostHogKmpSdk(
        PostHogContext(application),
        afterOptOut = replay::onOptOut,
        afterOptIn = replay::onOptIn,
        beforeOptOut = replay::onBeforeOptOut,
        afterSetup = replay::onSetup,
        seedAnonymousId = { token, overwrite -> seedStableAnonymousId(application, token, overwrite) },
    )
    return sdk
}

/**
 * posthog-kmp's own instance (its internal `postHogInstance`, kept by androidApp/proguard-rules.pro), null if it holds none.
 * Throws if the getter cannot be reached: the caller then takes the fail-closed path.
 */
internal fun kmpPostHogInstance(): PostHogInterface? =
    Class.forName("com.posthog.kmp.PostHog_jvmCommonKt").getMethod("getPostHogInstance").invoke(null) as? PostHogInterface

/** True if the SDK's recorder handler is active, whether or not a session is (isSessionReplayActive needs both). */
private fun handlerActive(posthog: PostHogInterface): Boolean = try {
    (privateField(posthog, "sessionReplayHandler") as? PostHogSessionReplayHandler)?.isActive() == true
} catch (e: Throwable) {
    false
}

/**
 * Drops every replay frame still queued, in memory or on disk, so none is uploaded after an opt-out, and never waits for the
 * replay thread or touches the disk on the caller (the settings screen calls this on the main thread). The SDK has no public
 * way to drop the queue, so this reaches into its private fields (kept by androidApp/proguard-rules.pro).
 *
 * The caller only does cheap steps: hold flushes off ([FlushLatch]), empty the queue's in-memory file list (so a flush already
 * running ends after the batch it holds, which cannot be recalled), start a background thread that deletes the files, and queue
 * the SDK's own clear plus a delete of the queue directories on the replay thread. That executor is single-threaded and first
 * in first out (PostHog.kt, newSingleThreadScheduledExecutor), and every add and flush runs on it, so the queued clear runs after
 * each add or flush queued before the opt-out, however long an upload ahead of it takes, and before any queued after it.
 *
 * The delete off the caller runs at some later time, possibly after the user opted in again, so it deletes only files last
 * written before the opt-in ([deleteFiles] spares files from the opt-in's millisecond on); the delete on the replay thread is ordered before any frame
 * recorded after the opt-in. Without the fields the files go at once and again after a few seconds (an add queued before the
 * opt-out may land later), the second pass cancelled by [cancelPendingReplayDrop] when the user opts in again; the SDK is never
 * closed: its close() flushes, which would upload the queue. Every hold on the flushes drops in a finally. The log lines say
 * which path ran, which instance, and how many files each pass deleted.
 */
internal fun dropQueuedReplay(
    posthog: PostHogInterface,
    log: (String) -> Unit = {},
    background: (() -> Unit) -> Unit = ::onDaemonThread,
    warn: (String) -> Unit = log,
    holdTimeoutMs: Long = HOLD_TIMEOUT_MS,
) {
    optedInSince.set(Long.MAX_VALUE)
    val config = posthog.getConfig<PostHogConfig>()
    val dirs = config?.replayStoragePrefix?.let { listOf(File(it, config.apiKey), File("$it-buffer", config.apiKey)) }.orEmpty()
    val reached = try {
        privateField(posthog, "replayQueue") as PostHogQueueInterface<*> to privateField(posthog, "replayExecutor") as ExecutorService
    } catch (e: Throwable) {
        null
    }
    val instance = "${posthog.javaClass.name}@${Integer.toHexString(System.identityHashCode(posthog))}"
    // Flushes queued before the opt-out run before the clear queued by it: held off until the files are gone.
    val latch = config?.let(::flushLatchOf)
    val inMemory = reached?.first?.let(::clearInMemoryQueue)
    withHold(latch, log, warn, holdTimeoutMs, "the delete off the caller", background) { deleteFiles(dirs, "now, off the caller", log) }
    if (reached == null) {
        scheduleSecondPass { deleteFiles(dirs, "second pass", log) }
        log("replay opt-out: fallback, instance=$instance, SDK fields not readable, files deleted off the caller (counts follow), no flush or close, second pass in 5 s unless opted in")
        return
    }
    val (queue, executor) = reached
    try {
        queue.clear() // queued on the replay thread by the SDK, does not wait
    } catch (e: Throwable) {
        log("replay opt-out: the SDK's queue clear failed ($e), the files are deleted on the replay thread")
    }
    withHold(latch, log, warn, holdTimeoutMs, "the delete on the replay thread", { task -> executor.execute { task() } }) { deleteFiles(dirs, "on the replay thread", log, everything = true) }
    log("replay opt-out: reflection, instance=$instance, in-memory queue ${if (inMemory == true) "cleared" else "NOT reached"}, queue clear and file delete queued on the replay thread")
}

/**
 * The opt-out when the live SDK cannot be reached at all (QA-BUG-1180 round 4): there is no config and no queue to reach, so
 * every file under [roots] (one folder per project key) goes, on a background thread, then [closeLive] closes the live SDK
 * through posthog-kmp's public API, which stops the recorder, and the files go again after a few seconds (an add queued before
 * the opt-out lands late; close() flushes whatever was on disk then). An opt-in cancels that second pass.
 */
internal fun dropReplayWithoutInstance(
    roots: () -> List<File>,
    closeLive: () -> Unit,
    log: (String) -> Unit = {},
    background: (() -> Unit) -> Unit = ::onDaemonThread,
    settleMs: Long = FAIL_CLOSED_SETTLE_MS,
) {
    optedInSince.set(Long.MAX_VALUE)
    fun dirs() = roots().flatMap { root -> root.listFiles().orEmpty().filter(File::isDirectory) }
    try {
        background {
            deleteFiles(dirs(), "now, off the caller", log)
            // An add queued on the replay thread before the opt-out lands within milliseconds and close() flushes it: give it that
            // time, then delete again right before the close (QA-BUG-1211). With the upload gate in the SDK nothing of it leaves anyway.
            try {
                Thread.sleep(settleMs)
            } catch (_: InterruptedException) {
            }
            deleteFiles(dirs(), "just before the close", log)
            try {
                closeLive()
                runCatching { log("replay opt-out: closed the live SDK through posthog-kmp, the recorder is stopped") }
            } catch (e: Throwable) {
                runCatching { log("replay opt-out: closing the live SDK failed ($e)") }
            }
        }
    } catch (e: Throwable) {
        runCatching { log("replay opt-out: could not schedule the delete and close ($e)") }
    }
    scheduleSecondPass { deleteFiles(dirs(), "second pass", log) }
    log("replay opt-out: fallback, the live SDK is not reachable: files deleted off the caller (counts follow), then the live SDK is closed through posthog-kmp, second pass in 5 s unless opted in")
}

/**
 * Deletes what lies in [dirs]. A delete that runs after an opt-in spares every file last written at or after the opt-in's
 * millisecond (strictly older goes: a file in that tick may be a frame recorded after it, which is never deleted); [everything]
 * is for the delete queued on the replay thread, which runs before any frame recorded after the opt-in.
 */
internal fun deleteFiles(dirs: List<File>, pass: String, log: (String) -> Unit, everything: Boolean = false) = synchronized(deleteLock) {
    val count = try {
        dirs.sumOf { dir ->
            val listed = dir.listFiles()
            // Read after the listing: an opt-in comes before any frame it lets in, so a frame in the listing implies this sees its opt-in.
            val before = if (everything) Long.MAX_VALUE else optedInSince.get()
            listed?.count { it.lastModified() < before && it.deleteRecursively() } ?: 0
        }
    } catch (e: Throwable) {
        runCatching { log("replay opt-out: deleting the queued replay files failed ($pass): $e") }
        return@synchronized
    }
    runCatching { log("replay opt-out: deleted $count queued replay files ($pass)") }
}

private val deleteLock = Any()

/**
 * Raises a hold on the flushes until [task] has run, scheduled with [schedule]. The hold drops in a finally, also when
 * scheduling throws: a hold left up would make every flush, all analytics included, see "not connected" for good. If the task
 * has not run after [timeoutMs] (the replay thread stalls) a watchdog drops the hold and warns: the queue was emptied and the
 * files deleted off the caller already, so the late task only finishes the job.
 */
private fun withHold(latch: FlushLatch?, log: (String) -> Unit, warn: (String) -> Unit, timeoutMs: Long, what: String, schedule: (() -> Unit) -> Unit, task: () -> Unit) {
    latch?.holds?.incrementAndGet()
    val released = AtomicBoolean(false)
    val watchdog = AtomicReference<java.util.concurrent.ScheduledFuture<*>?>(null)
    fun release(byTimeout: Boolean = false) {
        if (latch != null && released.compareAndSet(false, true)) {
            latch.holds.decrementAndGet()
            if (byTimeout) runCatching { warn("replay opt-out: $what did not run within $timeoutMs ms, the flush hold is released by the timeout (the replay thread is stalled)") }
            else watchdog.get()?.cancel(false)
        }
    }
    try {
        schedule {
            try {
                task()
            } finally {
                release()
            }
        }
        if (latch != null) watchdog.set(holdWatchdog.schedule({ release(byTimeout = true) }, timeoutMs, TimeUnit.MILLISECONDS))
        if (released.get()) watchdog.get()?.cancel(false) // the task finished before the watchdog was stored
    } catch (e: Throwable) {
        release()
        runCatching { log("replay opt-out: could not schedule $what ($e)") }
    }
}

private val holdWatchdog by lazy { Executors.newSingleThreadScheduledExecutor { Thread(it, "replay-hold-watchdog").apply { isDaemon = true } } }

/**
 * Empties the queue's in-memory list of files on the caller (no disk, no waiting), so a flush already running on the replay thread
 * ends after the batch in hand instead of sending the next ones while the files are still being deleted.
 */
private fun clearInMemoryQueue(queue: Any): Boolean = try {
    val inner = runCatching { privateFieldOf(queue, "innerQueue")!! }.getOrDefault(queue) // the Android wrapper holds the real queue
    // Taking the SDK's lock on the caller is safe: PostHogQueue.kt holds dequeLock only around in-memory deque calls (lines 67, 83,
    // 100, 178, 236, 287, 343, 399, 436, 476 of posthog 6.38.0) and does every file read, write and delete outside it, so the wait
    // is bounded by an in-memory removeAll over at most one batch, never by disk or network (checked in round 6).
    val lock = privateFieldOf(inner, "dequeLock")!!
    synchronized(lock) { (privateFieldOf(inner, "deque") as MutableCollection<*>).clear() }
    true
} catch (e: Throwable) {
    false
}

/**
 * The SDK's flush asks config.networkStatus (public) before it sends, and a flush task queued on the replay thread before an
 * opt-out runs before the clear queued by it. While [holds] is above zero this reports "not connected", so such a flush
 * sends nothing; the delete task lowers it once the queue is cleared. Stays installed, delegating, once added.
 */
private class FlushLatch(private val original: PostHogNetworkStatus?) : PostHogNetworkStatus {
    val holds = AtomicInteger()

    override fun isConnected() = holds.get() == 0 && original?.isConnected() != false

    override fun register(callback: () -> Unit) {
        original?.register(callback)
    }

    override fun unregister() {
        original?.unregister()
    }
}

private fun flushLatchOf(config: PostHogConfig): FlushLatch = synchronized(config) {
    (config.networkStatus as? FlushLatch) ?: FlushLatch(config.networkStatus).also { config.networkStatus = it }
}

private val pendingSecondPass = AtomicReference<Thread?>(null)

/** When the user last opted in again (Long.MAX_VALUE: not since the last opt-out); a late delete spares what was written at or after it. */
internal val optedInSince = AtomicLong(Long.MAX_VALUE)

/** Runs [pass] after a few seconds on a daemon thread; replaces and interrupts an earlier one. */
private fun scheduleSecondPass(pass: () -> Unit) {
    val secondPass = thread(start = false, isDaemon = true) {
        try {
            Thread.sleep(FALLBACK_SECOND_PASS_MS)
        } catch (_: InterruptedException) {
            return@thread
        }
        if (pendingSecondPass.get() === Thread.currentThread()) pass()
    }
    pendingSecondPass.getAndSet(secondPass)?.interrupt()
    secondPass.start()
}

/** An opt-in cancels the delayed delete, which would remove frames recorded after it, and marks what is newer than the opt-in as safe. */
internal fun cancelPendingReplayDrop() {
    optedInSince.set(System.currentTimeMillis())
    pendingSecondPass.getAndSet(null)?.interrupt()
}

private fun privateField(posthog: PostHogInterface, name: String): Any? =
    PostHog::class.java.getDeclaredField(name).apply { isAccessible = true }.get(posthog)

private fun privateFieldOf(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

internal fun onDaemonThread(task: () -> Unit) {
    thread(isDaemon = true) { task() }
}

private const val LOG_TAG = "ReplayOptOut"
private const val FALLBACK_SECOND_PASS_MS = 5_000L
private const val FAIL_CLOSED_SETTLE_MS = 100L
internal const val HOLD_TIMEOUT_MS = 10_000L
