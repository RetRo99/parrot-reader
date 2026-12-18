package com.retro99.server.dropbox

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** What a server's shelf is doing, in the words of the design's shelf and Settings states. */
sealed interface DropboxPhase {
    data object Idle : DropboxPhase
    class Scanning(val found: Int) : DropboxPhase
    /** No connection: the scan carries on when it is back. */
    data object Paused : DropboxPhase
    data object Reconnect : DropboxPhase
    data object FolderGone : DropboxPhase
    /** Dropbox asked Parrot to slow down. */
    data object Slow : DropboxPhase
    /** 403: the Dropbox team may limit apps like Parrot. */
    data object TeamLimit : DropboxPhase
}

class DropboxStatus(
    val folderName: String?,
    val folderPath: String?,
    val bookCount: Int,
    val lastSyncMs: Long,
    val phase: DropboxPhase,
    /** The token is known to hold the write scope (QA-BUG-0138: the Libraries card said read only after a re-consent). */
    val canWrite: Boolean = false,
    /** A write failed or the token lacks the scope: sharing prepared audio needs the user to allow saving. */
    val needsWrite: Boolean = false,
    /** False for a token never checked for the write scope (connected before it was tracked): not known to be read only. */
    val writeKnown: Boolean = true,
) {
    override fun toString() = "DropboxStatus"
}

/** Runs and tracks the scans the screens start (choose a folder, refresh), one per server. */
open class DropboxSync(
    private val scope: CoroutineScope,
    private val library: suspend (String) -> DropboxLibrary?,
    private val states: DropboxStateStore,
    private val count: suspend (String) -> Int,
    private val tickMs: Long = 1_000,
) {
    private val live = MutableStateFlow<Map<String, DropboxPhase>>(emptyMap())
    private val jobs = mutableMapOf<String, Job>()

    /** Changes when a scan starts, makes progress or ends; read [status] for the numbers. */
    val phases: StateFlow<Map<String, DropboxPhase>> = live

    fun choose(serverId: String, path: String, name: String?): Job = launchScan(serverId) { lib ->
        lib.changeFolder(path, name, setName = true)
    }

    open fun refresh(serverId: String): Job = launchScan(serverId) { it.sync(force = true) }

    open suspend fun status(serverId: String): DropboxStatus {
        library(serverId) // notes a stored token this device cannot open (needsReconnect) before the state is read
        val state = states.get(serverId)
        val phase = live.value[serverId] ?: when {
            state.needsReconnect -> DropboxPhase.Reconnect
            state.folderMissing -> DropboxPhase.FolderGone
            else -> DropboxPhase.Idle
        }
        return DropboxStatus(state.folderName, state.folderPath, count(serverId), state.lastSyncMs, phase, state.writeGranted == true, state.needsWritePermission, state.writeGranted != null || state.needsWritePermission)
    }

    /**
     * Before a disconnect clears anything: ends this runner's scan, then waits out any other (the
     * shelf's own refresh) by taking the library's lock with no folder left to scan.
     */
    suspend fun stop(serverId: String) {
        jobs.remove(serverId)?.let { it.cancel(); it.join() }
        val lib = library(serverId)
        states.update(serverId) { it.copy(folderPath = null) }
        lib?.stopCovers()
        lib?.sync()
        live.update { it - serverId }
    }

    private fun launchScan(serverId: String, run: suspend (DropboxLibrary) -> DropboxSyncResult): Job {
        jobs[serverId]?.takeIf { it.isActive }?.let { return it }
        val job = scope.launch {
            val lib = library(serverId)
            if (lib == null) {
                set(serverId, DropboxPhase.Reconnect)
                return@launch
            }
            set(serverId, DropboxPhase.Scanning(count(serverId)))
            val ticker = launch {
                while (true) {
                    delay(tickMs)
                    set(serverId, DropboxPhase.Scanning(count(serverId)))
                }
            }
            val result = try {
                run(lib)
            } catch (e: CancellationException) {
                throw e
            } finally {
                ticker.cancel()
            }
            set(serverId, phaseOf(result))
            // The books are on the shelf; covers come after, apart from this job, and never block it.
            if (result == DropboxSyncResult.Synced || result == DropboxSyncResult.Fresh) {
                scope.launch {
                    try {
                        lib.enrichCovers()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }
        }
        jobs[serverId] = job
        return job
    }

    private fun phaseOf(result: DropboxSyncResult): DropboxPhase = when (result) {
        DropboxSyncResult.Synced, DropboxSyncResult.Fresh, DropboxSyncResult.NoFolder, DropboxSyncResult.Superseded -> DropboxPhase.Idle
        DropboxSyncResult.NeedsReconnect -> DropboxPhase.Reconnect
        DropboxSyncResult.FolderMissing -> DropboxPhase.FolderGone
        is DropboxSyncResult.Failed -> when (result.error) {
            is DropboxException.Network -> DropboxPhase.Paused
            is DropboxException.RateLimited -> DropboxPhase.Slow
            is DropboxException.Forbidden -> DropboxPhase.TeamLimit
            else -> DropboxPhase.Idle
        }
    }

    private fun set(serverId: String, phase: DropboxPhase) = live.update { it + (serverId to phase) }
}
