package com.retro99.database.implementation.dao.overrides

import com.retro99.database.implementation.dao.library.bookWriteTarget
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.base.BookEditKey
import com.retro99.base.nowMillis
import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.BookOverrideSyncRow
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.api.overrides.CoverChange
import com.retro99.database.api.overrides.OverrideCover
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.remoteWins
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.Book_override
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.dao.sync.enqueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class BookOverridesSqlDelightDao(
    private val databaseManager: DatabaseManager,
) : BookOverridesDatabase {

    override fun observeOverrides(): Flow<List<BookOverrideEntity>> =
        databaseManager.observe { bookOverrideQueries.getAllOverrides().asFlow().mapToList(Dispatchers.IO) }
            .map { rows ->
                rows.map { row ->
                    BookOverrideEntity(
                        key = row.copy_key,
                        title = row.title,
                        authors = row.authors,
                        seriesName = row.series_name,
                        seriesNumber = row.series_number,
                        description = row.description,
                        hasCover = row.has_cover,
                        updatedAt = row.updated_at,
                    )
                }
            }

    override suspend fun getCover(key: String): OverrideCover? =
        databaseManager.read { bookOverrideQueries.getCover(key).executeAsOneOrNull() }
            ?.let { row -> row.cover?.let { bytes -> OverrideCover(bytes, row.cover_type ?: "image/jpeg") } }

    override suspend fun saveOverride(override: BookOverrideEntity, cover: CoverChange) {
        val now = nowMillis()
        databaseManager.write {
            transaction {
                val key = bookWriteTarget(override.key) ?: return@transaction
                val existed = bookOverrideQueries.getOverride(key).executeAsOneOrNull() != null
                bookOverrideQueries.ensureOverride(key, now)
                bookOverrideQueries.updateFields(
                    override.title, override.authors, override.seriesName, override.seriesNumber,
                    override.description, now, key,
                )
                when (cover) {
                    CoverChange.Keep -> Unit
                    CoverChange.Remove -> bookOverrideQueries.updateCover(null, null, key)
                    is CoverChange.Set -> bookOverrideQueries.updateCover(cover.cover.bytes, cover.cover.mediaType, key)
                }
                bookOverrideQueries.deleteIfEmpty(key)
                // Emptied: the other devices drop the edit too.
                if (existed && bookOverrideQueries.getOverride(key).executeAsOneOrNull() == null) enqueueDelete(key, now)
            }
        }
    }

    override suspend fun deleteOverride(key: String) {
        databaseManager.write {
            transaction {
                val key = bookWriteTarget(key) ?: return@transaction
                if (bookOverrideQueries.getOverride(key).executeAsOneOrNull() == null) return@transaction
                bookOverrideQueries.deleteOverride(key)
                enqueueDelete(key, nowMillis())
            }
        }
    }

    override suspend fun getUnsynced(): List<BookOverrideSyncRow> =
        databaseManager.read { bookOverrideQueries.getUnsynced().executeAsList().map { it.toSyncRow() } }

    override suspend fun getCurrent(key: String): BookOverrideSyncRow? =
        databaseManager.read { bookOverrideQueries.getOverride(key).executeAsOneOrNull()?.toSyncRow() }

    override suspend fun markSynced(sent: BookOverrideSyncRow, revision: Long) {
        databaseManager.write { bookOverrideQueries.markSynced(revision, sent.key, sent.updatedAt) }
    }

    override suspend fun applyRemote(row: BookOverrideSyncRow, deleted: Boolean, revision: Long): Boolean =
        databaseManager.write {
            transactionWithResult {
                val local = bookOverrideQueries.getOverride(row.key).executeAsOneOrNull()
                // This device's row is newer, or is already this revision (the echo of its own push).
                if (!remoteWins(local?.updated_at, row.updatedAt, tieToRemote = true)) return@transactionWithResult false
                val syncedRevision = local?.synced_revision
                if (syncedRevision != null && revision <= syncedRevision) return@transactionWithResult false
                if (deleted) {
                    if (local == null) return@transactionWithResult false
                    bookOverrideQueries.deleteOverride(row.key)
                } else {
                    val o = row.override
                    bookOverrideQueries.putOverride(
                        o.key, o.title, o.authors, o.seriesName, o.seriesNumber, o.description,
                        row.cover?.bytes, row.cover?.mediaType, o.updatedAt, revision,
                    )
                }
                true
            }
        }

    /** A delete goes out through the outbox: the row is gone, so nothing else remembers it. */
    private fun AppDatabase.enqueueDelete(key: String, now: Long) {
        if (!BookEditKey.syncs(key)) return
        // The same keys as Parrot Cloud's payload (ParrotCloudBookOverrideSync).
        val payload = buildJsonObject {
            put("copy_key", key)
            put("updated_at", now)
        }
        syncOutboxQueries.enqueue(
            SyncOutboxEntry.new(
                entityType = SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE,
                entityId = key,
                operation = SyncOutboxEntry.OPERATION_DELETE,
                payload = payload.toString(),
            ),
        )
    }

    override suspend fun clearAllData() {
        databaseManager.write { bookOverrideQueries.deleteAllOverrides() }
    }
}

private fun Book_override.toSyncRow() = BookOverrideSyncRow(
    override = BookOverrideEntity(
        key = copy_key,
        title = title,
        authors = authors,
        seriesName = series_name,
        seriesNumber = series_number,
        description = description,
        hasCover = cover != null,
        updatedAt = updated_at,
    ),
    cover = cover?.let { OverrideCover(it, cover_type ?: "image/jpeg") },
)
