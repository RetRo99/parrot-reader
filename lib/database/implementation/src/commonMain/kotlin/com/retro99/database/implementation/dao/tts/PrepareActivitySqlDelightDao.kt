package com.retro99.database.implementation.dao.tts

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.database.api.sync.remoteWins
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.Prepare_activity
import com.retro99.database.implementation.dao.library.bookWriteTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map as mapFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

internal class PrepareActivitySqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val database get() = databaseManager.getDatabase()
    private val queries get() = database.prepareActivityQueries

    fun observeAll(): Flow<List<PrepareActivityEntity>> =
        databaseManager.observe { prepareActivityQueries.selectAll().asFlow().mapToList(Dispatchers.IO) }
            .mapFlow { rows -> rows.map { row -> row.toEntity() } }

    suspend fun getAll(): List<PrepareActivityEntity> = databaseManager.read {
        prepareActivityQueries.selectAll().executeAsList().map { row -> row.toEntity() }
    }

    suspend fun get(deviceId: String, bookId: String, serverId: String): PrepareActivityEntity? =
        databaseManager.read { prepareActivityQueries.get(deviceId, bookId, serverId).executeAsOneOrNull()?.toEntity() }

    suspend fun upsert(asked: PrepareActivityEntity) = databaseManager.write {
        // QA-BUG-1117: a row for a book renamed since lands on the new id.
        bookWriteTarget(asked.bookId)?.let { write(asked.copy(bookId = it)) }
    }

    suspend fun upsertIfNewer(asked: PrepareActivityEntity): Boolean = databaseManager.write {
        database.transactionWithResult {
            val activity = database.bookWriteTarget(asked.bookId)?.let { asked.copy(bookId = it) } ?: return@transactionWithResult false
            val stored = queries.get(activity.deviceId, activity.bookId, activity.serverId).executeAsOneOrNull()
            if (!remoteWins(stored?.last_active_at, activity.lastActiveAtMs, tieToRemote = false)) return@transactionWithResult false
            write(activity)
            true
        }
    }

    suspend fun setRemoteRevision(deviceId: String, bookId: String, serverId: String, revision: Long) =
        databaseManager.write { queries.setRemoteRevision(revision, deviceId, bookWriteTarget(bookId) ?: return@write, serverId) }

    suspend fun purgeOlderThan(cutoffMs: Long) = databaseManager.write { queries.purgeOlderThan(cutoffMs) }

    private fun write(activity: PrepareActivityEntity) = queries.upsert(
        device_id = activity.deviceId,
        book_id = activity.bookId,
        server_id = activity.serverId,
        chapter_href = activity.chapterHref,
        last_active_at = activity.lastActiveAtMs,
        last_listened_at = activity.lastListenedAtMs,
        device_kind = activity.deviceKind,
        voice_kind = activity.voiceKind,
        voice_id = activity.voiceId,
        model_version = activity.modelVersion,
        rate_hundredths = activity.rateHundredths?.toLong(),
        pitch_hundredths = activity.pitchHundredths?.toLong(),
        entered_json = JsonArray(
            activity.entered.map { entry -> buildJsonObject { put("href", entry.chapterHref); put("at", entry.enteredAtMs) } },
        ).toString(),
        remote_revision = activity.remoteRevision,
    )

    private fun Prepare_activity.toEntity() = PrepareActivityEntity(
        deviceId = device_id,
        bookId = book_id,
        serverId = server_id,
        chapterHref = chapter_href,
        lastActiveAtMs = last_active_at,
        lastListenedAtMs = last_listened_at,
        deviceKind = device_kind,
        voiceKind = voice_kind,
        voiceId = voice_id,
        modelVersion = model_version,
        rateHundredths = rate_hundredths?.toInt(),
        pitchHundredths = pitch_hundredths?.toInt(),
        entered = runCatching {
            Json.parseToJsonElement(entered_json).jsonArray.map { element ->
                val entry = element.jsonObject
                PrepareActivityEntry(entry.getValue("href").jsonPrimitive.content, entry.getValue("at").jsonPrimitive.long)
            }
        }.getOrDefault(emptyList()),
        remoteRevision = remote_revision,
    )
}

internal class PrepareActivityDatabaseImpl(
    private val dao: PrepareActivitySqlDelightDao,
) : PrepareActivityDatabase {
    override fun observeAll() = dao.observeAll()
    override suspend fun getAll() = dao.getAll()
    override suspend fun get(deviceId: String, bookId: String, serverId: String) = dao.get(deviceId, bookId, serverId)
    override suspend fun upsert(activity: PrepareActivityEntity) { dao.upsert(activity) }
    override suspend fun upsertIfNewer(activity: PrepareActivityEntity) = dao.upsertIfNewer(activity)
    override suspend fun setRemoteRevision(deviceId: String, bookId: String, serverId: String, revision: Long) {
        dao.setRemoteRevision(deviceId, bookId, serverId, revision)
    }
    override suspend fun purgeOlderThan(cutoffMs: Long) { dao.purgeOlderThan(cutoffMs) }
}
