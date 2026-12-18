package com.retro99.server.dropbox

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where a server's scan stands. Only the owner's folder path is private here; nothing else names a file. */
@Serializable
data class DropboxServerState(
    val folderPath: String? = null,
    /** The folder's name as Dropbox shows it; the path is lower case. */
    val folderName: String? = null,
    val cursor: String? = null,
    val firstScanDone: Boolean = false,
    /** A change of folder or a reset cursor is being settled by a scan that lists everything again. */
    val rescan: Boolean = false,
    val needsReconnect: Boolean = false,
    val folderMissing: Boolean = false,
    /** The token lacks `files.content.write`: reading works, writing needs the user to allow it again. */
    val needsWritePermission: Boolean = false,
    /** Whether the token is known to hold the write scope: null until a token's scope list or a write tells. */
    val writeGranted: Boolean? = null,
    val lastSyncMs: Long = 0L,
    /** A fresh random value at every folder change, never reused even across a clear; a scan begun under another writes nothing. */
    val folderEpoch: Long = 0L,
) {
    override fun toString() = "DropboxServerState"
}

/** The per-profile scan state of every Dropbox server, kept in preferences as one small JSON per server. */
class DropboxStateStore(
    private val preferences: Preferences,
    private val userId: () -> String,
) {
    private class ServerLock {
        val mutex = Mutex()
        var callers = 0
    }

    // Each server has its own lock while a caller holds it or waits. The index lock is always taken second.
    private val locks = HashMap<String, ServerLock>()
    private val locksGuard = Mutex()
    private val indexLock = Mutex()

    private suspend fun <T> withServerLock(serverId: String, action: suspend () -> T): T {
        val lock = locksGuard.withLock {
            locks.getOrPut(serverId, ::ServerLock).also { it.callers++ }
        }
        try {
            return lock.mutex.withLock { action() }
        } finally {
            withContext(NonCancellable) {
                locksGuard.withLock {
                    lock.callers--
                    if (lock.callers == 0) locks.remove(serverId)
                }
            }
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** What the cover pass has done, kept beside the scan state and cleared with it. */
    val coverLedger = DropboxCoverLedger(preferences, userId)

    private fun key(serverId: String, profileId: String = userId()) = PreferencesKey.UserScoped(profileId, "DropboxState_$serverId")
    private fun index(profileId: String = userId()) = PreferencesKey.UserScoped(profileId, "DropboxStateServers")

    private fun read(serverId: String, profileId: String = userId()): DropboxServerState =
        preferences.getStringOrNull(key(serverId, profileId))
            ?.let { runCatching { json.decodeFromString<DropboxServerState>(it) }.getOrNull() }
            ?: DropboxServerState()

    suspend fun get(serverId: String): DropboxServerState = withServerLock(serverId) { read(serverId) }

    suspend fun update(serverId: String, change: (DropboxServerState) -> DropboxServerState): DropboxServerState =
        withServerLock(serverId) {
            val profileId = userId()
            save(serverId, profileId, change(read(serverId, profileId)))
        }

    /** The checked change may also update the Dropbox entry in the server registry. */
    internal suspend fun updateIf(serverId: String, change: suspend (DropboxServerState) -> DropboxServerState?): Boolean {
        val profileId = userId()
        return withServerLock(serverId) {
            if (userId() != profileId) return@withServerLock false
            val next = change(read(serverId, profileId)) ?: return@withServerLock false
            save(serverId, profileId, next)
            true
        }
    }

    private suspend fun save(serverId: String, profileId: String, next: DropboxServerState): DropboxServerState {
        preferences.putString(key(serverId, profileId), json.encodeToString(DropboxServerState.serializer(), next))
        indexLock.withLock {
            val known = servers(profileId)
            if (serverId !in known) preferences.putString(index(profileId), (known + serverId).joinToString("\n"))
        }
        return next
    }

    /** A new token's scope list: unknown (null) changes nothing. */
    suspend fun noteWriteScope(serverId: String, granted: Boolean?) {
        if (granted != null) update(serverId) { it.copy(needsWritePermission = !granted, writeGranted = granted) }
    }

    /** Runs a write call; a missing_scope answer (a read-only token from before writing existed) sets the flag, a success clears it. */
    suspend fun <T> markingMissingScope(serverId: String, block: suspend () -> T): T = try {
        block().also { if (get(serverId).let { s -> s.needsWritePermission || s.writeGranted != true }) update(serverId) { it.copy(needsWritePermission = false, writeGranted = true) } }
    } catch (e: DropboxException.MissingScope) {
        update(serverId) { it.copy(needsWritePermission = true, writeGranted = false) }
        throw e
    }

    suspend fun serverIds(): List<String> = indexLock.withLock { servers() }

    private fun servers(profileId: String = userId()): List<String> =
        preferences.getStringOrNull(index(profileId))?.split("\n")?.filter { it.isNotEmpty() }.orEmpty()

    suspend fun clear(serverId: String) = clear(serverId, userId())

    private suspend fun clear(serverId: String, profileId: String) = withServerLock(serverId) {
        coverLedger.clear(serverId, profileId)
        preferences.remove(key(serverId, profileId))
        indexLock.withLock {
            val left = servers(profileId) - serverId
            // The last server leaves no index behind.
            if (left.isEmpty()) preferences.remove(index(profileId)) else preferences.putString(index(profileId), left.joinToString("\n"))
        }
    }

    /**
     * Clears the profile that is current now, server by server under each one's lock, then reads its index again: a
     * server first saved while the ids were read is cleared too (QA-BUG-2095). A profile switch mid-clear does not move
     * it to the new profile. Left open: a save after the last empty read; DropboxSync.stop, run before, rules it out.
     */
    suspend fun clearAll() {
        val profileId = userId()
        while (true) {
            val ids = indexLock.withLock { servers(profileId) }
            if (ids.isEmpty()) return
            ids.forEach { clear(it, profileId) }
        }
    }

    /** Updates only a server whose state exists (has an index entry); a removed server is not brought back as a default one. */
    internal suspend fun updateIfPresent(serverId: String, change: (DropboxServerState) -> DropboxServerState): Boolean =
        updateIf(serverId) { state -> if (serverId in indexLock.withLock { servers() }) change(state) else null }
}
