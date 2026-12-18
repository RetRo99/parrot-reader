package com.retro99.server.kosync

import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.PositionRecord
import com.retro99.database.api.books.SyncedReadingDatabase
import com.retro99.database.api.books.SyncedReadingEntity
import com.retro99.database.api.books.toPositionRecord
import com.retro99.database.api.links.LinkedCopyWriteEntity
import com.retro99.database.api.links.LinkedCopyWritesDatabase
import com.retro99.database.api.sync.SyncCheckpoint
import com.retro99.database.api.sync.SyncCheckpointDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

/** The outbox as the SQL queries behave: rows by account, coalescing, states, retry fields. */
internal class InMemoryOutbox : SyncOutboxDatabase {
    val rows = mutableListOf<SyncOutboxEntry>()
    /** Rows added by enqueue (not coalesce) since the last [enqueued] clear. */
    val enqueued = mutableListOf<SyncOutboxEntry>()

    /** Makes the next coalesce fail, like a locked database. */
    var failCoalesceWith: Throwable? = null

    override suspend fun enqueue(entry: SyncOutboxEntry) { rows += entry; enqueued += entry }
    override suspend fun bindUnassignedMutations(cloudUserId: String) {
        for (at in rows.indices) if (rows[at].cloudUserId == null) rows[at] = rows[at].copy(cloudUserId = cloudUserId)
    }
    override suspend fun getPending(cloudUserId: String) = rows.filter { it.cloudUserId == cloudUserId }
    override suspend fun getPendingIncludingUnassigned(cloudUserId: String) =
        rows.filter { it.cloudUserId == cloudUserId || it.cloudUserId == null }
    override suspend fun getPreservedProgressConflicts(bookUuid: String) =
        rows.filter { it.entityId == bookUuid && it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED }
    // Backoff is not simulated: a row that failed is due again on the next pass.
    override suspend fun getEligible(cloudUserId: String, now: String) =
        getPending(cloudUserId).filter { it.state == SyncOutboxEntry.STATE_PENDING || it.state == SyncOutboxEntry.STATE_DISPATCHED }
    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
    override suspend fun markDispatched(mutationId: String) = update(mutationId) { it.copy(state = SyncOutboxEntry.STATE_DISPATCHED) }
    override suspend fun markConflict(mutationId: String, error: String) =
        update(mutationId) { it.copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = error) }
    override suspend fun delete(mutationId: String) { rows.removeAll { it.mutationId == mutationId } }
    override suspend fun deleteByEntityType(entityType: String) { rows.removeAll { it.entityType == entityType } }
    override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) =
        update(mutationId) { it.copy(attemptCount = it.attemptCount + 1, nextAttemptAt = nextAttemptAt, lastError = error) }
    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) {
        failCoalesceWith?.let { throw it }
        rows.removeAll {
            it.cloudUserId == entry.cloudUserId && it.entityType == entityType && it.entityId == entityId &&
                it.state == SyncOutboxEntry.STATE_PENDING
        }
        rows += entry
    }
    override suspend fun clearAllData() { rows.clear() }

    private fun update(id: String, change: (SyncOutboxEntry) -> SyncOutboxEntry) {
        val at = rows.indexOfFirst { it.mutationId == id }
        if (at >= 0) rows[at] = change(rows[at])
    }
}

/** Positions and their remote baselines, with the SQL layer's generation and dirty checks. */
internal class InMemoryPositions(private val outbox: InMemoryOutbox) : PositionDatabase {
    val local = mutableMapOf<String, PositionRecord>()
    val remote = mutableMapOf<String, PositionRecord>()
    /** Makes the next applying of a pulled place fail, like a locked database. */
    var failApplyWith: Throwable? = null

    override suspend fun upsertPosition(position: PositionEntity) { local[position.bookUuid] = position.toPositionRecord() }
    override suspend fun upsertPositionWithMutation(position: PositionEntity, mutation: SyncOutboxEntry) {
        val generation = maxOf(position.localGeneration, (local[position.bookUuid]?.localGeneration ?: 0L) + 1L)
        local[position.bookUuid] = position.toPositionRecord().copy(localGeneration = generation)
        outbox.enqueue(mutation.copy(localGeneration = generation))
    }
    override suspend fun updateRemoteRevision(bookUuid: String, remoteRevision: Long, expectedLocalGeneration: Long?) {
        local[bookUuid]?.takeIf { expectedLocalGeneration == null || it.localGeneration == expectedLocalGeneration }
            ?.let { local[bookUuid] = it.copy(remoteRevision = remoteRevision) }
    }
    override suspend fun upsertRemotePosition(position: PositionEntity) { remote[position.bookUuid] = position.toPositionRecord() }
    override suspend fun getRemotePositionByBookUuid(bookUuid: String): PositionEntity? = remote[bookUuid]
    override suspend fun deleteRemotePosition(bookUuid: String) { remote.remove(bookUuid) }
    override suspend fun applyRemotePositionIfClean(
        position: PositionEntity,
        expectedLocalGeneration: Long?,
        remoteAccountId: String,
        progressEntityIds: Set<String>,
    ): Boolean = apply(position, expectedLocalGeneration, outbox.getPendingIncludingUnassigned(remoteAccountId), progressEntityIds)

    override suspend fun applyRemotePositionIfCleanOfOwnRows(
        position: PositionEntity,
        expectedLocalGeneration: Long?,
        remoteAccountId: String,
        progressEntityIds: Set<String>,
    ): Boolean = apply(position, expectedLocalGeneration, outbox.getPending(remoteAccountId), progressEntityIds)

    private fun apply(position: PositionEntity, expectedLocalGeneration: Long?, queued: List<SyncOutboxEntry>, progressEntityIds: Set<String>): Boolean {
        failApplyWith?.let { throw it }
        val stored = local[position.bookUuid]
        if (stored?.localGeneration != expectedLocalGeneration) return false
        val dirty = queued.any { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION && it.entityId in progressEntityIds }
        if (dirty) return false
        local[position.bookUuid] = position.toPositionRecord().copy(localGeneration = (stored?.localGeneration ?: -1L) + 1L)
        remote.remove(position.bookUuid)
        return true
    }

    override suspend fun deleteRemotePositionIfGeneration(bookUuid: String, expectedLocalGeneration: Long, throughRemoteRevision: Long?): Boolean {
        if (local[bookUuid]?.localGeneration != expectedLocalGeneration) return false
        remote.remove(bookUuid)
        return true
    }
    /** How many times a place was read, for tests that pin who pays for a read. */
    var positionReads = 0
    override suspend fun getPositionByBookUuid(bookUuid: String): PositionEntity? { positionReads++; return local[bookUuid] }
    override suspend fun getAllPositions(): List<PositionEntity> = local.values.toList()
    override suspend fun deletePosition(bookUuid: String) { local.remove(bookUuid) }
    override fun observePositionByBookUuid(bookUuid: String): Flow<PositionEntity?> = emptyFlow()
    override fun observeAllPositions(): Flow<List<PositionEntity>> = emptyFlow()
    override suspend fun clearAllData() { local.clear(); remote.clear() }
}

internal object NoSyncedReading : SyncedReadingDatabase {
    override fun observeAll(): Flow<List<SyncedReadingEntity>> = emptyFlow()
    override suspend fun record(bookUuid: String, progression: Double, atMillis: Long) = Unit
}

internal object NoLinkedCopyWrites : LinkedCopyWritesDatabase {
    override suspend fun replace(write: LinkedCopyWriteEntity, deleteWrittenBefore: String) = Unit
    override suspend fun getWrite(targetKey: String, notBefore: String): LinkedCopyWriteEntity? = null
    override suspend fun getWriteForBook(bookUuid: String, notBefore: String): LinkedCopyWriteEntity? = null
    override suspend fun setMarker(targetKey: String, marker: String) = Unit
}

internal object NoCheckpoints : SyncCheckpointDatabase {
    override suspend fun getCheckpoint(destinationId: String, remoteAccountId: String): SyncCheckpoint? = null
    override suspend fun saveCheckpoint(checkpoint: SyncCheckpoint) = Unit
    override suspend fun clearAllData() = Unit
}

internal object PassThroughProfile : ProfileDatabaseSession {
    override suspend fun <T> withProfile(localProfileId: String, operation: suspend () -> T): T = operation()
}

internal class FixedServerRegistry(
    private val servers: List<ServerConfig>,
    credentials: Map<String, ServerCredentials> = emptyMap(),
) : ServerRegistry {
    private val credentials = credentials.toMutableMap()
    private val signedIn = kotlinx.coroutines.flow.MutableStateFlow(credentials.keys.toSet())

    /** How many times a login was read: a page turn must read none. */
    var credentialReads = 0

    /** The account is removed: its credentials go. */
    fun signOut(serverId: String) {
        credentials.remove(serverId)
        signedIn.value = signedIn.value - serverId
    }

    override fun observeAllServers(): Flow<List<ServerConfig>> = emptyFlow()
    override suspend fun getAllServers(): List<ServerConfig> = servers
    override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("unused")
    override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
    /** Every config the app wrote back, in order. */
    val updates = mutableListOf<ServerConfig>()
    override suspend fun updateServer(config: ServerConfig) { updates += config }
    override suspend fun removeServer(serverId: String) = Unit
    override suspend fun getServer(serverId: String): ServerConfig? = servers.firstOrNull { it.id == serverId }
    override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = emptyFlow()
    override fun observeAuthState(serverId: String): Flow<ServerAuthState> = emptyFlow()
    override suspend fun isAuthenticated(serverId: String): Boolean = serverId in credentials
    override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = signedIn.map { ids -> servers.filter { it.id in ids } }
    override suspend fun getAuthenticatedServers(): List<ServerConfig> = servers.filter { it.id in credentials }
    override suspend fun saveCredentials(credentials: ServerCredentials) = Unit
    override suspend fun getCredentials(serverId: String): ServerCredentials? { credentialReads++; return credentials[serverId] }
    override suspend fun clearCredentials(serverId: String) = Unit
    override suspend fun clearAllCredentials() = Unit
    override suspend fun deactivateServer(serverId: String) = Unit
}

internal object NoUsers : UserRegistry {
    override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
    override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
    override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("unused")
    override suspend fun updateProfile(profile: UserProfile) = Unit
    override suspend fun deleteProfile(profileId: String) = Unit
    override suspend fun getProfile(profileId: String): UserProfile? = null
    override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
    override suspend fun getActiveProfile(): UserProfile? = null
    override fun getActiveProfileId(): String? = "profile-1"
    override suspend fun setActiveProfile(profileId: String) = Unit
    override suspend fun clearActiveProfile() = Unit
    override suspend fun hasProfiles(): Boolean = true
    override fun isProfileActive(): Boolean = true
}
