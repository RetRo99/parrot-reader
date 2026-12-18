package com.retro99.database.implementation.dao.tts

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.retro99.database.api.tts.TtsAutomaticPreparationDatabase
import com.retro99.database.api.tts.TtsAutomaticPreparationSkip
import com.retro99.database.api.tts.TtsAutomaticPreparationSummary
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.dao.library.bookWriteTarget
import com.retro99.database.implementation.Tts_auto_prepare_skips
import com.retro99.database.implementation.Tts_auto_prepare_summary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class TtsAutomaticPreparationSqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val database get() = databaseManager.getDatabase()
    private val queries get() = database.ttsAutomaticPreparationQueries

    fun observeSkips(): Flow<List<TtsAutomaticPreparationSkip>> = databaseManager
        .observe { ttsAutomaticPreparationQueries.selectAutoPrepareSkips().asFlow().mapToList(Dispatchers.IO) }
        .map { rows -> rows.map { row -> row.toEntity() } }

    suspend fun suppress(skip: TtsAutomaticPreparationSkip): Unit = databaseManager.write {
        val bookId = bookWriteTarget(skip.bookId) ?: return@write
        queries.upsertAutoPrepareSkip(bookId, skip.serverId, skip.chapterHref, skip.checkpointAtMs)
    }

    suspend fun clearSuppression(bookId: String, serverId: String?, chapterHref: String): Unit = databaseManager.write {
        queries.deleteAutoPrepareSkip(bookWriteTarget(bookId) ?: return@write, serverId.orEmpty(), chapterHref)
    }

    fun observeSummary(): Flow<TtsAutomaticPreparationSummary?> = databaseManager
        .observe { ttsAutomaticPreparationQueries.selectAutoPrepareSummary(PROFILE_ID).asFlow().mapToOneOrNull(Dispatchers.IO) }
        .map { row -> row?.toEntity() }

    suspend fun recordSuccessfulChapter(completedAtMs: Long, localNightKey: String, askedBookId: String, fromCloud: Boolean) =
        databaseManager.write {
            database.transaction {
                val bookId = bookWriteTarget(askedBookId) ?: return@transaction
                val old = queries.selectAutoPrepareSummary(PROFILE_ID).executeAsOneOrNull()
                val continuesRun = old?.local_night_key == localNightKey
                queries.upsertAutoPrepareSummary(
                    profile_id = PROFILE_ID,
                    completed_at = completedAtMs,
                    local_night_key = localNightKey,
                    chapter_count = if (continuesRun) old.chapter_count + 1 else 1,
                    book_id = when {
                        !continuesRun -> bookId
                        old.book_id == bookId -> bookId
                        else -> null
                    },
                    cloud_count = (if (continuesRun) old.cloud_count else 0L) + if (fromCloud) 1L else 0L,
                )
            }
        }

    private fun Tts_auto_prepare_skips.toEntity() = TtsAutomaticPreparationSkip(
        bookId = book_id,
        serverId = server_id,
        chapterHref = chapter_href,
        checkpointAtMs = checkpoint_at,
    )

    private fun Tts_auto_prepare_summary.toEntity() = TtsAutomaticPreparationSummary(
        completedAtMs = checkNotNull(completed_at),
        localNightKey = checkNotNull(local_night_key),
        chapterCount = chapter_count.toInt(),
        bookId = book_id,
        cloudCount = cloud_count.toInt(),
    )

    private companion object {
        /** Each database file is already scoped to one profile. */
        const val PROFILE_ID = "active"
    }
}

internal class TtsAutomaticPreparationDatabaseImpl(
    private val dao: TtsAutomaticPreparationSqlDelightDao,
) : TtsAutomaticPreparationDatabase {
    override fun observeSkips() = dao.observeSkips()
    override suspend fun suppress(skip: TtsAutomaticPreparationSkip) = dao.suppress(skip)
    override suspend fun clearSuppression(bookId: String, serverId: String?, chapterHref: String) =
        dao.clearSuppression(bookId, serverId, chapterHref)
    override fun observeSummary() = dao.observeSummary()
    override suspend fun recordSuccessfulChapter(
        completedAtMs: Long,
        localNightKey: String,
        bookId: String,
        fromCloud: Boolean,
    ) = dao.recordSuccessfulChapter(completedAtMs, localNightKey, bookId, fromCloud)
}
