package com.retro99.database.implementation.dao.statistics

import com.retro99.database.implementation.dao.library.writeForBook
import com.retro99.database.api.statistics.BookReadingStatsEntity
import com.retro99.database.api.statistics.ReadingSessionEntity
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.Reading_session

/**
 * SQLDelight DAO for reading_session table operations.
 */
internal class ReadingSessionSqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val queries get() = databaseManager.getDatabase().readingSessionQueries

    suspend fun insertSession(session: ReadingSessionEntity) {
        databaseManager.write {
            writeForBook(session.bookUuid) {
                queries.insertSession(
                    book_uuid = session.bookUuid,
                    book_title = session.bookTitle,
                    book_type = session.bookType,
                    start_time = session.startTime,
                    end_time = session.endTime,
                    duration_ms = session.durationMs,
                    pages_read = session.pagesRead?.toLong(),
                    start_progression = session.startProgression,
                    end_progression = session.endProgression,
                    reading_speed_wpm = session.readingSpeedWpm?.toLong(),
                    recap_session_id = session.recapSessionId,
                )
            }
        }
    }

    suspend fun getAllSessions(): List<ReadingSessionEntity> {
        return databaseManager.read {
            readingSessionQueries.getAllSessions().executeAsList().map { row ->
                ReadingSessionSqlDelightEntity(
                    id = row.id,
                    bookUuid = row.book_uuid,
                    bookTitle = row.book_title,
                    bookType = row.book_type,
                    startTime = row.start_time,
                    endTime = row.end_time,
                    durationMs = row.duration_ms,
                    pagesRead = row.pages_read?.toInt(),
                    startProgression = row.start_progression,
                    endProgression = row.end_progression,
                    readingSpeedWpm = row.reading_speed_wpm?.toInt(),
                    recapSessionId = row.recap_session_id,
                )
            }
        }
    }

    suspend fun getSessionsByBookUuid(bookUuid: String): List<ReadingSessionEntity> {
        return databaseManager.read {
            readingSessionQueries.getSessionsByBookUuid(bookUuid).executeAsList().map { row ->
                ReadingSessionSqlDelightEntity(
                    id = row.id,
                    bookUuid = row.book_uuid,
                    bookTitle = row.book_title,
                    bookType = row.book_type,
                    startTime = row.start_time,
                    endTime = row.end_time,
                    durationMs = row.duration_ms,
                    pagesRead = row.pages_read?.toInt(),
                    startProgression = row.start_progression,
                    endProgression = row.end_progression,
                    readingSpeedWpm = row.reading_speed_wpm?.toInt(),
                    recapSessionId = row.recap_session_id,
                )
            }
        }
    }

    suspend fun getRecentSessions(limit: Int): List<ReadingSessionEntity> {
        return databaseManager.read {
            readingSessionQueries.getRecentSessions(limit.toLong()).executeAsList().map { row ->
                ReadingSessionSqlDelightEntity(
                    id = row.id,
                    bookUuid = row.book_uuid,
                    bookTitle = row.book_title,
                    bookType = row.book_type,
                    startTime = row.start_time,
                    endTime = row.end_time,
                    durationMs = row.duration_ms,
                    pagesRead = row.pages_read?.toInt(),
                    startProgression = row.start_progression,
                    endProgression = row.end_progression,
                    readingSpeedWpm = row.reading_speed_wpm?.toInt(),
                    recapSessionId = row.recap_session_id,
                )
            }
        }
    }

    suspend fun getMostReadBooks(
        startTime: Long,
        endTime: Long,
        limit: Int,
    ): List<BookReadingStatsEntity> {
        return databaseManager.read {
            readingSessionQueries.getMostReadBooks(startTime, endTime, limit.toLong()).executeAsList()
                .map { row ->
                    BookReadingStatsSqlDelightEntity(
                        bookUuid = row.book_uuid,
                        bookTitle = row.book_title,
                        totalDurationMs = row.total_duration_ms ?: 0L,
                        sessionCount = row.session_count,
                    )
                }
        }
    }

    suspend fun getSessionsAfterId(afterId: Long, limit: Int): List<ReadingSessionEntity> {
        return databaseManager.read {
            readingSessionQueries.getSessionsAfterId(afterId, limit.toLong()).executeAsList().map { row ->
                row.toEntity()
            }
        }
    }

    suspend fun getSessionByNaturalKey(
        bookUuid: String,
        bookType: String,
        startTime: Long,
        endTime: Long,
        durationMs: Long,
    ): ReadingSessionEntity? {
        return databaseManager.read {
            readingSessionQueries.getSessionByNaturalKey(bookUuid, bookType, startTime, endTime, durationMs)
                .executeAsOneOrNull()
                ?.toEntity()
        }
    }

    suspend fun deleteSession(id: Long) {
        databaseManager.write {
            queries.transaction {
                queries.deleteRecapOfSession(id)
                queries.deleteSession(id)
            }
        }
    }

    suspend fun deleteAllSessions() {
        databaseManager.write {
            queries.transaction {
                queries.deleteLinkedRecaps()
                queries.deleteAllSessions()
            }
        }
    }
}

private fun Reading_session.toEntity(): ReadingSessionEntity {
    return ReadingSessionSqlDelightEntity(
        id = id,
        bookUuid = book_uuid,
        bookTitle = book_title,
        bookType = book_type,
        startTime = start_time,
        endTime = end_time,
        durationMs = duration_ms,
        pagesRead = pages_read?.toInt(),
        startProgression = start_progression,
        endProgression = end_progression,
        readingSpeedWpm = reading_speed_wpm?.toInt(),
        recapSessionId = recap_session_id,
    )
}

