package com.retro99.books.data

import com.retro99.books.data.source.LibraryLocalDataSource
import com.retro99.database.api.cloudfiles.CloudContentNoticeEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A stored Parrot Cloud content notice marks its book's record until it is dismissed. */
class LibraryContentNoticeTest {

    private val cloudFiles = InMemoryCloudFilesDatabase()
    private val classUnderTest = LibraryLocalDataSource(
        libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(BOOK_ID), testLibraryBook(OTHER_ID)),
        deviceFilesDatabase = FakeDeviceFilesDatabase(),
        cloudFilesDatabase = cloudFiles,
        databaseExecutor = DirectDatabaseExecutor,
        fileStore = InMemoryFileStore(),
        importJournal = FakeLibraryImportJournal(),
        audioTracksDatabase = InMemoryAudioTracks(),
        bookIdOwner = TestBookIdOwner,
    )

    @Test
    fun `a book with a stored notice is marked in the library and by id`() = runTest {
        // Given
        cloudFiles.upsertContentNotice(notice())

        // When
        val records = classUnderTest.observeLibrary().first().associateBy { record -> record.libraryBookId }

        // Then
        assertTrue(records.getValue(BOOK_ID).hasContentNotice)
        assertFalse(records.getValue(OTHER_ID).hasContentNotice)
        assertEquals(true, classUnderTest.getLibraryBook(BOOK_ID)?.hasContentNotice)
    }

    @Test
    fun `a dismissed notice no longer marks its book`() = runTest {
        // Given
        cloudFiles.upsertContentNotice(notice())

        // When
        cloudFiles.deleteContentNotice(NOTICE_ID)

        // Then
        val record = classUnderTest.observeLibrary().first().single { it.libraryBookId == BOOK_ID }
        assertFalse(record.hasContentNotice)
        assertEquals(false, classUnderTest.getLibraryBook(BOOK_ID)?.hasContentNotice)
    }

    private fun notice() = CloudContentNoticeEntity(
        id = NOTICE_ID,
        libraryBookId = BOOK_ID,
        outcome = "removed",
        createdAt = "2026-10-13T00:00:00Z",
        revision = 1,
    )

    private companion object {
        const val BOOK_ID = "book-with-notice"
        const val OTHER_ID = "book-without-notice"
        const val NOTICE_ID = "notice-1"
    }
}
