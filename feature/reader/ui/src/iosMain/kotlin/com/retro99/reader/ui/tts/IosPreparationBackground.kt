package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.base.AppInitializer
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Single
import org.koin.mp.KoinPlatform
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import kotlin.time.Clock

/** The background time iOS lends an app that leaves the screen; a seam so tests can stand in for UIKit. */
interface IosBackgroundTime {
    /** About 30 seconds to finish; [onExpire] runs when iOS takes them back. Null when refused. */
    fun begin(onExpire: () -> Unit): Any?

    fun end(token: Any)
}

/**
 * What keeps chapters preparing on iPhone (plan 3.7, design D2), without UIKit so it can be
 * tested: while Parrot is open, or reading aloud in the background, the queue runs as on
 * Android. Leaving the app borrows `beginBackgroundTask`'s grace; when it ends (and read aloud
 * is not playing) the running chapter is stopped and goes back to the queue, kept on disk,
 * and [PreparationPause.PAUSED] tells the row. Coming back, or the overnight BG task, picks it up.
 */
class IosPreparationLifecycle(
    private val pauseState: PreparationPauseState,
    private val preparation: StateFlow<TtsChapterPreparationState>,
    /** Chapters asked for by hand are waiting or running ([TtsChapterAudioQueue.hasQueuedWork]). */
    private val hasQueuedWork: StateFlow<Boolean>,
    private val isReadingAloud: () -> Boolean,
    private val pause: () -> Unit,
    private val resume: () -> Unit,
    private val time: IosBackgroundTime,
    private val scope: CoroutineScope,
    /** iOS 26's continued-processing task holds the work, so leaving the app does not pause it. */
    private val continuedTaskRunning: () -> Boolean = { false },
) {
    @Volatile private var grace: Any? = null
    @Volatile private var pickingUp: Job? = null
    @Volatile private var pausedDone = 0

    private val hasWork: Boolean
        get() = hasQueuedWork.value || preparation.value is TtsChapterPreparationState.Running

    fun onBackground() {
        if (!hasWork || continuedTaskRunning() || grace != null) return
        grace = time.begin { graceEnded() } ?: run {
            graceEnded()
            null
        }
    }

    /** The grace is over (or was refused): stop and keep, unless read aloud keeps the app running. */
    fun graceEnded() {
        if (!isReadingAloud()) pauseKeepingWork()
        grace?.let(time::end)
        grace = null
    }

    fun onForeground() {
        grace?.let(time::end)
        grace = null
        if (pauseState.pause.value == PreparationPause.PAUSED) pickUp()
    }

    /** iOS took the time back: the chapter goes back to the queue with its sentences kept. */
    fun pauseKeepingWork() {
        if (!hasWork) return
        (preparation.value as? TtsChapterPreparationState.Running)?.let { running -> pausedDone = running.done }
        pickingUp?.cancel()
        pause()
        pauseState.set(PreparationPause.PAUSED)
    }

    /** "Picking up where it stopped…" until the first new sentence is saved, then the normal row. */
    fun pickUp() {
        pauseState.set(PreparationPause.RESUMING)
        resume()
        pickingUp?.cancel()
        pickingUp = scope.launch {
            withTimeoutOrNull(PICK_UP_WAIT_MS) {
                // The resumed run first walks past the kept sentences; a new one is past where it stopped.
                preparation.first { state -> state is TtsChapterPreparationState.Running && state.done > pausedDone }
            }
            if (pauseState.pause.value == PreparationPause.RESUMING) pauseState.set(PreparationPause.NONE)
        }
    }

    /**
     * The overnight `BGProcessingTask` (charging, idle): the hand-queued chapters first, as the
     * rows on Android look while charging, then [automatic] while there is time.
     */
    suspend fun runProcessing(automatic: suspend () -> Unit) {
        pauseState.set(PreparationPause.NONE)
        resume()
        hasQueuedWork.first { waiting -> !waiting }
        automatic()
    }

    /** The BG task's expiration: the running sentence is cancelled and the queue keeps the job. */
    fun processingExpired() = pauseKeepingWork()

    private companion object {
        const val PICK_UP_WAIT_MS = 120_000L
    }
}

/** UIKit's `beginBackgroundTask`. */
private object UiKitBackgroundTime : IosBackgroundTime {
    override fun begin(onExpire: () -> Unit): Any? {
        var id: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
        id = UIApplication.sharedApplication.beginBackgroundTaskWithName("com.retro99.parrot.tts-prepare") {
            onExpire()
            UIApplication.sharedApplication.endBackgroundTask(id)
        }
        return id.takeIf { it != UIBackgroundTaskInvalid }
    }

    override fun end(token: Any) = UIApplication.sharedApplication.endBackgroundTask(token as UIBackgroundTaskIdentifier)
}

/**
 * The iPhone's [PreparationKeepAlive]. There is no foreground service: the queue runs while the
 * app does, [IosPreparationLifecycle] stretches that past leaving the app, and on iOS 26 a chapter
 * asked for by hand gets a `BGContinuedProcessingTask` with iOS's own progress view (Swift,
 * [PreparationContinuedTaskBridge]). No notification (design D2).
 */
@Single
class IosPreparationKeepAlive : PreparationKeepAlive {
    @Volatile private var title: String? = null

    /** RA-19: the task's words in the app's language, read once when the app starts. */
    @Volatile private var words: PreparationTaskWords? = null

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            words = runCatching { PreparationTaskWords.load() }
                .onFailure { error -> Logger.withTag("IosPreparationKeepAlive").w(error) { "Task words not read" } }
                .getOrNull()
        }
    }

    @Volatile private var fallbackLogged = false

    /** Never skips iOS's task: before the app's strings are read (or if they cannot be), English. */
    private fun words(): PreparationTaskWords = words ?: PreparationTaskWords.ENGLISH.also {
        if (!fallbackLogged) {
            fallbackLogged = true
            Logger.withTag("IosPreparationKeepAlive").i { "Task words not read yet: English" }
        }
    }

    override fun start() {
        // iOS refuses it (or is older than 26): the lifecycle's grace and the BG task still apply.
        val bridge = PreparationContinuedTaskRegistry.bridge ?: return
        val words = words()
        PreparationContinuedTaskRegistry.running = bridge.begin(words.title(title), words.starting)
    }

    override fun update(state: TtsChapterPreparationState) {
        if (state !is TtsChapterPreparationState.Running || state.isAutomatic) return
        title = state.chapterTitle
        val words = words()
        if (PreparationContinuedTaskRegistry.running) {
            PreparationContinuedTaskRegistry.bridge?.update(
                words.title(state.chapterTitle),
                words.progress(state.done.toLong(), state.total.toLong()),
                state.done.toLong(),
                state.total.toLong(),
            )
        }
    }

    override fun stop(state: TtsChapterPreparationState) {
        if (!PreparationContinuedTaskRegistry.running) return
        PreparationContinuedTaskRegistry.running = false
        PreparationContinuedTaskRegistry.bridge?.end(state is TtsChapterPreparationState.Completed)
    }
}

/** iOS 26's `BGContinuedProcessingTask`, from Swift (`iOSApp.swift`); older iOS registers none. */
interface PreparationContinuedTaskBridge {
    /** Submits the task while the app is in front; false when iOS refuses or is older than 26. Words come ready to show. */
    fun begin(title: String, subtitle: String): Boolean

    fun update(title: String, subtitle: String, done: Long, total: Long)

    fun end(success: Boolean)
}

object PreparationContinuedTaskRegistry {
    var bridge: PreparationContinuedTaskBridge? = null

    // Kept here, not on the lifecycle: the keep-alive can start at app start before that exists.
    @Volatile internal var running: Boolean = false

    fun register(bridge: PreparationContinuedTaskBridge) {
        this.bridge = bridge
    }

    /** iOS took the continued task back: as the grace ending. */
    fun expired() {
        running = false
        IosPreparationBackground.lifecycle?.pauseKeepingWork()
    }
}

/**
 * The app side of `com.retro99.parrot.tts-prepare` and of leaving the app. Swift registers the
 * `BGProcessingTask` and calls [runProcessingTask] / [expireProcessingTask]; it submits the
 * request when [shouldSchedule] says there is work.
 */
@Single(binds = [AppInitializer::class, IosPreparationBackground::class])
class IosPreparationBackground(
    private val queue: TtsChapterAudioQueue,
    private val preparation: TtsChapterPreparationJob,
    private val engine: TtsReadAloudEngine,
    private val pauseState: PreparationPauseState,
) : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun initialize() {
        scope.launch {
            readerSettings().map { it.prepareUpcomingWhileCharging }.distinctUntilChanged().collectLatest { enabled ->
                if (!enabled) {
                    try {
                        queue.disableAutomatic()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Logger.withTag(TAG).w(error) { "Could not clear automatic preparation queue" }
                    }
                }
            }
        }
        val queued = queue.hasQueuedWork.stateIn(scope, SharingStarted.Eagerly, false)
        val lifecycle = IosPreparationLifecycle(
            pauseState = pauseState,
            preparation = preparation.state,
            hasQueuedWork = queued,
            isReadingAloud = { engine.isSessionRunning.value },
            pause = queue::pauseForBackground,
            resume = queue::resumeFromBackground,
            time = UiKitBackgroundTime,
            scope = scope,
            continuedTaskRunning = { PreparationContinuedTaskRegistry.running },
        )
        IosPreparationBackground.lifecycle = lifecycle
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { _ ->
            lifecycle.onBackground()
        }
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { _ ->
            lifecycle.onForeground()
        }
    }

    companion object {
        const val TASK_IDENTIFIER = "com.retro99.parrot.tts-prepare"

        internal var lifecycle: IosPreparationLifecycle? = null
        private var processing: Job? = null

        private fun background(): IosPreparationBackground? =
            KoinPlatform.getKoinOrNull()?.getOrNull<IosPreparationBackground>()

        /** Whether to submit the BG task on leaving the app: chapters queued by hand, or "while charging" is on. */
        fun shouldSchedule(onAnswer: (Boolean) -> Unit) {
            val app = background() ?: return onAnswer(false)
            MainScope().launch {
                val answer = runCatching {
                    app.queue.hasQueuedWork.first() ||
                        app.getSettings().prepareUpcomingWhileCharging
                }.getOrDefault(false)
                onAnswer(answer)
            }
        }

        /** The BG task started: the queue first, then automatic slices while there is time. */
        fun runProcessingTask(onDone: (Boolean) -> Unit) {
            val app = background()
            val life = lifecycle
            if (app == null || life == null) return onDone(false)
            processing?.cancel()
            processing = app.scope.launch {
                val ok = runCatching { life.runProcessing { app.prepareAutomatically() } }
                    .onFailure { error -> Logger.withTag(TAG).w(error) { "Background preparation stopped" } }
                    .isSuccess
                onDone(ok)
            }
        }

        /** iOS's expiration handler: cancel the running sentence; the queue keeps the job. */
        fun expireProcessingTask() {
            processing?.cancel()
            processing = null
            lifecycle?.processingExpired()
        }

        private const val TAG = "IosPreparationBackground"
        private const val SLICE_MS = 3 * 60 * 1_000L
    }

    private fun readerSettings() = KoinPlatform.getKoin().get<GetReaderSettingsUseCase>()()

    private suspend fun getSettings() = readerSettings().first()

    /** Android's Worker turn, slice after slice until iOS says stop or nothing waits. */
    private suspend fun prepareAutomatically() {
        while (getSettings().prepareUpcomingWhileCharging) {
            val deadline = Clock.System.now().toEpochMilliseconds() + SLICE_MS
            queue.refreshAutomaticQueue(deadline)
            var again = false
            runAutomaticSliceAndFollow(
                slice = { queue.prepareAutomaticSlice(deadline) },
                workWaits = queue::automaticWorkWaits,
                scheduleNext = { again = true },
            )
            if (!again) return
        }
    }
}
