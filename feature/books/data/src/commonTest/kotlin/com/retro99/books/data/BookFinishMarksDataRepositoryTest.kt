package com.retro99.books.data

import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookFinishMarks
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.ReaderSettingsMutation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The book page reads the very mark the Library's Mark as finished / unread writes. */
class BookFinishMarksDataRepositoryTest {

    private class FakeSettings : ReaderSettingsDatabase {
        val rows = MutableStateFlow<List<ReaderSettingsEntity>>(emptyList())
        override suspend fun getAll() = rows.value
        override fun observeAll(): Flow<List<ReaderSettingsEntity>> = rows
        override suspend fun upsertSettings(settings: List<ReaderSettingsEntity>) {
            val keys = settings.map { it.key }.toSet()
            rows.value = rows.value.filterNot { it.key in keys } + settings
        }
        override suspend fun upsertSettingsWithMutations(mutations: List<ReaderSettingsMutation>) =
            upsertSettings(mutations.map { it.settings })
    }

    private val uuid = "6f1c2a9e-0b3d-4c5e-8f7a-1b2c3d4e5f60"

    @Test
    fun aBookWithNoMarkIsNotFinished() = runTest {
        assertNull(BookFinishMarksDataRepository(FakeSettings()).observe(uuid).first())
    }

    @Test
    fun theLibrarysMarkShowsAndUnreadUndoesIt() = runTest {
        val repository = BookFinishMarksDataRepository(FakeSettings())
        // The Library marks a selection; the page marks a selection of one, through the same call.
        repository.mark(listOf(uuid, "other"), finished = true)
        assertEquals(true, repository.observe(uuid).first()?.finished)

        repository.mark(listOf(uuid), finished = false)
        assertEquals(false, repository.observe(uuid).first()?.finished)
        assertEquals(true, repository.observe("other").first()?.finished)
    }

    @Test
    fun anOldKeyFormIsReadAndTheLaterMarkWins() = runTest {
        val settings = FakeSettings()
        settings.rows.value = listOf(
            // Before 2026-10-18 the key held the raw uuid and the value had no quotes.
            ReaderSettingsEntity(BookFinishMarks.KEY_PREFIX + uuid, "finished:100", remoteRevision = null, deletedAt = null),
        )
        val repository = BookFinishMarksDataRepository(settings)
        assertEquals(true, repository.observe(uuid).first()?.finished)

        settings.rows.value += ReaderSettingsEntity(BookFinishMarks.key(uuid), "\"unread:200:$uuid\"",
            remoteRevision = null, deletedAt = null)
        assertEquals(false, repository.observe(uuid).first()?.finished)
    }

    @Test
    fun aDeletedMarkIsNoMark() = runTest {
        val settings = FakeSettings()
        settings.rows.value = listOf(ReaderSettingsEntity(BookFinishMarks.key(uuid), "\"finished:100:$uuid\"",
            remoteRevision = 3, deletedAt = "2026-10-19T10:00:00Z"))
        assertNull(BookFinishMarksDataRepository(settings).observe(uuid).first())
    }

    @Test
    fun everyMarkComesByBookAndTheLaterKeyFormWins() = runTest {
        val settings = FakeSettings()
        settings.rows.value = listOf(
            ReaderSettingsEntity(BookFinishMarks.KEY_PREFIX + uuid, "finished:100", remoteRevision = null, deletedAt = null),
            ReaderSettingsEntity(BookFinishMarks.key(uuid), "\"unread:200:$uuid\"", remoteRevision = null, deletedAt = null),
            ReaderSettingsEntity(BookFinishMarks.key("other"), "\"finished:50:other\"", remoteRevision = null, deletedAt = null),
            ReaderSettingsEntity("goal_books_per_year", "12", remoteRevision = null, deletedAt = null),
        )
        val all = BookFinishMarksDataRepository(settings).observeAll().first()
        assertEquals(mapOf(uuid to BookFinishMark(false, 200), "other" to BookFinishMark(true, 50)), all)
    }

    @Test
    fun marksAtTheSameTimeInBothKeyFormsKeepFinishedWhateverTheRowOrder() = runTest {
        for (oldFinished in listOf(true, false)) {
            val old = ReaderSettingsEntity(BookFinishMarks.KEY_PREFIX + uuid, if (oldFinished) "finished:100" else "unread:100", remoteRevision = null, deletedAt = null)
            val new = ReaderSettingsEntity(BookFinishMarks.key(uuid), BookFinishMarks.encode(uuid, BookFinishMark(!oldFinished, 100)), remoteRevision = null, deletedAt = null)
            for (rows in listOf(listOf(old, new), listOf(new, old))) {
                val repository = BookFinishMarksDataRepository(FakeSettings().apply { this.rows.value = rows })
                assertEquals(BookFinishMark(true, 100), repository.observe(uuid).first())
                assertEquals(mapOf(uuid to BookFinishMark(true, 100)), repository.observeAll().first())
            }
        }
    }
}
