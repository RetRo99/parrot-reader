package com.retro99.server.parrotcloud

import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.data.LibraryBookSyncApplier
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParrotCloudLibraryMutationApplierTest {
    private val json = Json { encodeDefaults = true }

    @Test
    fun acceptedMutationRecordsTheServerRevision() = runTest {
        val database = ParrotTestLibraryBooksDatabase(parrotTestBook(BOOK_ID))
        val applier = ParrotCloudLibraryMutationApplier(
            LibraryBookSyncApplier(database),
            ParrotCloudBookLinkSync(ParrotTestBookLinksDatabase()),
            testReaderSettingsSync(),
            testSavedItemSync(),
            testPrepareActivitySync(),
            testShelvesSync(),
            testBookOverrideSync(),
            testPenStrokeSync(),
        )

        applier.onAccepted(
            entry = entry(json.encodeToString(bookPayload())),
            response = SyncMutationResponse(
                mutationId = "mutation-1",
                status = "accepted",
                revision = 12L,
                payload = null,
                reason = null,
            ),
        )

        assertEquals(BOOK_ID, database.upserted.single().libraryBookId)
        assertEquals(12L, database.upserted.single().remoteRevision)
    }

    @Test
    fun conflictPayloadIsAppliedAsRemoteLibraryState() = runTest {
        val database = ParrotTestLibraryBooksDatabase()
        val applier = ParrotCloudLibraryMutationApplier(
            LibraryBookSyncApplier(database),
            ParrotCloudBookLinkSync(ParrotTestBookLinksDatabase()),
            testReaderSettingsSync(),
            testSavedItemSync(),
            testPrepareActivitySync(),
            testShelvesSync(),
            testBookOverrideSync(),
            testPenStrokeSync(),
        )

        applier.onConflict(
            entry = entry("{}"),
            response = SyncMutationResponse(
                mutationId = "mutation-1",
                status = "conflict",
                revision = 13L,
                payload = json.encodeToString(bookPayload().copy(title = "remote title")),
                reason = "stale revision",
            ),
        )

        assertEquals("remote title", database.upserted.single().title)
        assertEquals(13L, database.upserted.single().remoteRevision)
    }

    @Test
    fun acceptedSessionMutationNeedsNoLocalBookMetadataUpdate() = runTest {
        val database = ParrotTestLibraryBooksDatabase()
        val applier = ParrotCloudLibraryMutationApplier(
            LibraryBookSyncApplier(database),
            ParrotCloudBookLinkSync(ParrotTestBookLinksDatabase()),
            testReaderSettingsSync(),
            testSavedItemSync(),
            testPrepareActivitySync(),
            testShelvesSync(),
            testBookOverrideSync(),
            testPenStrokeSync(),
        )

        applier.onAccepted(
            entry = entry(payload = "{}").copy(
                entityType = SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
            ),
            response = SyncMutationResponse(
                mutationId = "mutation-1",
                status = "accepted",
                revision = 1L,
                payload = null,
                reason = null,
            ),
        )

        assertEquals(emptyList(), database.upserted)
    }

    @Test
    fun conflictSessionMutationDoesNotTouchLibraryState() = runTest {
        val database = ParrotTestLibraryBooksDatabase()
        val applier = ParrotCloudLibraryMutationApplier(
            LibraryBookSyncApplier(database),
            ParrotCloudBookLinkSync(ParrotTestBookLinksDatabase()),
            testReaderSettingsSync(),
            testSavedItemSync(),
            testPrepareActivitySync(),
            testShelvesSync(),
            testBookOverrideSync(),
            testPenStrokeSync(),
        )

        applier.onConflict(
            entry = entry("{}").copy(
                entityType = SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
            ),
            response = SyncMutationResponse(
                mutationId = "mutation-1",
                status = "conflict",
                revision = 1L,
                payload = """{"title":"remote title"}""",
                reason = "stale revision",
            ),
        )

        assertEquals(emptyList(), database.upserted)
    }

    @Test
    fun `a book conflict is settled - not kept in the outbox`() {
        val applier = ParrotCloudLibraryMutationApplier(
            LibraryBookSyncApplier(ParrotTestLibraryBooksDatabase()),
            ParrotCloudBookLinkSync(ParrotTestBookLinksDatabase()),
            testReaderSettingsSync(),
            testSavedItemSync(),
            testPrepareActivitySync(),
            testShelvesSync(),
            testBookOverrideSync(),
            testPenStrokeSync(),
        )

        assertTrue(applier.discardsConflict(entry("{}")))
        assertFalse(applier.discardsConflict(entry("{}").copy(entityType = SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION)))
    }

    @Test
    fun conflictOverADeletedBookNamesTheRevisionToReviveItOn() = runTest {
        val database = ParrotTestLibraryBooksDatabase(parrotTestBook(BOOK_ID))
        val applier = testApplier(database)
        val response = SyncMutationResponse(
            mutationId = "mutation-1",
            status = "conflict",
            revision = 7L,
            payload = json.encodeToString(bookPayload().copy(deletedAt = "2026-11-14T10:00:00Z")),
            reason = null,
        )

        val firstImport = entry("{}").copy(baseRevision = null)
        applier.onConflict(firstImport, response)

        assertEquals(7L, applier.revivalBase(firstImport, response))
        // The person just imported it: the row stays on the shelf, on the server's revision
        assertEquals(null, database.upserted.single().deletedAt)
        assertEquals(7L, database.upserted.single().remoteRevision)
    }

    @Test
    fun `a stale queued edit of a book the server deleted is not revived`() = runTest {
        val applier = testApplier(ParrotTestLibraryBooksDatabase(parrotTestBook(BOOK_ID)))
        val response = SyncMutationResponse(
            mutationId = "mutation-1",
            status = "conflict",
            revision = 7L,
            payload = json.encodeToString(bookPayload().copy(deletedAt = "2026-11-14T10:00:00Z")),
            reason = null,
        )

        // base 4, no explicit revive: an ordinary queued upsert from before the deletion
        assertEquals(null, applier.revivalBase(entry("""{"title":"Edited"}"""), response))
        assertTrue(applier.discardsConflict(entry("{}")), "so the conflict drops the entry")
    }

    @Test
    fun `a stale queued edit of a book the server deleted removes the book here`() = runTest {
        val database = ParrotTestLibraryBooksDatabase(parrotTestBook(BOOK_ID))
        val applier = testApplier(database)
        val response = SyncMutationResponse(
            mutationId = "mutation-1",
            status = "conflict",
            revision = 7L,
            payload = json.encodeToString(bookPayload().copy(deletedAt = "2026-11-14T10:00:00Z")),
            reason = null,
        )

        applier.onConflict(entry("""{"title":"Edited"}"""), response)

        // QA-BUG-0578: the dropped edit must not leave the book alive until the next pull
        assertEquals("2026-11-14T10:00:00Z", database.books.getValue(BOOK_ID).deletedAt)
    }

    private val deletedHere = "2026-11-20T09:00:00Z"

    @Test
    fun `a queued edit of a book deleted here stays deleted when the server row is live`() = runTest {
        val database = ParrotTestLibraryBooksDatabase(parrotTestBook(BOOK_ID).copy(deletedAt = deletedHere))
        val response = SyncMutationResponse("mutation-1", "conflict", revision = 7L, payload = json.encodeToString(bookPayload()), reason = null)

        testApplier(database).onConflict(entry("""{"title":"Edited"}"""), response)

        assertEquals(deletedHere, database.books.getValue(BOOK_ID).deletedAt)
    }

    @Test
    fun `a live server row leaves a book that is not deleted here alone`() = runTest {
        val database = ParrotTestLibraryBooksDatabase(parrotTestBook(BOOK_ID))
        val response = SyncMutationResponse("mutation-1", "conflict", revision = 7L, payload = json.encodeToString(bookPayload().copy(title = "Remote")), reason = null)

        testApplier(database).onConflict(entry("""{"title":"Edited"}"""), response)

        assertEquals(null, database.books.getValue(BOOK_ID).deletedAt)
        assertEquals("Remote", database.books.getValue(BOOK_ID).title)
    }

    @Test
    fun `an explicit revive entry against a server tombstone still revives`() = runTest {
        val database = ParrotTestLibraryBooksDatabase(parrotTestBook(BOOK_ID).copy(deletedAt = deletedHere))
        val applier = testApplier(database)
        val response = SyncMutationResponse(
            "mutation-1", "conflict", revision = 7L,
            payload = json.encodeToString(bookPayload().copy(deletedAt = "2026-11-14T10:00:00Z")), reason = null,
        )
        val revive = entry("""{"title":"Again","revive":true}""")

        applier.onConflict(revive, response)

        assertEquals(7L, applier.revivalBase(revive, response))
        assertEquals(deletedHere, database.books.getValue(BOOK_ID).deletedAt, "the revival, not the answer, brings it back")
    }

    @Test
    fun `a hash taken answer never touches the deletedAt of this book`() = runTest {
        val database = ParrotTestLibraryBooksDatabase(
            parrotTestBook(BOOK_ID).copy(deletedAt = deletedHere),
            parrotTestBook(EXISTING_ID),
        )
        val holder = bookPayload().copy(libraryBookId = EXISTING_ID, remoteRevision = 9L)
        val response = SyncMutationResponse(
            "mutation-1", "conflict", revision = 9L, payload = json.encodeToString(holder),
            reason = "library_book_hash_taken", existingBookId = EXISTING_ID,
        )

        testApplier(database).onConflict(entry("""{"title":"Edited"}"""), response)

        assertEquals(deletedHere, database.books.getValue(BOOK_ID).deletedAt)
    }

    @Test
    fun `an explicit re-import revives the book even on a stale base`() = runTest {
        val applier = testApplier(ParrotTestLibraryBooksDatabase(parrotTestBook(BOOK_ID)))
        val response = SyncMutationResponse(
            mutationId = "mutation-1",
            status = "conflict",
            revision = 7L,
            payload = json.encodeToString(bookPayload().copy(deletedAt = "2026-11-14T10:00:00Z")),
            reason = null,
        )

        assertEquals(7L, applier.revivalBase(entry("""{"title":"Again","revive":true}"""), response))
    }

    @Test
    fun conflictOverALiveBookNeedsNoRevival() = runTest {
        val applier = testApplier(ParrotTestLibraryBooksDatabase())
        val response = SyncMutationResponse(
            mutationId = "mutation-1",
            status = "conflict",
            revision = 7L,
            payload = json.encodeToString(bookPayload()),
            reason = null,
        )

        assertEquals(null, applier.revivalBase(entry("{}"), response))
    }

    @Test
    fun theDeletedAtOfAPulledBookReachesTheSnapshot() {
        val payload = json.decodeFromString<ParrotCloudBookPayload>(
            """{"library_book_id":"$BOOK_ID","title":"T","remote_revision":4,"deleted_at":"2026-11-14T10:00:00Z"}""",
        )

        assertEquals("2026-11-14T10:00:00Z", payload.toSyncLibraryBookSnapshot(4L).deletedAt)
    }

    private fun testApplier(database: ParrotTestLibraryBooksDatabase) = ParrotCloudLibraryMutationApplier(
        LibraryBookSyncApplier(database),
        ParrotCloudBookLinkSync(ParrotTestBookLinksDatabase()),
        testReaderSettingsSync(),
        testSavedItemSync(),
        testPrepareActivitySync(),
        testShelvesSync(),
        testBookOverrideSync(),
        testPenStrokeSync(),
    )

    private fun entry(payload: String) = SyncOutboxEntry(
        mutationId = "mutation-1",
        cloudUserId = "account",
        entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
        entityId = BOOK_ID,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = payload,
        baseRevision = 4L,
        createdAt = "2026-09-22T12:00:00Z",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
    )

    @Test
    fun `a duplicate saves the server's book by its own id`() = runTest {
        // Given
        val database = ParrotTestLibraryBooksDatabase()
        val applier = ParrotCloudLibraryMutationApplier(
            LibraryBookSyncApplier(database),
            ParrotCloudBookLinkSync(ParrotTestBookLinksDatabase()),
            testReaderSettingsSync(),
            testSavedItemSync(),
            testPrepareActivitySync(),
            testShelvesSync(),
            testBookOverrideSync(),
            testPenStrokeSync(),
        )
        val serverBook = bookPayload().copy(libraryBookId = EXISTING_ID, remoteRevision = 7L)

        // When
        applier.onDuplicate(
            entry = entry(json.encodeToString(bookPayload())),
            response = SyncMutationResponse(
                mutationId = "mutation-1",
                status = "duplicate",
                revision = null,
                payload = json.encodeToString(serverBook),
                reason = null,
                existingBookId = EXISTING_ID,
            ),
        )

        // Then
        val saved = database.upserted.single()
        assertEquals(EXISTING_ID, saved.libraryBookId)
        assertEquals(7L, saved.remoteRevision)
        assertEquals("hash", saved.sourceContentHash)
    }

    private fun bookPayload() = ParrotCloudBookPayload(
        libraryBookId = BOOK_ID,
        sourceContentHash = "hash",
        sourceContentHashAlgorithm = "sha-256-v1",
        title = "book title",
        author = "author",
        format = "ebook",
        metadataJson = "metadata",
        remoteRevision = 9L,
    )

    private companion object {
        const val BOOK_ID = "11111111-1111-4111-8111-111111111111"
        const val EXISTING_ID = "22222222-2222-4222-8222-222222222222"
    }
}
