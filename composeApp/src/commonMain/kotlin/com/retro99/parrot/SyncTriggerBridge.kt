package com.retro99.parrot

import com.retro99.base.AppInitializer
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single
import kotlin.time.Duration.Companion.seconds

/** Platform-callable entry points for app lifecycle and connectivity events. */
object SyncTriggerBridge {
    val shared: SyncTriggerBridge = this

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var syncNowUseCase: SyncNowUseCase? = null
    private var recoveryJob: Job? = null
    private var connectivityJob: Job? = null

    internal fun install(syncNowUseCase: SyncNowUseCase) {
        this.syncNowUseCase = syncNowUseCase
    }

    fun onStartup() = request(SyncTriggerReason.STARTUP)

    fun onForeground() {
        request(SyncTriggerReason.LIFECYCLE)
        RecapTriggerBridge.onForeground()
    }

    fun onBackground() = request(
        reason = SyncTriggerReason.LIFECYCLE,
        urgency = SyncUrgency.URGENT,
    )

    fun onConnectivityRestored() = onConnectivityRestored(retry = true)

    /** [retry] false: one sync, for Android, whose SyncRecoveryWorker retries with backoff. */
    fun onConnectivityRestored(retry: Boolean) {
        syncNowUseCase?.let { useCase ->
            connectivityJob?.cancel()
            connectivityJob = scope.launch {
                syncUntilSettled(attempts = if (retry) 7 else 1) {
                    useCase(SyncRequest(reason = SyncTriggerReason.CONNECTIVITY))
                }
            }
        }
        RecapTriggerBridge.onConnectivityRestored()
    }

    /** Runs one persisted-background recovery pass and reports completion to the platform. */
    fun onRecovery(onComplete: (Boolean) -> Unit) {
        val useCase = syncNowUseCase
        if (useCase == null) {
            onComplete(false)
            return
        }
        recoveryJob?.cancel()
        recoveryJob = scope.launch {
            val succeeded = try {
                val result = useCase(
                    SyncRequest(
                        reason = SyncTriggerReason.RECOVERY,
                        urgency = SyncUrgency.ROUTINE,
                    ),
                )
                result !is SyncResult.Failed && result !is SyncResult.Offline
            } catch (_: Exception) {
                false
            }
            onComplete(succeeded)
            recoveryJob = null
        }
    }

    fun cancelRecovery() {
        recoveryJob?.cancel()
        recoveryJob = null
    }

    private fun request(
        reason: SyncTriggerReason,
        urgency: SyncUrgency = SyncUrgency.ROUTINE,
    ) {
        val useCase = syncNowUseCase ?: return
        scope.launch {
            useCase(
                SyncRequest(
                    reason = reason,
                    urgency = urgency,
                ),
            )
        }
    }
}

/**
 * The network can be back before the server answers, and one failed sync then shows "Can't sync
 * right now" until the user taps Try again. Android's SyncRecoveryWorker retries with backoff; the
 * web and iOS, which only have this bridge, try again after 2, 4 … 64 s.
 */
internal suspend fun syncUntilSettled(attempts: Int = 7, sync: suspend () -> SyncResult) {
    repeat(attempts) { attempt ->
        val result = sync()
        if (result !is SyncResult.Failed && result !is SyncResult.Offline) return
        if (attempt < attempts - 1) delay((2L shl attempt).seconds)
    }
}

@Single(binds = [AppInitializer::class])
class SyncTriggerInitializer(
    private val syncNowUseCase: SyncNowUseCase,
) : AppInitializer {
    override fun initialize() {
        SyncTriggerBridge.install(syncNowUseCase)
    }
}
