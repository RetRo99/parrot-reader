package com.retro99.server.implementation.source

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.server.api.ServerPosition
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0556: a local save for a book id the library renamed lands on the new id. */
class ServerPositionRenamedBookTest {

    private val live = mutableSetOf("renamed-new")
    private val positions = RecordingPositionDatabase()
    private val source = ServerPositionLocalDataSource(
        positionDatabase = positions,
        databaseExecutor = DirectExecutor(),
        libraryBooksDatabase = object : NoLibraryBooks() {
            override suspend fun getLibraryBookById(libraryBookId: String): LibraryBookEntity? =
                if (libraryBookId in live) book(libraryBookId) else null
        },
        prepareActivityRecorder = PrepareActivityRecorder(InMemoryPrepareActivity(), CoalescingOutbox()) {
            com.retro99.server.api.SourceDeviceIdentity(id = "device", name = null)
        },
    )

    @BeforeTest
    fun clearRedirects() = LibraryBookRedirects.clear()

    @Test
    fun `a local save for a renamed book is stored and queued under the new id`() = runTest {
        LibraryBookRedirects.record("renamed-old", "renamed-new")

        source.savePosition(position("renamed-old"))

        assertEquals(setOf("renamed-new"), positions.stored.keys)
        assertEquals(listOf("renamed-new"), positions.mutations.map { it.entityId })
    }

    @Test
    fun `a local save for a book renamed to a deleted book is dropped`() = runTest {
        LibraryBookRedirects.record("renamed-old", "gone")

        source.savePosition(position("renamed-old"))

        assertEquals(emptySet(), positions.stored.keys)
        assertEquals(emptyList(), positions.mutations.map { it.entityId })
    }

    @Test
    fun `a local save follows a chain of renames to the last book`() = runTest {
        LibraryBookRedirects.record("renamed-old", "middle")
        LibraryBookRedirects.record("middle", "renamed-new")

        source.savePosition(position("renamed-old"))

        assertEquals(setOf("renamed-new"), positions.stored.keys)
        assertEquals(listOf("renamed-new"), positions.mutations.map { it.entityId })
    }

    @Test
    fun `a local save through a cycle of redirects between dead books is dropped`() = runTest {
        LibraryBookRedirects.record("renamed-old", "other")
        LibraryBookRedirects.record("other", "renamed-old")

        source.savePosition(position("renamed-old"))

        assertEquals(emptySet(), positions.stored.keys)
        assertEquals(emptyList(), positions.mutations.map { it.entityId })
    }

    @Test
    fun `a local save for a book the library deleted is dropped`() = runTest {
        LibraryBookRedirects.recordDeleted("deleted-book")

        source.savePosition(position("deleted-book"))

        assertEquals(emptySet(), positions.stored.keys)
        assertEquals(emptyList(), positions.mutations.map { it.entityId })
    }

    @Test
    fun `a local save for an id that never was a library book is stored after another book was deleted`() = runTest {
        LibraryBookRedirects.recordDeleted("deleted-book")

        source.savePosition(position("other-key"))

        assertEquals(setOf("other-key"), positions.stored.keys)
    }

    private fun book(id: String) = LibraryBookEntity(
        libraryBookId = id,
        title = "Book",
        sourceContentHash = "hash-1",
        sourceContentHashAlgorithm = "sha-256-v1",
        addedAt = "2026-09-30T00:00:00Z",
    )

    private fun position(id: String) = ServerPosition(
        bookUuid = id,
        serverId = LOCAL_SERVER_ID,
        timestamp = 1L,
        createdAt = null,
        updatedAt = "2026-11-18T10:00:00Z",
        locatorHref = "chapter-1",
        locatorType = "epub",
        locatorTitle = "Chapter 1",
        locatorTarget = null,
        audioTimestampMs = null,
        chapterIndex = 1,
        progression = 0.5,
        totalChapters = 3,
        totalDurationMs = null,
        totalProgression = 0.2,
        position = 1,
    )
}
