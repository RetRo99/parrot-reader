package com.retro99.books.data

import com.retro99.books.data.source.LibraryLocalDataSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The library's book ids name every book that exists, also one the shelf hides for now (a Parrot
 * Cloud book while the cloud session is not active, one being re-uploaded): only a delete
 * removes an id, so pages of hidden books are never dropped as if the book were gone.
 */
class LibraryBookIdsTest {

    private val books = FakeLibraryBooksDatabase(testLibraryBook(HIDDEN_ID), testLibraryBook(DELETED_ID))
    private val classUnderTest = LibraryLocalDataSource(
        libraryBooksDatabase = books,
        deviceFilesDatabase = FakeDeviceFilesDatabase(),
        cloudFilesDatabase = InMemoryCloudFilesDatabase(),
        databaseExecutor = DirectDatabaseExecutor,
        fileStore = InMemoryFileStore(),
        importJournal = FakeLibraryImportJournal(),
        audioTracksDatabase = InMemoryAudioTracks(),
        bookIdOwner = TestBookIdOwner,
    )

    @Test
    fun `a book the shelf hides keeps its id and a deleted one loses it`() = runTest {
        // Given: neither book has a file on this device or a Parrot Cloud file the shelf would list
        assertEquals(setOf(HIDDEN_ID, DELETED_ID), classUnderTest.observeLibraryBookIds().first())

        // When
        classUnderTest.deleteBookFromDevice(DELETED_ID)

        // Then
        assertEquals(setOf(HIDDEN_ID), classUnderTest.observeLibraryBookIds().first())
    }

    private companion object {
        const val HIDDEN_ID = "book-hidden-from-the-shelf"
        const val DELETED_ID = "book-deleted"
    }
}
