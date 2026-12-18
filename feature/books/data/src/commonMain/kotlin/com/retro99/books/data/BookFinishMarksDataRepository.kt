package com.retro99.books.data

import com.retro99.base.nowMillis
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookFinishMarks
import com.retro99.books.domain.BookFinishMarksRepository
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.toReaderSettingsMutation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Writes [BookFinishMarks] keys the way the reading goals write theirs: upserts that sync. */
@Single(binds = [BookFinishMarksRepository::class])
internal class BookFinishMarksDataRepository(
    @Provided private val settings: ReaderSettingsDatabase,
) : BookFinishMarksRepository {

    override suspend fun mark(bookUuids: Collection<String>, finished: Boolean): Map<String, String?> {
        val stored = settings.getAll().associateBy { it.key }
        val mark = BookFinishMark(finished, nowMillis())
        val previous = bookUuids.associateWith { uuid ->
            // Falls back to the key form used before 2026-10-18, so Undo puts that mark back.
            (stored[BookFinishMarks.key(uuid)] ?: stored[BookFinishMarks.KEY_PREFIX + uuid])?.takeIf { it.deletedAt == null }?.value
        }
        write(stored, bookUuids.associateWith { BookFinishMarks.encode(it, mark) })
        return previous
    }

    override suspend fun restore(previous: Map<String, String?>) {
        // "Unread at 0" cancels no finish, so it stands for "no mark" without a delete.
        // Re-encoded, so an old plain-form value goes back as JSON that can sync.
        val values = previous.mapValues { (uuid, value) ->
            val mark = value?.let { BookFinishMarks.decode(BookFinishMarks.key(uuid), it) }?.second
                ?: BookFinishMark(finished = false, atMillis = 0)
            BookFinishMarks.encode(uuid, mark)
        }
        write(settings.getAll().associateBy { it.key }, values)
    }

    // Both key forms, as [mark] reads them; a book can hold an old and a new key, and the later mark wins.
    override fun observe(bookUuid: String): Flow<BookFinishMark?> = settings.observeAll().map { rows ->
        val keys = setOf(BookFinishMarks.key(bookUuid), BookFinishMarks.KEY_PREFIX + bookUuid)
        BookFinishMarks.latest(rows.filter { it.key in keys && it.deletedAt == null }
            .mapNotNull { BookFinishMarks.decode(it.key, it.value)?.second })
    }.distinctUntilChanged()

    override fun observeAll(): Flow<Map<String, BookFinishMark>> = settings.observeAll().map { rows ->
        rows.filter { it.deletedAt == null }
            .mapNotNull { BookFinishMarks.decode(it.key, it.value) }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, marks) -> BookFinishMarks.latest(marks)!! }
    }.distinctUntilChanged()

    private suspend fun write(stored: Map<String, ReaderSettingsEntity>, values: Map<String, String>) {
        val mutations = values.map { (uuid, value) ->
            val key = BookFinishMarks.key(uuid)
            ReaderSettingsEntity(key = key, value = value, remoteRevision = stored[key]?.remoteRevision, deletedAt = null)
                .toReaderSettingsMutation()
        }
        if (mutations.isNotEmpty()) settings.upsertSettingsWithMutations(mutations)
    }
}
