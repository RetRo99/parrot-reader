package com.retro99.statistics.data

import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookLength
import com.retro99.database.api.books.BookLengthDatabase
import com.retro99.database.api.books.BookLengthEntity
import com.retro99.database.api.books.SyncedReadingDatabase
import com.retro99.database.api.books.SyncedReadingEntity
import com.retro99.database.api.links.BookLinkDecisionEntity
import com.retro99.database.api.links.BookLinkEntity
import com.retro99.database.api.links.BookLinkWrite
import com.retro99.database.api.links.BookLinksDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.ReaderSettingsMutation
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.SyncedReading
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReadingGoalsDataRepositoryTest {

    private class FakeSettings : ReaderSettingsDatabase {
        val rows = MutableStateFlow<List<ReaderSettingsEntity>>(emptyList())
        val outbox = mutableListOf<SyncOutboxEntry>()
        override suspend fun getAll() = rows.value
        override fun observeAll(): Flow<List<ReaderSettingsEntity>> = rows
        override suspend fun upsertSettings(settings: List<ReaderSettingsEntity>) {
            val keys = settings.map { it.key }.toSet()
            rows.value = rows.value.filterNot { it.key in keys } + settings
        }
        override suspend fun upsertSettingsWithMutations(mutations: List<ReaderSettingsMutation>) {
            upsertSettings(mutations.map { it.settings })
            outbox += mutations.mapNotNull { it.outboxEntry }
        }
    }

    private class Lengths(initial: Map<String, BookLength> = emptyMap()) : BookLengthDatabase {
        val rows = MutableStateFlow(initial.map { (uuid, length) -> BookLengthEntity(uuid, length.words, length.backMatterWords, length.pages, 0) })
        override fun observeAll(): Flow<List<BookLengthEntity>> = rows
        override suspend fun upsert(length: BookLengthEntity) { rows.value = rows.value.filterNot { it.bookUuid == length.bookUuid } + length }
        override suspend fun setPositions(bookUuid: String, positions: Int, measuredAtMillis: Long) = Unit
        override suspend fun delete(bookUuid: String) { rows.value = rows.value.filterNot { it.bookUuid == bookUuid } }
        suspend fun save(bookUuid: String, length: BookLength) =
            upsert(BookLengthEntity(bookUuid, length.words, length.backMatterWords, length.pages, 0))
    }

    private class Readings(initial: List<SyncedReadingEntity> = emptyList()) : SyncedReadingDatabase {
        val rows = MutableStateFlow(initial)
        override fun observeAll(): Flow<List<SyncedReadingEntity>> = rows
        override suspend fun record(bookUuid: String, progression: Double, atMillis: Long) = error("Not used")
    }

    private class Links(initial: List<BookLinkEntity> = emptyList()) : BookLinksDatabase {
        val links = MutableStateFlow(initial)
        override fun observeLinks(): Flow<List<BookLinkEntity>> = links
        override fun observeDecisions(): Flow<List<BookLinkDecisionEntity>> = error("Not used")
        override suspend fun getLinks(): List<BookLinkEntity> = error("Not used")
        override suspend fun getLink(linkId: String): BookLinkEntity? = error("Not used")
        override suspend fun getDecision(pairKey: String): BookLinkDecisionEntity? = error("Not used")
        override suspend fun write(write: BookLinkWrite) = error("Not used")
        override suspend fun setLinkRemoteRevision(linkId: String, remoteRevision: Long) = error("Not used")
        override suspend fun setDecisionRemoteRevision(pairKey: String, remoteRevision: Long) = error("Not used")
    }

    @Test
    fun syncedReadingAndLiveLinksReachTheGoal() = runTest {
        val readings = Readings(listOf(SyncedReadingEntity("abs-item", 2026, 1.0, 1_000L)))
        val links = Links(listOf(BookLinkEntity("link-1", listOf("library:ebook", "audiobookshelf:abs-item", "bogus"), "t", "t")))
        val goals = ReadingGoalsDataRepository(FakeSettings(), Lengths(), readings, links).observeGoals()

        assertEquals(listOf(SyncedReading("abs-item", 1.0, 1_000L)), goals.first().syncedReadings)
        assertEquals(mapOf("ebook" to "link-1", "abs-item" to "link-1"), goals.first().linkIds)
        links.links.value = emptyList()
        assertEquals(emptyMap(), goals.first().linkIds)
    }

    @Test
    fun theCountedLengthsReachTheGoalAndAreNeverSynced() = runTest {
        val settings = FakeSettings()
        val lengths = Lengths(mapOf("a" to BookLength(words = 500_000)))
        val repository = ReadingGoalsDataRepository(settings, lengths, Readings(), Links())
        assertEquals(mapOf("a" to BookLength(words = 500_000)), repository.observeGoals().first().lengths)
        lengths.save("b", BookLength(pages = 12))
        assertEquals(setOf("a", "b"), repository.observeGoals().first().lengths.keys)
        repository.saveGoals(repository.observeGoals().first().copy(booksPerYear = 3))
        assertEquals(setOf("goal_daily_minutes", "goal_books_per_year"), settings.outbox.map { it.entityId }.toSet())
    }

    @Test
    fun goalsAreOffUntilSetAndSaveAsSyncedSettings() = runTest {
        val settings = FakeSettings()
        settings.rows.value = listOf(ReaderSettingsEntity("font_size", "18", remoteRevision = 4, deletedAt = null))
        val repository = ReadingGoalsDataRepository(settings, Lengths(), Readings(), Links())
        assertEquals(ReadingGoals(), repository.observeGoals().first())

        repository.saveGoals(ReadingGoals(dailyMinutes = 30, booksPerYear = 0))

        assertEquals(ReadingGoals(dailyMinutes = 30), repository.observeGoals().first())
        assertEquals(
            setOf("goal_daily_minutes" to "30", "goal_books_per_year" to "0"),
            settings.outbox.map { it.entityId to it.payload }.toSet(),
        )
        assertTrue(settings.outbox.all { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS })

        // Saving the same goals again queues nothing.
        repository.saveGoals(ReadingGoals(dailyMinutes = 30))
        assertEquals(2, settings.outbox.size)
    }

    @Test
    fun aGoalArrivingFromAnotherDeviceShows() = runTest {
        val settings = FakeSettings()
        val repository = ReadingGoalsDataRepository(settings, Lengths(), Readings(), Links())
        settings.upsertSettings(listOf(ReaderSettingsEntity("goal_books_per_year", "24", remoteRevision = 9, deletedAt = null)))
        assertEquals(ReadingGoals(booksPerYear = 24), repository.observeGoals().first())
    }

    @Test
    fun handFinishMarksReadFromTheSyncedSettings() = runTest {
        val settings = FakeSettings()
        settings.rows.value = listOf(
            ReaderSettingsEntity("book_mark_a", "finished:1000", remoteRevision = null, deletedAt = null),
            ReaderSettingsEntity("book_mark_b", "unread:2000", remoteRevision = 3, deletedAt = null),
            ReaderSettingsEntity("book_mark_c", "nonsense", remoteRevision = null, deletedAt = null),
            ReaderSettingsEntity("book_mark_d", "finished:5", remoteRevision = null, deletedAt = "2026-10-16"),
        )
        assertEquals(
            mapOf("a" to BookFinishMark(true, 1000), "b" to BookFinishMark(false, 2000)),
            ReadingGoalsDataRepository(settings, Lengths(), Readings(), Links()).observeGoals().first().finishMarks,
        )
    }

    @Test
    fun marksAtTheSameTimeInBothKeyFormsKeepFinishedWhateverTheRowOrder() = runTest {
        val uuid = "6f1c2a9e-0b3d-4c5e-8f7a-1b2c3d4e5f60"
        for (oldFinished in listOf(true, false)) {
            val old = ReaderSettingsEntity("book_mark_$uuid", if (oldFinished) "finished:100" else "unread:100", remoteRevision = null, deletedAt = null)
            val new = ReaderSettingsEntity("book_mark_" + uuid.replace('-', '_'), if (oldFinished) "\"unread:100:$uuid\"" else "\"finished:100:$uuid\"", remoteRevision = null, deletedAt = null)
            for (rows in listOf(listOf(old, new), listOf(new, old))) {
                val settings = FakeSettings().apply { this.rows.value = rows }
                assertEquals(mapOf(uuid to BookFinishMark(true, 100)), ReadingGoalsDataRepository(settings, Lengths(), Readings(), Links()).observeGoals().first().finishMarks)
            }
        }
    }
}
