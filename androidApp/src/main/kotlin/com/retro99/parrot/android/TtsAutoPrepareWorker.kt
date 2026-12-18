package com.retro99.parrot.android

import android.content.Context
import android.os.BatteryManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.retro99.base.StartupSignals
import com.retro99.base.autoPrepareHoldMs
import kotlinx.coroutines.delay
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.retro99.books.domain.pairing.NarrationPairer
import com.retro99.books.domain.pairing.PairState
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.tts.TtsAutomaticSliceResult
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
import com.retro99.reader.ui.tts.runAutomaticSliceAndFollow
import com.retro99.reader.ui.tts.pausedWhile
import com.retro99.reader.ui.tts.runAutomaticSliceWhileCool
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

class TtsAutoPrepareWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    override suspend fun doWork(): Result {
        // Start-up first (QA-BUG-0397): a job that revived the process must not compete with the shelf's first frame.
        while (true) {
            val hold = autoPrepareHoldMs(StartupSignals.shelfDrawn, SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
            if (hold <= 0L) break
            delay(minOf(hold, 250L))
        }
        val deadline = System.currentTimeMillis() + SLICE_MS
        val settings = try {
            get<GetReaderSettingsUseCase>()().first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Automatic preparation settings are unavailable", error)
            return Result.retry()
        }
        val queue = get<TtsChapterAudioQueue>()
        var slice: TtsAutomaticSliceResult? = null
        val didRun = try {
            runAutomaticPreparationIfEnabled(settings.prepareUpcomingWhileCharging) {
                Log.i(TAG, "Automatic preparation slice started")
                queue.refreshAutomaticQueue(deadline)
                slice = runAutomaticSliceAndFollow(
                    slice = {
                        withThermalHeat(applicationContext) { hot ->
                            // Pairing a book with its audiobook keeps the phone as busy as it can be: this waits for it like for heat.
                            val watching = CoroutineScope(currentCoroutineContext() + Job())
                            try {
                                val pairing = get<NarrationPairer>().state
                                val paused = pausedWhile(hot, pairing.map { it is PairState.Working }.stateIn(watching, SharingStarted.Eagerly, pairing.value is PairState.Working), watching)
                                runAutomaticSliceWhileCool(paused, deadline, System::currentTimeMillis) {
                                    queue.prepareAutomaticSlice(deadline)
                                }
                            } finally {
                                watching.cancel()
                            }
                        }
                    },
                    workWaits = queue::automaticWorkWaits,
                    scheduleNext = { TtsAutoPrepareWorkScheduler.followWithNextSlice(applicationContext) },
                )
            }
        } catch (cancelled: CancellationException) {
            Log.i(TAG, "Automatic preparation Worker cancelled; constraints lost or Worker stopped")
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Automatic preparation slice failed", error)
            return Result.retry()
        }
        if (!didRun) {
            return try {
                queue.disableAutomatic()
                Result.success()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Could not clear disabled automatic queue", error)
                Result.retry()
            }
        }
        return if (slice == TtsAutomaticSliceResult.FAILED) Result.retry() else Result.success()
    }

    private companion object {
        const val TAG = "TtsAutoPrepareWorker"
        const val SLICE_MS = 3 * 60 * 1_000L
    }
}

internal suspend fun runAutomaticPreparationIfEnabled(enabled: Boolean, work: suspend () -> Unit): Boolean {
    if (!enabled) return false
    work()
    return true
}

internal suspend fun refreshAutomaticPreparationQueueIfCharging(charging: Boolean, refresh: suspend () -> Unit) {
    if (charging) refresh()
}

internal fun automaticPreparationWorkRequest(): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<TtsAutoPrepareWorker>()
        .setConstraints(
            automaticPreparationConstraints(),
        )
        .build()

/**
 * The fallback that starts work again after a charge with nothing queued, a skip or a full
 * budget. Its first run waits one period: switching on already starts the one-time request,
 * and both starting in the same millisecond was two Workers for one job.
 */
internal fun automaticPreparationPeriodicWorkRequest(): PeriodicWorkRequest =
    PeriodicWorkRequestBuilder<TtsAutoPrepareWorker>(PERIODIC_MINUTES, TimeUnit.MINUTES)
        .setInitialDelay(PERIODIC_MINUTES, TimeUnit.MINUTES)
        .setConstraints(automaticPreparationConstraints())
        .build()

internal const val PERIODIC_MINUTES = 15L

private fun automaticPreparationConstraints() = Constraints.Builder()
    .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
    .setRequiresCharging(true)
    .setRequiresStorageNotLow(true)
    .build()

object TtsAutoPrepareWorkScheduler {
    fun enable(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            automaticPreparationPeriodicWorkRequest(),
        )
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            ONE_TIME_WORK,
            ExistingWorkPolicy.KEEP,
            automaticPreparationWorkRequest(),
        )
    }

    /**
     * The next slice, behind the one asking for it: it starts when that one returns, with
     * the same constraints, so it still waits for the charger and for storage.
     */
    fun followWithNextSlice(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            ONE_TIME_WORK,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            automaticPreparationWorkRequest(),
        )
    }

    fun disable(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_WORK)
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(ONE_TIME_WORK)
    }

    private const val PERIODIC_WORK = "parrot-prepare-upcoming-while-charging-periodic"
    private const val ONE_TIME_WORK = "parrot-prepare-upcoming-while-charging"
}

class TtsAutoPrepareSettingsObserver(
    context: Context,
    private val settings: GetReaderSettingsUseCase,
    private val queue: TtsChapterAudioQueue,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val enabled = MutableStateFlow(false)

    fun start() {
        scope.launch {
            settings().map { readerSettings -> readerSettings.prepareUpcomingWhileCharging }
                .distinctUntilChanged()
                .collectLatest { isEnabled ->
                    enabled.value = isEnabled
                    if (isEnabled) {
                        TtsAutoPrepareWorkScheduler.enable(appContext)
                        refreshWhileCharging()
                    } else {
                        TtsAutoPrepareWorkScheduler.disable(appContext)
                        try {
                            queue.disableAutomatic()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.w(TAG, "Could not clear automatic preparation queue", error)
                        }
                    }
                }
        }
        scope.launch {
            // A chapter asked for by hand stops the slice and no next one is asked for while
            // it is ahead. When it is done the work has to be started again; the request is
            // kept if one is already waiting or running, so this never doubles it.
            queue.automaticWorkWaiting
                .distinctUntilChanged()
                .catch { emit(false) }
                .collectLatest { waits ->
                    if (waits && enabled.value) TtsAutoPrepareWorkScheduler.enable(appContext)
                }
        }
        scope.launch {
            queue.listeningHistoryChanges
                .debounce(HISTORY_REFRESH_DEBOUNCE_MS)
                .catch { emit(Unit) }
                .collectLatest {
                    if (enabled.value) {
                        refreshWhileCharging()
                    }
                }
        }
    }

    private suspend fun refreshWhileCharging() {
        // The observer runs in the app process outside WorkManager's charging constraint.
        try {
            val charging = appContext.getSystemService(BatteryManager::class.java)?.isCharging == true
            refreshAutomaticPreparationQueueIfCharging(charging) { queue.refreshAutomaticQueue() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Could not refresh automatic preparation queue", error)
        }
    }

    private companion object {
        const val TAG = "TtsAutoPrepareObserver"
        const val HISTORY_REFRESH_DEBOUNCE_MS = 8_000L
    }
}
