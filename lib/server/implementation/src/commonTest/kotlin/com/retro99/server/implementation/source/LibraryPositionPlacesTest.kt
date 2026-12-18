package com.retro99.server.implementation.source

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.server.api.ServerPosition
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A library book with an EPUB and an audiobook keeps one position row holding both places
 * (design/LIBRARY_AUDIOBOOKS_DESIGN.md, "Decided by the overseer"): listening never moves where
 * Read opens, reading never moves where Listen resumes; a readaloud save carries both.
 */
class LibraryPositionPlacesTest {

    private val positions = RecordingPositionDatabase()
    private val source = ServerPositionLocalDataSource(
        positionDatabase = positions,
        databaseExecutor = DirectExecutor(),
        libraryBooksDatabase = object : LibraryBooksDatabase by NoLibraryBooks() {
            override suspend fun getLibraryBookById(libraryBookId: String) =
                LibraryBookEntity(libraryBookId = libraryBookId, title = "Book", addedAt = "t")
        },
        prepareActivityRecorder = PrepareActivityRecorder(InMemoryPrepareActivity(), CoalescingOutbox()) {
            com.retro99.server.api.SourceDeviceIdentity(id = "device", name = null)
        },
    )

    @Test
    fun `listening does not move where Read opens`() = runTest {
        // Given
        source.savePosition(reading())

        // When
        source.savePosition(listening())

        // Then
        val stored = positions.stored.getValue(BOOK)
        assertEquals("OEBPS/ch05.xhtml" to 0.25, stored.locatorHref to stored.progression)
        assertEquals("#p12", stored.cssSelector)
        assertEquals(3 to 61_000L, stored.chapterIndex to stored.audioTimestampMs)
        assertTrue(positions.mutations.last().payload.contains("OEBPS/ch05.xhtml"), "Parrot Cloud gets the kept place too")
    }

    @Test
    fun `reading does not move where Listen resumes`() = runTest {
        // Given
        source.savePosition(listening())

        // When
        source.savePosition(reading())

        // Then
        val stored = positions.stored.getValue(BOOK)
        assertEquals(3 to 61_000L, stored.chapterIndex to stored.audioTimestampMs)
        assertEquals(900_000L to 3_600_000L, stored.bookTimeMs to stored.totalDurationMs)
        assertEquals("OEBPS/ch05.xhtml", stored.locatorHref)
    }

    @Test
    fun `a readaloud save moves both places together`() = runTest {
        // Given
        source.savePosition(reading())
        source.savePosition(listening())

        // When
        source.savePosition(
            reading().copy(locatorHref = "OEBPS/ch09.xhtml", audioTimestampMs = 5_000L, chapterIndex = 8),
        )

        // Then
        val stored = positions.stored.getValue(BOOK)
        assertEquals("OEBPS/ch09.xhtml", stored.locatorHref)
        assertEquals(8 to 5_000L, stored.chapterIndex to stored.audioTimestampMs)
    }

    private fun reading() = ServerPosition(
        bookUuid = BOOK,
        serverId = LOCAL_SERVER_ID,
        timestamp = 1L,
        createdAt = null,
        updatedAt = null,
        locatorHref = "OEBPS/ch05.xhtml",
        locatorType = "application/xhtml+xml",
        locatorTitle = "Chapter 5",
        locatorTarget = null,
        audioTimestampMs = null,
        chapterIndex = null,
        progression = 0.25,
        totalChapters = 20,
        totalDurationMs = null,
        totalProgression = 0.3,
        position = null,
        cssSelector = "#p12",
    )

    private fun listening() = ServerPosition(
        bookUuid = BOOK,
        serverId = LOCAL_SERVER_ID,
        timestamp = 2L,
        createdAt = null,
        updatedAt = null,
        locatorHref = null,
        locatorType = null,
        locatorTitle = null,
        locatorTarget = null,
        audioTimestampMs = 61_000L,
        chapterIndex = 3,
        progression = 0.6,
        totalChapters = 6,
        totalDurationMs = 3_600_000L,
        totalProgression = 0.6,
        position = null,
        bookTimeMs = 900_000L,
    )

    private companion object {
        const val BOOK = "library-book-1"
    }
}
