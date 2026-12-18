package com.retro99.reader.domain

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals

// QA-BUG-0526: the entry goes where the book is removed, not at launch.
class ClearCurrentlyReadingOfDeletedBookTest {
    private fun current(serverId: String, uuid: String) =
        CurrentlyReadingDomainModel(serverId, uuid, BookType.EBOOK, "Title", null, 0.5)

    @Test
    fun `deleting the book last read clears Continue reading`() {
        val repository = Repository(current(LOCAL_SERVER_ID, "a"))
        ClearCurrentlyReadingOfDeletedBook(repository).onDeletedFromDevice("a")
        assertEquals(1, repository.cleared)
    }

    @Test
    fun `deleting another book keeps Continue reading`() {
        val repository = Repository(current(LOCAL_SERVER_ID, "a"))
        ClearCurrentlyReadingOfDeletedBook(repository).onDeletedFromDevice("b")
        assertEquals(0, repository.cleared)
    }

    @Test
    fun `a book of another server with the same id is kept`() {
        val repository = Repository(current("audiobookshelf", "a"))
        ClearCurrentlyReadingOfDeletedBook(repository).onDeletedFromDevice("a")
        assertEquals(0, repository.cleared)
    }

    @Test
    fun `nothing to clear when nothing is current`() {
        val repository = Repository(null)
        ClearCurrentlyReadingOfDeletedBook(repository).onDeletedFromDevice("a")
        assertEquals(0, repository.cleared)
    }

    private class Repository(private val reading: CurrentlyReadingDomainModel?) : ReaderSettingsRepository {
        var cleared = 0
        override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> = error("not used")
        override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = emptyFlow()
        override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel) = Ok(Unit)
        override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = emptyFlow()
        override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>) = Ok(Unit)
        override suspend fun isEbookCached(bookUuid: String, bookType: BookType) = false
        override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType) = false
        override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = reading
        override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = flowOf(reading)
        override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
        override fun clearCurrentlyReading() { cleared++ }
    }
}
