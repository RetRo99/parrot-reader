package com.retro99.server.dropbox

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class DropboxCoverVerdict {
    /** Title, author or cover were read through Range for this revision. */
    Range,
    /** Nothing to read or not readable, and that will not change for this revision. */
    Skipped,
    /** Reading failed [DropboxCoverEntry.failures] times in a row. */
    Failed,
}

@Serializable
data class DropboxCoverEntry(
    val rev: String,
    val verdict: DropboxCoverVerdict,
    val failures: Int = 0,
    /** The book's details came from a Range read before this entry (a later revision failed): it stays eligible. */
    val range: Boolean = false,
) {
    val fromRange get() = verdict == DropboxCoverVerdict.Range || range
}

@Serializable
private data class LedgerData(val entries: Map<String, DropboxCoverEntry> = emptyMap(), val notBeforeMs: Long = 0L)

/**
 * What the cover pass has already done, per book and file revision, so a restart does not read a book again and a
 * broken file is not tried for ever. Kept in preferences beside the scan state (no database). Book ids and revisions
 * only: no names. Goes with the scan state when a server is disconnected.
 */
class DropboxCoverLedger(
    private val preferences: Preferences,
    private val userId: () -> String,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private fun key(serverId: String, profileId: String = userId()) = PreferencesKey.UserScoped(profileId, "DropboxCovers_$serverId")

    private fun read(serverId: String): LedgerData =
        preferences.getStringOrNull(key(serverId))?.let { runCatching { json.decodeFromString<LedgerData>(it) }.getOrNull() } ?: LedgerData()

    private fun write(serverId: String, data: LedgerData) =
        preferences.putString(key(serverId), json.encodeToString(LedgerData.serializer(), data))

    suspend fun entries(serverId: String): Map<String, DropboxCoverEntry> = mutex.withLock { read(serverId).entries }

    suspend fun notBeforeMs(serverId: String): Long = mutex.withLock { read(serverId).notBeforeMs }

    suspend fun record(serverId: String, bookUuid: String, entry: DropboxCoverEntry) = mutex.withLock {
        val data = read(serverId)
        write(serverId, data.copy(entries = data.entries + (bookUuid to entry)))
    }

    /** Dropbox asked for a pause: no pass starts before [ms]. */
    suspend fun waitUntil(serverId: String, ms: Long) = mutex.withLock {
        val data = read(serverId)
        write(serverId, data.copy(notBeforeMs = maxOf(data.notBeforeMs, ms)))
    }

    suspend fun clear(serverId: String, profileId: String = userId()) = mutex.withLock { preferences.remove(key(serverId, profileId)) }
}
