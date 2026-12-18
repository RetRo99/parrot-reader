package com.retro99.server.implementation.source

import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.DropboxReadingPositionMutation
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.SyncJson
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A Dropbox book's place goes to the position row and, in one write, to the Parrot Cloud queue. */
class DropboxPositionSaveTest {
    private val positions = RecordingPositionDatabase()
    private val source = ServerPositionLocalDataSource(
        positionDatabase = positions,
        databaseExecutor = DirectExecutor(),
        // even if a library row existed under this id, a Dropbox place carries no library book id
        libraryBooksDatabase = object : LibraryBooksDatabase by NoLibraryBooks() {
            override suspend fun getLibraryBookById(libraryBookId: String) =
                LibraryBookEntity(libraryBookId = libraryBookId, title = "Book", addedAt = "t")
        },
        prepareActivityRecorder = PrepareActivityRecorder(InMemoryPrepareActivity(), CoalescingOutbox()) {
            SourceDeviceIdentity(id = "device", name = null)
        },
    )

    @Test
    fun `a Dropbox save writes the place and one unassigned outbox row`() = runTest {
        source.savePositionForBookKey(reading().copy(sourceDeviceId = "device-1", deviceName = "Pixel 9"))

        val stored = positions.stored.getValue(KEY)
        assertEquals("OEBPS/ch05.xhtml", stored.locatorHref)
        assertNull(stored.libraryBookId)
        assertEquals(1L, stored.localGeneration)
        val row = positions.mutations.single()
        assertEquals(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, row.entityType)
        assertEquals(KEY, row.entityId)
        assertNull(row.cloudUserId)
        val payload = SyncJson.decodeFromString<DropboxReadingPositionMutation>(row.payload)
        assertEquals(KEY, payload.bookKey)
        assertEquals(0.3, payload.position.totalProgression)
        assertEquals(SourceDeviceIdentity("device-1", "Pixel 9"), payload.sourceDevice)
    }

    @Test
    fun `a second Dropbox save queues again on the next generation`() = runTest {
        source.savePositionForBookKey(reading())
        source.savePositionForBookKey(reading().copy(totalProgression = 0.4))

        assertEquals(2L, positions.stored.getValue(KEY).localGeneration)
        assertEquals(2, positions.mutations.size)
        assertEquals(2L, positions.mutations.last().localGeneration)
    }

    @Test
    fun `listening does not move where Read opens for a Dropbox book`() = runTest {
        source.savePositionForBookKey(reading())

        source.savePositionForBookKey(listening())

        val stored = positions.stored.getValue(KEY)
        assertEquals("OEBPS/ch05.xhtml", stored.locatorHref)
        assertEquals(61_000L, stored.audioTimestampMs)
        val sent = SyncJson.decodeFromString<DropboxReadingPositionMutation>(positions.mutations.last().payload)
        assertEquals("OEBPS/ch05.xhtml", sent.position.locatorHref)
    }

    @Test
    fun `a plain local save of a Dropbox place still queues nothing`() = runTest {
        source.savePosition(reading())

        assertEquals(emptyList(), positions.mutations)
    }

    private fun reading() = ServerPosition(
        bookUuid = KEY, serverId = "dropbox-device", timestamp = 1L, createdAt = null, updatedAt = null,
        locatorHref = "OEBPS/ch05.xhtml", locatorType = "application/xhtml+xml", locatorTitle = "Chapter 5",
        locatorTarget = null, audioTimestampMs = null, chapterIndex = null, progression = 0.25,
        totalChapters = 20, totalDurationMs = null, totalProgression = 0.3, position = null,
    )

    private fun listening() = reading().copy(
        timestamp = 2L, locatorHref = null, locatorType = null, locatorTitle = null,
        audioTimestampMs = 61_000L, chapterIndex = 3, progression = 0.6, totalProgression = 0.6,
    )

    private companion object {
        const val KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    }
}
