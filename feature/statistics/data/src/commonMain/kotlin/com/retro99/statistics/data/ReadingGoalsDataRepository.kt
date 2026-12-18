package com.retro99.statistics.data

import com.retro99.base.result.CompletableResult
import com.retro99.base.result.runCatchingAsAppError
import com.retro99.books.domain.BookFinishMarks
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.database.api.books.BookLengthDatabase
import com.retro99.database.api.books.SyncedReadingDatabase
import com.retro99.database.api.links.BookLinksDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.toReaderSettingsMutation
import com.retro99.statistics.domain.ReadingGoalsRepository
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.SyncedReading
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Goals live in the reader settings table, whose keys sync through Parrot Cloud one by one,
 * so they reach the user's other devices without a migration. The reader ignores these keys.
 */
@Single(binds = [ReadingGoalsRepository::class])
internal class ReadingGoalsDataRepository(
    @Provided private val settings: ReaderSettingsDatabase,
    @Provided private val lengths: BookLengthDatabase,
    @Provided private val syncedReadings: SyncedReadingDatabase,
    @Provided private val links: BookLinksDatabase,
) : ReadingGoalsRepository {

    // Lengths, synced reading and links are this device's: they ride along for the books goal and are never saved here.
    override fun observeGoals(): Flow<ReadingGoals> = combine(
        settings.observeAll(),
        lengths.observeAll(),
        syncedReadings.observeAll(),
        links.observeLinks(),
    ) { entries, lengthRows, readingRows, liveLinks ->
        entries.toGoals().copy(
            lengths = lengthRows.associate { it.bookUuid to BookLength(it.words, it.backMatterWords, it.pages) },
            syncedReadings = readingRows.map { SyncedReading(it.bookUuid, it.progression, it.reachedAtMillis) },
            linkIds = liveLinks.flatMap { link ->
                link.members.mapNotNull { member -> CopyKey.parse(member)?.id?.let { uuid -> uuid to link.linkId } }
            }.toMap(),
        )
    }
        .distinctUntilChanged()

    override suspend fun saveGoals(goals: ReadingGoals): CompletableResult = runCatchingAsAppError {
        val stored = settings.getAll().associateBy { it.key }
        val mutations = mapOf(DAILY_MINUTES_KEY to goals.dailyMinutes, BOOKS_PER_YEAR_KEY to goals.booksPerYear)
            .mapNotNull { (key, value) ->
                val existing = stored[key]
                val encoded = value.coerceAtLeast(0).toString()
                if (existing != null && existing.value == encoded && existing.deletedAt == null) return@mapNotNull null
                ReaderSettingsEntity(
                    key = key,
                    value = encoded,
                    remoteRevision = existing?.remoteRevision,
                    deletedAt = null,
                ).toReaderSettingsMutation()
            }
        if (mutations.isNotEmpty()) settings.upsertSettingsWithMutations(mutations)
    }

    private fun List<ReaderSettingsEntity>.toGoals(): ReadingGoals {
        fun valueOf(key: String) = firstOrNull { it.key == key && it.deletedAt == null }
            ?.value?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        return ReadingGoals(
            dailyMinutes = valueOf(DAILY_MINUTES_KEY),
            booksPerYear = valueOf(BOOKS_PER_YEAR_KEY),
            // A book can hold an old '-' key and a new '_' key; the later mark wins.
            finishMarks = filter { it.deletedAt == null }.mapNotNull { BookFinishMarks.decode(it.key, it.value) }
                .groupBy({ it.first }, { it.second }).mapValues { (_, marks) -> BookFinishMarks.latest(marks)!! },
        )
    }

    companion object {
        const val DAILY_MINUTES_KEY = "goal_daily_minutes"
        const val BOOKS_PER_YEAR_KEY = "goal_books_per_year"
    }
}
