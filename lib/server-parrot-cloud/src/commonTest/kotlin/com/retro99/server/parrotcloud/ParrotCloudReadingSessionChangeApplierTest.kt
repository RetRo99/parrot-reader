package com.retro99.server.parrotcloud

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ParrotCloudReadingSessionChangeApplierTest {
    private val json = Json { encodeDefaults = true }

    @Test
    fun insertsRemoteSessionWhenNaturalKeyIsAbsent() = runTest {
        val database = RecordingReadingSessionDatabase()
        val applier = applier(database)

        applier.apply(json.encodeToJsonElement(payload()), ACCOUNT)

        val inserted = database.inserted.single()
        assertEquals("book-a", inserted.bookUuid)
        assertEquals(1_000L, inserted.startTime)
        assertEquals(1_000L, inserted.durationMs)
    }

    @Test
    fun skipsRemoteSessionAlreadyPresentLocally() = runTest {
        val existing = TestReadingSession(
            id = 1L,
            bookUuid = "book-a",
            bookTitle = "First Book",
            bookType = "ebook",
            startTime = 1_000L,
            endTime = 2_000L,
            durationMs = 1_000L,
        )
        val database = RecordingReadingSessionDatabase(sessions = listOf(existing))
        val applier = applier(database)

        applier.apply(json.encodeToJsonElement(payload()), ACCOUNT)

        assertTrue(database.inserted.isEmpty())
    }

    @Test
    fun insertsDistinctSessionForTheSameTimeWindowOnAnotherBook() = runTest {
        val existing = TestReadingSession(
            id = 1L,
            bookUuid = "other-book",
            bookTitle = "Other Book",
            bookType = "ebook",
            startTime = 1_000L,
            endTime = 2_000L,
            durationMs = 1_000L,
        )
        val database = RecordingReadingSessionDatabase(sessions = listOf(existing))
        val applier = applier(database)

        applier.apply(json.encodeToJsonElement(payload()), ACCOUNT)

        assertEquals(1, database.inserted.size)
    }

    @Test
    fun malformedPayloadFailsSoThePullCanRetry() = runTest {
        val database = RecordingReadingSessionDatabase()
        val applier = applier(database)

        assertFailsWith<SerializationException> {
            applier.apply(json.parseToJsonElement("""{"session_id":"rs1|x"}"""), ACCOUNT)
        }

        assertTrue(database.inserted.isEmpty())
    }

    @Test
    fun pulledSessionIsNotSweptAsALocalChange() = runTest {
        val database = RecordingReadingSessionDatabase(sessions = listOf(local(1L)))
        val outbox = RecordingSyncOutboxDatabase()
        val checkpoints = InMemorySyncCheckpointDatabase()
        val service = ParrotCloudReadingSessionSyncService(database, outbox, checkpoints)
        service.enqueueNewSessions(ACCOUNT)
        outbox.enqueued.clear()

        ParrotCloudReadingSessionChangeApplier(database, service).apply(json.encodeToJsonElement(payload()), ACCOUNT)

        assertEquals("2", checkpoints.getCheckpoint(SWEEP, ACCOUNT)?.cursor)
        service.enqueueNewSessions(ACCOUNT)
        assertTrue(outbox.enqueued.isEmpty())
    }

    @Test
    fun localSessionSavedBeforeThePullStillGoesUp() = runTest {
        val database = RecordingReadingSessionDatabase(sessions = listOf(local(1L)))
        val outbox = RecordingSyncOutboxDatabase()
        val checkpoints = InMemorySyncCheckpointDatabase()
        val service = ParrotCloudReadingSessionSyncService(database, outbox, checkpoints)
        service.enqueueNewSessions(ACCOUNT)
        outbox.enqueued.clear()
        database.insertSession(local(0L, start = 5_000L)) // read after the sweep, before the pull

        ParrotCloudReadingSessionChangeApplier(database, service).apply(json.encodeToJsonElement(payload()), ACCOUNT)

        assertEquals("1", checkpoints.getCheckpoint(SWEEP, ACCOUNT)?.cursor)
        service.enqueueNewSessions(ACCOUNT)
        assertEquals(listOf(5_000L, 1_000L), outbox.enqueued.map { it.payload.startTime() })
    }

    @Test
    fun localSessionSavedAfterThePullStillGoesUp() = runTest {
        val database = RecordingReadingSessionDatabase(sessions = listOf(local(1L)))
        val outbox = RecordingSyncOutboxDatabase()
        val checkpoints = InMemorySyncCheckpointDatabase()
        val service = ParrotCloudReadingSessionSyncService(database, outbox, checkpoints)
        service.enqueueNewSessions(ACCOUNT)
        outbox.enqueued.clear()

        ParrotCloudReadingSessionChangeApplier(database, service).apply(json.encodeToJsonElement(payload()), ACCOUNT)
        // Same times as the pulled one, other book: a genuine local session.
        database.insertSession(local(0L, book = "book-b", start = 1_000L))

        service.enqueueNewSessions(ACCOUNT)
        assertEquals(listOf("book-b"), outbox.enqueued.map { it.payload.bookUuid() })
    }

    @Test
    fun pullForAnotherAccountLeavesThisAccountsSweepAlone() = runTest {
        val database = RecordingReadingSessionDatabase(sessions = listOf(local(1L)))
        val checkpoints = InMemorySyncCheckpointDatabase()
        val service = ParrotCloudReadingSessionSyncService(database, RecordingSyncOutboxDatabase(), checkpoints)
        service.enqueueNewSessions(ACCOUNT)

        ParrotCloudReadingSessionChangeApplier(database, service).apply(json.encodeToJsonElement(payload()), "other")

        assertEquals("1", checkpoints.getCheckpoint(SWEEP, ACCOUNT)?.cursor)
    }

    private fun applier(database: RecordingReadingSessionDatabase) = ParrotCloudReadingSessionChangeApplier(
        database,
        ParrotCloudReadingSessionSyncService(database, RecordingSyncOutboxDatabase(), InMemorySyncCheckpointDatabase()),
    )

    private fun local(id: Long, book: String = "local-book", start: Long = 100L) = TestReadingSession(
        id = id,
        bookUuid = book,
        bookTitle = "Local",
        bookType = "ebook",
        startTime = start,
        endTime = start + 1_000L,
        durationMs = 1_000L,
    )

    private fun String.startTime() = json.parseToJsonElement(this).jsonObject["start_time"]!!.jsonPrimitive.long
    private fun String.bookUuid() = json.parseToJsonElement(this).jsonObject["book_uuid"]!!.jsonPrimitive.content

    private companion object {
        const val ACCOUNT = "account-1"
        const val SWEEP = "__reading_session_sweep__"
    }

    private fun payload() = ParrotCloudReadingSessionPayload(
        sessionId = "rs1|book-a|ebook|1000|2000|1000",
        bookUuid = "book-a",
        bookTitle = "First Book",
        bookType = "ebook",
        startTime = 1_000L,
        endTime = 2_000L,
        durationMs = 1_000L,
        readingSpeedWpm = 250,
    )
}
