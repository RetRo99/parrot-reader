package com.retro99.database.api.reader

import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.coroutines.flow.Flow

interface ReaderSettingsDatabase {

    suspend fun getAll(): List<ReaderSettingsEntity>

    fun observeAll(): Flow<List<ReaderSettingsEntity>>

    suspend fun upsertSettings(settings: List<ReaderSettingsEntity>)

    suspend fun upsertSettingsWithMutations(mutations: List<ReaderSettingsMutation>)

    /** Retires queued changes and their matching optimistic rows together while retaining the known remote revisions. */
    suspend fun discardQueuedSettings(mutations: List<SyncOutboxEntry>, discardedAt: String) {
        check(mutations.isEmpty()) { "Discarding queued settings requires a transactional store" }
    }
}
