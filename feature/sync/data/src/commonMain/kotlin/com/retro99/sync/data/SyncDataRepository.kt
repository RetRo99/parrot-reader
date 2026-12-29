package com.retro99.sync.data

import co.touchlab.kermit.Logger
import com.retro99.sync.domain.BookIdReconciler
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.FileTransferStatus
import com.retro99.sync.domain.FileTransferStatusSource
import com.retro99.sync.domain.SyncPhase
import com.retro99.sync.domain.SyncPhaseReporter
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncStatus
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.BillingAnalyticsEvent
import com.retro99.analytics.api.SyncAnalyticsEvent
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.database.api.sync.SyncCheckpoint
import com.retro99.database.api.sync.SyncCheckpointDatabase
import kotlin.time.Clock
import kotlin.time.TimeSource
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import org.koin.core.annotation.Provided

/**
 * Application-facing synchronization coordinator.
 *
 * All callers share one in-flight pass. Requests arriving during that pass are
 * merged and run after the current pass without starting a competing network
 * drain. This keeps manual, lifecycle, and background triggers on one path.
 */
class SyncDataRepository(
    @Provided private val syncPass: SyncPass,
    @Provided private val executionContextProvider: SyncExecutionContextProvider,
    @Provided private val syncOutboxPreflight: SyncOutboxPreflight,
    @Provided private val destinations: List<SyncDestination> = emptyList(),
    @Provided private val fileTransferStatusSources: List<FileTransferStatusSource> = emptyList(),
    @Provided internal val syncCheckpointDatabase: SyncCheckpointDatabase? = null,
    @Provided private val analytics: Analytics? = null,
    @Provided private val preferences: Preferences? = null,
    @Provided private val bookIdReconciler: BookIdReconciler? = null,
) : SyncRepository {
    private val mutex = Mutex()

    /** How long a book open waits for a run that was already going; the reader's own wait for KOReader is the same. */
    internal var openWaitMillis = 3_000L
    private var activeRun: ActiveRun? = null
    private val syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.Idle())
    private val transferStatuses = MutableStateFlow(
        List<FileTransferStatus?>(fileTransferStatusSources.size) { null },
    )
    private val status = MutableStateFlow<SyncStatus>(SyncStatus.Idle())
    private val diagnosticsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val diagnosticsLoadJob: Job = diagnosticsScope.launch {
        val checkpoint = try {
            syncCheckpointDatabase?.getCheckpoint(
                destinationId = DIAGNOSTICS_DESTINATION_ID,
                remoteAccountId = DIAGNOSTICS_ACCOUNT_ID,
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // The local profile database may not exist until onboarding completes.
            null
        }
        checkpoint?.toStatus()?.let { persistedStatus ->
            syncLog.d { "restored saved status ${persistedStatus.describe()} (checkpoint status=${checkpoint.status})" }
            syncStatus.value = persistedStatus
            publishStatus()
        }
    }

    /** Lets an isolated destination report trouble between runs; set up on first use so building the repository asks nothing of it. */
    private val issueReporting: Unit by lazy {
        // What the last session left (QA-BUG-0297), so a refused login shows at app start, not after the first run. Kept by the
        // destination's id, so a renamed destination still finds its problem; a destination no longer configured loses its.
        val isolated = destinations.filter { it.isolatesFailures }
        // QA-BUG-0349: the saved problem is found by id, so an id that is only the label would be lost on a rename.
        isolated.forEach { require(it.id != it.label) { "An isolating destination must override SyncDestination.id: ${it.label}" } }
        val kept = storedIssues()
        synchronized(issuesLock) {
            destinationIssues.value = isolated.mapNotNull { destination -> kept[destination.id]?.let { destination.label to it } }.toMap()
            if (kept.keys.any { id -> isolated.none { it.id == id } }) storeIssues(destinationIssues.value)
        }
        destinations.filter { it.isolatesFailures }.forEach { destination ->
            destination.onIssue { message ->
                updateIssues { issues -> if (message == null) issues - destination.label else issues + (destination.label to message) }
            }
        }
    }

    init {
        fileTransferStatusSources.forEachIndexed { index, source ->
            diagnosticsScope.launch {
                source.observe().collect { transferStatus ->
                    transferStatuses.update { current ->
                        current.toMutableList().also { statuses -> statuses[index] = transferStatus }
                    }
                    publishStatus()
                }
            }
        }
    }

    override fun observeStatus(): StateFlow<SyncStatus> = status.asStateFlow()

    private val destinationIssues = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Change and save under one lock (QA-BUG-0349): two destinations reporting at once cannot store an older map last. */
    private val issuesLock = SynchronizedObject()

    private fun storedIssues(): Map<String, String> = try {
        preferences?.getObject<Map<String, String>>(PreferencesKey.SyncDestinationIssues).orEmpty()
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        emptyMap()
    }

    /** [issues] (by label) kept by destination id; none removes the entry. */
    private fun storeIssues(issues: Map<String, String>) {
        if (preferences == null) return
        val byId = destinations.filter { it.isolatesFailures && it.label in issues }.associate { it.id to issues.getValue(it.label) }
        try {
            if (byId.isEmpty()) preferences.remove(PreferencesKey.SyncDestinationIssues) else preferences.putObject(PreferencesKey.SyncDestinationIssues, byId)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // A store that cannot be written only loses the head start at the next start; the run goes on.
        }
    }

    /** Every change to the issues is kept, a cleared one removed, so the next start knows what this one knew. */
    private fun updateIssues(change: (Map<String, String>) -> Map<String, String>) = synchronized(issuesLock) {
        val before = destinationIssues.value
        destinationIssues.update(change)
        val after = destinationIssues.value
        if (after != before) storeIssues(after)
    }

    override fun observeDestinationIssues(): StateFlow<Map<String, String>> {
        issueReporting
        return destinationIssues.asStateFlow()
    }

    override suspend fun sync(): SyncResult {
        return requestSync(SyncRequest())
    }

    override suspend fun requestSync(request: SyncRequest): SyncResult {
        val (run, owner) = mutex.withLock {
            val existing = activeRun
            if (existing != null) {
                existing.pendingRequest = (existing.pendingRequest ?: existing.activeRequest)
                    .merge(request)
                existing to false
            } else {
                ActiveRun(request).also { activeRun = it } to true
            }
        }

        if (!owner) {
            if (request.reason != SyncTriggerReason.BOOK_OPEN) return run.result.await()
            // Opening a book never waits longer than the open allows for a run it joined (a close-time push held by a server that
            // does not answer): the request still runs after that run, and what it brings is applied when it arrives.
            return withTimeoutOrNull(openWaitMillis) { run.result.await() } ?: SyncResult.Completed(0, 0, 0)
        }
        issueReporting

        diagnosticsLoadJob.join()
        val lastSuccessfulAt = syncStatus.value.lastSuccessfulAt()
        val previousPendingCount = syncStatus.value.pendingCountOrNull() ?: 0
        reportPhase(SyncPhase.PREPARING)
        val startedAt = TimeSource.Monotonic.markNow()

        var lastResult: SyncResult = SyncResult.Failed("Synchronization did not execute")
        try {
            while (true) {
                val nextRequest = mutex.withLock {
                    val pending = run.pendingRequest
                    if (pending == null) {
                        if (activeRun === run) activeRun = null
                        null
                    } else {
                        run.pendingRequest = null
                        pending
                    }
                } ?: break

                run.activeRequest = nextRequest
                val execution = executionContextProvider.withPinnedContext { context ->
                    // Before the first push: a book that still has its profile id is renamed to its account id.
                    try {
                        bookIdReconciler?.reconcile()
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        // The next pass tries again; the books keep working under their current ids meanwhile.
                        Logger.withTag("SyncDataRepository").w(exception) { "Book ids were not all reconciled" }
                    }
                    syncOutboxPreflight.bindUnassignedMutations(context.remoteAccountId)
                    syncPass.execute(nextRequest, context, ::reportPhase)
                }
                val cloudResult = when (execution) {
                    is SyncExecutionResult.Ready -> execution.value
                    SyncExecutionResult.NotConfigured -> SyncResult.NotConfigured
                    SyncExecutionResult.NotAuthenticated -> SyncResult.NotAuthenticated
                    SyncExecutionResult.ProfileNotLinked -> SyncResult.ProfileNotLinked
                    SyncExecutionResult.SyncDisabled -> SyncResult.SyncDisabled
                    is SyncExecutionResult.Failed -> SyncResult.Failed(execution.message)
                }
                val destinationResults = destinations.mapNotNull { destination ->
                    val result = try {
                        destination.execute(nextRequest, ::reportPhase)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        SyncResult.Failed(
                            exception.message ?: "Synchronization destination failed",
                        )
                    }
                    if (!destination.isolatesFailures) return@mapNotNull result
                    // An extra destination's trouble is its own: shown beside the run, never in it. An outage stays
                    // shown until a run really exchanges something (null: nothing was due, so nothing was learned).
                    updateIssues { issues ->
                        when (result) {
                            null -> issues
                            is SyncResult.Failed -> issues + (destination.label to result.message)
                            is SyncResult.Offline -> issues + (destination.label to offlineIssue(destination.label, result.pendingMutationCount))
                            else -> issues - destination.label
                        }
                    }
                    result.takeUnless { it is SyncResult.Failed || it is SyncResult.Offline }
                }
                syncLog.d { "pass: cloud=${cloudResult::class.simpleName}${(cloudResult as? SyncResult.Failed)?.let { "(${it.message})" }.orEmpty()} destinations=${destinationResults.map { it::class.simpleName }}" }
                lastResult = combineResults(cloudResult, destinationResults)
            }
            run.result.complete(lastResult)
            val terminalStatus = lastResult.toStatus(previousPendingCount, lastSuccessfulAt)
            syncLog.d { "run finished: result=${lastResult::class.simpleName} -> status ${terminalStatus.describe()}" }
            syncStatus.value = terminalStatus
            publishStatus()
            persistStatus(terminalStatus)
            logCompletedRun(
                request = request,
                result = lastResult,
                durationMs = startedAt.elapsedNow().inWholeMilliseconds,
            )
            return lastResult
        } catch (exception: CancellationException) {
            mutex.withLock {
                if (activeRun === run) activeRun = null
            }
            syncStatus.value = SyncStatus.Idle(lastSuccessfulAt, previousPendingCount)
            publishStatus()
            run.result.cancel(exception)
            throw exception
        } catch (exception: Throwable) {
            // Throwable: the web's fetch engine fails an offline request with kotlin.Error, and
            // a run left open here makes every later sync wait on it.
            mutex.withLock {
                if (activeRun === run) activeRun = null
            }
            val failed = SyncResult.Failed(
                exception.message ?: "Synchronization failed",
            )
            val terminalStatus = failed.toStatus(previousPendingCount, lastSuccessfulAt)
            syncLog.d(exception) { "run threw: status ${terminalStatus.describe()}" }
            syncStatus.value = terminalStatus
            publishStatus()
            persistStatus(terminalStatus)
            logCompletedRun(
                request = request,
                result = failed,
                durationMs = startedAt.elapsedNow().inWholeMilliseconds,
            )
            run.result.complete(failed)
            return failed
        }
    }

    private fun logCompletedRun(
        request: SyncRequest,
        result: SyncResult,
        durationMs: Long,
    ) {
        val completed = result as? SyncResult.Completed
        runCatching {
            // One event per day (QA-BUG-3300): sum runs into the stored day; send the day that just ended.
            val step = addSyncRun(
                stored = SyncDailyTotals.decode(preferences?.getStringOrNull(PreferencesKey.SyncDailyTotals)),
                today = todayProvider(),
                failed = result is SyncResult.Failed,
                pushed = completed?.pushedMutationCount ?: 0,
                pulled = completed?.pulledChangeCount ?: 0,
                destinations = destinations.size,
                durationMs = durationMs,
            )
            val limit = (result as? SyncResult.Failed)?.let { cloudLimitType(it.message) }
                ?.takeIf { it !in step.current.limitsSent }
            val current = if (limit == null) step.current else step.current.copy(limitsSent = step.current.limitsSent + limit)
            preferences?.putString(PreferencesKey.SyncDailyTotals, current.encode())
            step.finished?.let { analytics?.logEvent(it.toEvent()) }
            limit?.let { analytics?.logEvent(BillingAnalyticsEvent.LimitReached(it)) }
        }
    }

    /** The local calendar day; tests move it. */
    internal var todayProvider: () -> String = {
        Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    }

    private fun reportPhase(
        phase: SyncPhase,
        completedItems: Int = 0,
        totalItems: Int? = null,
    ) {
        syncStatus.value = SyncStatus.Running(
            phase = phase,
            completedItems = completedItems,
            totalItems = totalItems,
        )
        publishStatus()
    }

    private fun publishStatus() {
        status.update { mergeTransferStatuses(syncStatus.value, transferStatuses.value) }
        // QA-BUG-3904: the card shows this value, so a failure on it names its origin here.
        val shown = status.value
        if (shown is SyncStatus.Failed || shown is SyncStatus.Offline) {
            syncLog.d { "published ${shown.describe()}; run status ${syncStatus.value.describe()}; transfers ${transferStatuses.value.filterNotNull().map { "${it.phase}/active=${it.activeItems}/error=${it.error}" }}" }
        }
    }

    private fun combineResults(
        cloudResult: SyncResult,
        destinationResults: List<SyncResult>,
    ): SyncResult {
        val results = buildList {
            add(cloudResult)
            addAll(destinationResults)
        }
        val failures = results.filterIsInstance<SyncResult.Failed>()
        if (failures.isNotEmpty()) {
            return SyncResult.Failed(
                failures.joinToString(separator = "; ") { failure -> failure.message },
            )
        }

        val offlineResults = results.filterIsInstance<SyncResult.Offline>()
        if (offlineResults.isNotEmpty()) {
            return SyncResult.Offline(
                pendingMutationCount = results.sumOf { result ->
                    when (result) {
                        is SyncResult.Offline -> result.pendingMutationCount
                        is SyncResult.Completed -> result.pendingMutationCount
                        else -> 0
                    }
                },
            )
        }

        val completed = results.filterIsInstance<SyncResult.Completed>()
        if (completed.isNotEmpty()) {
            return SyncResult.Completed(
                pushedMutationCount = completed.sumOf { result -> result.pushedMutationCount },
                pulledChangeCount = completed.sumOf { result -> result.pulledChangeCount },
                pendingMutationCount = completed.sumOf { result -> result.pendingMutationCount },
            )
        }

        return results.first()
    }

    private class ActiveRun(request: SyncRequest) {
        val result = CompletableDeferred<SyncResult>()
        var pendingRequest: SyncRequest? = request
        var activeRequest: SyncRequest? = null
    }
}

private fun offlineIssue(label: String, waiting: Int): String =
    "$label: server not reachable" + if (waiting > 0) ", $waiting waiting" else ""

private val syncLog = Logger.withTag("SyncStatus")

private fun SyncStatus.describe(): String = when (this) {
    is SyncStatus.Failed -> "Failed(error=$error, lastSuccessfulAt=$lastSuccessfulAt)"
    is SyncStatus.Offline -> "Offline(lastSuccessfulAt=$lastSuccessfulAt)"
    else -> this::class.simpleName.orEmpty()
}

private const val DIAGNOSTICS_DESTINATION_ID = "__application_sync_status__"
private const val DIAGNOSTICS_ACCOUNT_ID = "__application__"

private fun SyncResult.toStatus(
    pendingCount: Int,
    lastSuccessfulAt: String?,
): SyncStatus {
    return when (this) {
        is SyncResult.Completed -> SyncStatus.Completed(
            pushedCount = pushedMutationCount,
            pulledCount = pulledChangeCount,
            pendingCount = pendingMutationCount,
            completedAt = Clock.System.now().toString(),
        )
        SyncResult.NotConfigured,
        SyncResult.NotAuthenticated,
        SyncResult.ProfileNotLinked,
        SyncResult.SyncDisabled,
        -> SyncStatus.Disabled
        is SyncResult.Offline -> SyncStatus.Offline(this.pendingMutationCount, lastSuccessfulAt)
        is SyncResult.Failed -> SyncStatus.Failed(
            error = message,
            pendingCount = pendingCount,
            canRetry = true,
            lastSuccessfulAt = lastSuccessfulAt,
        )
    }
}

private fun SyncCheckpoint.toStatus(): SyncStatus? {
    return when (status) {
        "up_to_date", "pending" -> SyncStatus.Idle(lastSuccessfulAt, pendingMutationCount)
        "offline" -> SyncStatus.Offline(pendingMutationCount, lastSuccessfulAt)
        "failed" -> SyncStatus.Failed(
            error = lastError ?: "Synchronization failed",
            pendingCount = pendingMutationCount,
            canRetry = true,
            lastSuccessfulAt = lastSuccessfulAt,
        )
        "action_required" -> SyncStatus.Disabled
        else -> null
    }
}

private fun SyncStatus.lastSuccessfulAt(): String? {
    return when (this) {
        SyncStatus.Disabled -> null
        is SyncStatus.Idle -> lastSuccessfulAt
        is SyncStatus.Offline -> lastSuccessfulAt
        is SyncStatus.Failed -> lastSuccessfulAt
        is SyncStatus.Completed -> completedAt
        is SyncStatus.Running,
        -> null
    }
}

private fun SyncStatus.pendingCountOrNull(): Int? {
    return when (this) {
        is SyncStatus.Idle -> pendingCount
        is SyncStatus.Offline -> pendingCount
        is SyncStatus.Failed -> pendingCount
        is SyncStatus.Completed -> pendingCount
        else -> null
    }
}

private fun mergeTransferStatuses(
    syncStatus: SyncStatus,
    transferStatuses: List<FileTransferStatus?>,
): SyncStatus {
    val activeTransfers = transferStatuses.filterNotNull().filter { transfer ->
        transfer.activeItems > 0 || transfer.bytesTransferred > 0 || transfer.error != null
    }
    if (activeTransfers.isEmpty()) return syncStatus

    val failures = activeTransfers.filter { transfer -> transfer.error != null }
    if (failures.isNotEmpty()) {
        return SyncStatus.Failed(
            error = failures.mapNotNull { transfer -> transfer.error }.distinct().joinToString("; "),
            pendingCount = activeTransfers.sumOf { transfer -> transfer.activeItems },
            canRetry = failures.all { transfer -> transfer.canRetry },
            lastSuccessfulAt = syncStatus.lastSuccessfulAt(),
        )
    }
    if (syncStatus is SyncStatus.Failed) return syncStatus

    val totalItems = activeTransfers.takeIf { transfers ->
        transfers.all { transfer -> transfer.totalItems != null }
    }?.sumOf { transfer -> transfer.totalItems ?: 0 }
    val totalBytes = activeTransfers.takeIf { transfers ->
        transfers.all { transfer -> transfer.totalBytes != null }
    }?.sumOf { transfer -> transfer.totalBytes ?: 0L }
    val activeItems = activeTransfers.sumOf { transfer -> transfer.activeItems }
    val hasUploads = activeTransfers.any {
        it.phase == SyncPhase.UPLOADING_FILES || it.phase == SyncPhase.TRANSFERRING_FILES
    }
    val hasDownloads = activeTransfers.any {
        it.phase == SyncPhase.DOWNLOADING_FILES || it.phase == SyncPhase.TRANSFERRING_FILES
    }
    val phase = when {
        hasUploads && hasDownloads -> SyncPhase.TRANSFERRING_FILES
        hasUploads -> SyncPhase.UPLOADING_FILES
        hasDownloads -> SyncPhase.DOWNLOADING_FILES
        else -> activeTransfers.first().phase
    }

    return SyncStatus.Running(
        phase = phase,
        completedItems = totalItems?.minus(activeItems)?.coerceAtLeast(0) ?: 0,
        totalItems = totalItems,
        bytesTransferred = activeTransfers.sumOf { transfer -> transfer.bytesTransferred },
        totalBytes = totalBytes,
    )
}

private suspend fun SyncDataRepository.persistStatus(status: SyncStatus) {
    val database = syncCheckpointDatabase ?: return
    val now = Clock.System.now().toString()
    val checkpoint = when (status) {
        SyncStatus.Disabled -> SyncCheckpoint(
            destinationId = DIAGNOSTICS_DESTINATION_ID,
            remoteAccountId = DIAGNOSTICS_ACCOUNT_ID,
            cursor = null,
            updatedAt = now,
            status = "action_required",
        )
        is SyncStatus.Idle,
        is SyncStatus.Running,
        -> return
        is SyncStatus.Completed -> SyncCheckpoint(
            destinationId = DIAGNOSTICS_DESTINATION_ID,
            remoteAccountId = DIAGNOSTICS_ACCOUNT_ID,
            cursor = null,
            updatedAt = now,
            status = if (status.pendingCount > 0) "pending" else "up_to_date",
            pendingMutationCount = status.pendingCount,
            lastSuccessfulAt = status.completedAt,
        )
        is SyncStatus.Offline -> SyncCheckpoint(
            destinationId = DIAGNOSTICS_DESTINATION_ID,
            remoteAccountId = DIAGNOSTICS_ACCOUNT_ID,
            cursor = null,
            updatedAt = now,
            status = "offline",
            pendingMutationCount = status.pendingCount,
            lastSuccessfulAt = status.lastSuccessfulAt,
        )
        is SyncStatus.Failed -> SyncCheckpoint(
            destinationId = DIAGNOSTICS_DESTINATION_ID,
            remoteAccountId = DIAGNOSTICS_ACCOUNT_ID,
            cursor = null,
            updatedAt = now,
            status = "failed",
            pendingMutationCount = status.pendingCount,
            lastError = status.error,
            lastSuccessfulAt = status.lastSuccessfulAt,
        )
    }
    try {
        database.saveCheckpoint(checkpoint)
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        // Diagnostics must never turn a completed sync into a failed sync.
    }
}

private fun SyncRequest?.merge(next: SyncRequest): SyncRequest {
    if (this == null) return next
    return SyncRequest(
        reason = next.reason,
        scope = mergeScope(scope, next.scope),
        urgency = if (urgency == com.retro99.sync.domain.SyncUrgency.URGENT ||
            next.urgency == com.retro99.sync.domain.SyncUrgency.URGENT
        ) {
            com.retro99.sync.domain.SyncUrgency.URGENT
        } else {
            com.retro99.sync.domain.SyncUrgency.ROUTINE
        },
        routineSchedule = next.routineSchedule,
    )
}

private fun mergeScope(
    first: com.retro99.sync.domain.SyncScope,
    second: com.retro99.sync.domain.SyncScope,
): com.retro99.sync.domain.SyncScope {
    return when {
        first is com.retro99.sync.domain.SyncScope.All ||
            second is com.retro99.sync.domain.SyncScope.All ->
            com.retro99.sync.domain.SyncScope.All

        first is com.retro99.sync.domain.SyncScope.Books &&
            second is com.retro99.sync.domain.SyncScope.Books ->
            com.retro99.sync.domain.SyncScope.Books(first.bookIds + second.bookIds)

        else -> com.retro99.sync.domain.SyncScope.All
    }
}
