package com.retro99.server.parrotcloud

import com.retro99.server.api.LocalReadingPositionMutation
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.ServerPosition
import com.retro99.sync.data.SyncOutboxPreflight
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/** outbox-orphans: reading places of books removed from this device used to wait forever in the count. */
class ParrotCloudProgressOutboxTest {

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; coerceInputValues = true }

    @Test
    fun `places of books gone from the device are sent or dropped so the count clears`() = runTest {
        // Given: three pending places, none of whose books is in library_books any more
        val outbox = MemoryOutbox(
            position("m-cloud", CLOUD_BOOK, libraryBookId = CLOUD_BOOK), // Parrot Cloud still has the book
            position("m-gone", GONE_BOOK, libraryBookId = GONE_BOOK), // Parrot Cloud never had it
            position("m-local", LOCAL_BOOK, libraryBookId = null), // no cloud identity at all
        )
        val preflight = SyncOutboxPreflight(outbox)
        assertEquals(3, preflight.pendingCount(USER))
        val sent = mutableListOf<String>()

        // When: one pass
        pushParrotCloudProgress(
            preflight.selectEligible(USER, maxEntries = 50),
            outbox,
            ParrotTestLibraryBooksDatabase(),
            json,
            send = server(cloudBooks = setOf(CLOUD_BOOK), outbox, sent),
        )

        // Then: the cloud book's place was sent and accepted, the never-cloud one answered "no such book"
        // and was dropped, the one with no identity was dropped without a trip; nothing waits.
        assertEquals(listOf("m-cloud", "m-gone"), sent)
        assertEquals(0, preflight.pendingCount(USER))
    }

    @Test
    fun `a place of a book still in the library is never dropped on a refusal`() = runTest {
        // Given: the book is in the library; its own upload has not reached the cloud yet
        val outbox = MemoryOutbox(position("m-1", CLOUD_BOOK, libraryBookId = CLOUD_BOOK))
        val preflight = SyncOutboxPreflight(outbox)

        // When
        pushParrotCloudProgress(
            preflight.selectEligible(USER, maxEntries = 50),
            outbox,
            ParrotTestLibraryBooksDatabase(parrotTestBook(CLOUD_BOOK)),
            json,
            send = server(cloudBooks = emptySet(), outbox, mutableListOf()),
        )

        // Then: it stays, counted, for the engine's retry
        assertEquals(1, preflight.pendingCount(USER))
        assertEquals("library_book_not_found", outbox.rows.single().lastError)
    }

    /** Parrot Cloud's push_sync_changes for positions, as ProgressSyncEngine records its answers. */
    private fun server(
        cloudBooks: Set<String>,
        outbox: MemoryOutbox,
        sent: MutableList<String>,
    ): suspend (List<SyncOutboxEntry>) -> Int = { entries ->
        entries.forEach { entry ->
            sent += entry.mutationId
            val bookId = json.decodeFromString<ParrotCloudReadingPositionPayload>(entry.payload).libraryBookId
            if (bookId in cloudBooks) {
                outbox.delete(entry.mutationId)
            } else {
                // Not replaceAll: Kotlin/Native wants an opt-in for it.
                val i = outbox.rows.indexOfFirst { it.mutationId == entry.mutationId }
                if (i >= 0) outbox.rows[i] = outbox.rows[i].copy(lastError = "library_book_not_found", attemptCount = 1)
            }
        }
        entries.size
    }

    private fun position(mutationId: String, bookUuid: String, libraryBookId: String?) = SyncOutboxEntry(
        mutationId = mutationId,
        cloudUserId = USER,
        entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
        entityId = bookUuid,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = json.encodeToString(
            LocalReadingPositionMutation(
                bookUuid = bookUuid,
                position = ServerPosition(
                    bookUuid = bookUuid,
                    serverId = "local",
                    libraryBookId = libraryBookId,
                    timestamp = 1L,
                    createdAt = "2026-10-15T20:56:00Z",
                    updatedAt = "2026-10-15T20:56:00Z",
                    locatorHref = "chapter-1.xhtml",
                    locatorType = "application/xhtml+xml",
                    locatorTitle = "Chapter 1",
                    locatorTarget = null,
                    audioTimestampMs = null,
                    chapterIndex = 0,
                    progression = 0.1,
                    totalChapters = 10,
                    totalDurationMs = null,
                    totalProgression = 0.1,
                    position = 1,
                ),
            ),
        ),
        baseRevision = null,
        createdAt = "2026-10-15T20:56:00Z",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        localGeneration = 1L,
    )

    private class MemoryOutbox(vararg initial: SyncOutboxEntry) : SyncOutboxDatabase {
        val rows = initial.toMutableList()
        override suspend fun enqueue(entry: SyncOutboxEntry) { rows += entry }
        override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
        override suspend fun getPending(cloudUserId: String) = rows.filter { it.cloudUserId == cloudUserId }
        override suspend fun getEligible(cloudUserId: String, now: String) = getPending(cloudUserId)
        override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
        override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
        override suspend fun markDispatched(mutationId: String) = Unit
        override suspend fun markConflict(mutationId: String, error: String) = Unit
        override suspend fun delete(mutationId: String) { rows.removeAll { it.mutationId == mutationId } }
        override suspend fun deleteByEntityType(entityType: String) = Unit
        override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) = Unit
        override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = Unit
        override suspend fun clearAllData() = rows.clear()
    }

    private companion object {
        const val USER = "user-1"
        const val CLOUD_BOOK = "11111111-1111-4111-8111-111111111111"
        const val GONE_BOOK = "22222222-2222-4222-8222-222222222222"
        const val LOCAL_BOOK = "33333333-3333-4333-8333-333333333333"
    }
}
