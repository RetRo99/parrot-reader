package com.retro99.database.implementation.dao.books

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.database.api.books.SyncedReadingDatabase
import com.retro99.database.api.books.SyncedReadingEntity
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.dao.library.bookWriteTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal class SyncedReadingSqlDelightDao(
    private val databaseManager: DatabaseManager,
) : SyncedReadingDatabase {
    override fun observeAll(): Flow<List<SyncedReadingEntity>> = databaseManager.observe {
        syncedReadingQueries.selectAll().asFlow().mapToList(Dispatchers.IO).map { rows ->
            rows.map { row -> SyncedReadingEntity(row.book_uuid, row.year.toInt(), row.progression, row.reached_at) }
        }
    }

    override suspend fun record(bookUuid: String, progression: Double, atMillis: Long) {
        val year = Instant.fromEpochMilliseconds(atMillis).toLocalDateTime(TimeZone.currentSystemDefault()).year
        databaseManager.write { syncedReadingQueries.recordReading(bookWriteTarget(bookUuid) ?: return@write, year.toLong(), progression, atMillis) }
    }
}
