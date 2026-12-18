package com.retro99.server.parrotcloud

import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ParrotCloudClosingPushTest {

    @Test
    fun `each book's newest reading row is chosen as a pass chooses it`() {
        // Given: two rows for book A (generation 3 and 4), two of equal generation for book B
        val olderA = row("a-old", BOOK_A, generation = 3)
        val newerA = row("a-new", BOOK_A, generation = 4, state = SyncOutboxEntry.STATE_DISPATCHED)
        val firstB = row("b-first", BOOK_B, generation = 2)
        val laterB = row("b-later", BOOK_B, generation = 2)

        // When
        val chosen = listOf(newerA, firstB, olderA, laterB).progressReadyToSendAlone()

        // Then: highest generation, then the later row; a dispatched row is still sent
        assertEquals(listOf("a-new", "b-later"), chosen.map { it.mutationId }.sorted())
    }

    @Test
    fun `preserved conflicts and other kinds of rows are left out`() {
        val conflict = row("conflict", BOOK_A, generation = 9, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED)
        val pending = row("pending", BOOK_A, generation = 1)
        val settings = row("settings", BOOK_B, generation = 5, entityType = SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS)

        val chosen = listOf(conflict, pending, settings).progressReadyToSendAlone()

        assertEquals(listOf("pending"), chosen.map { it.mutationId })
    }

    @Test
    fun `a book whose own upload is still in the outbox is left out`() {
        // A pass sends the book first; sent alone, the server would store a rejection for the id.
        val book = row("book", BOOK_A, generation = 0, entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK)
        val placeA = row("place-a", BOOK_A, generation = 2)
        val placeB = row("place-b", BOOK_B, generation = 2)

        val chosen = listOf(book, placeA, placeB).progressReadyToSendAlone()

        assertEquals(listOf("place-b"), chosen.map { it.mutationId })
    }

    @Test
    fun `the body carries the mutation as pushProgress sends it`() {
        val body = progressPushBody(listOf(mutation()))

        assertEquals(0L, body.getValue("client_cursor").jsonPrimitive.long)
        val sent = body.getValue("mutations").jsonArray.single().jsonObject
        assertEquals(MUTATION_ID, sent.getValue("mutation_id").jsonPrimitive.content)
        assertEquals("reading_position", sent.getValue("entity_type").jsonPrimitive.content)
        assertEquals(BOOK_A, sent.getValue("entity_id").jsonPrimitive.content)
        assertEquals("upsert", sent.getValue("operation").jsonPrimitive.content)
        assertEquals(7L, sent.getValue("base_revision").jsonPrimitive.long)
        val payload = sent.getValue("payload").jsonObject
        assertEquals(BOOK_A, payload.getValue("library_book_id").jsonPrimitive.content)
        assertEquals("chapter-3.xhtml", payload.getValue("position").jsonObject.getValue("locatorHref").jsonPrimitive.content)
        assertEquals(DEVICE_ID, payload.getValue("source_device").jsonObject.getValue("id").jsonPrimitive.content)
    }

    @Test
    fun `the ready request has the address - the key - the token and the same body`() {
        val mutations = listOf(mutation())

        val request = readyProgressPush(mutations, ADDRESS, KEY, TOKEN)

        assertEquals(ADDRESS, request?.address)
        assertEquals(
            mapOf("apikey" to KEY, "Authorization" to "Bearer $TOKEN", "Content-Type" to "application/json"),
            request?.headers,
        )
        assertEquals(progressPushBody(mutations), Json.decodeFromString<JsonObject>(request!!.body))
    }

    @Test
    fun `nothing is ready without a token or without a place`() {
        assertNull(readyProgressPush(listOf(mutation()), ADDRESS, KEY, accessToken = null))
        assertNull(readyProgressPush(emptyList(), ADDRESS, KEY, TOKEN))
    }

    private fun row(
        id: String,
        book: String,
        generation: Long,
        state: String = SyncOutboxEntry.STATE_PENDING,
        entityType: String = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
    ) = SyncOutboxEntry(
        mutationId = id,
        cloudUserId = null,
        entityType = entityType,
        entityId = book,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = "{}",
        baseRevision = null,
        createdAt = "2026-10-14T10:00:00Z",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        localGeneration = generation,
        state = state,
    )

    private fun mutation() = ProgressMutation(
        mutationId = MUTATION_ID,
        entityId = BOOK_A,
        remoteBookId = BOOK_A,
        libraryBookId = BOOK_A,
        kind = ProgressKind.EBOOK,
        snapshot = ProgressSnapshot(
            timestamp = 1_760_000_000_000L,
            createdAt = "2026-10-14T10:00:00Z",
            updatedAt = "2026-10-14T10:00:01Z",
            locator = ProgressLocator("chapter-3.xhtml", "application/xhtml+xml", "Chapter 3", null, null),
            audioTimestampMs = null,
            chapterIndex = 2,
            progression = 0.4,
            totalChapters = 61,
            totalDurationMs = null,
            totalProgression = 0.05,
            position = 16,
        ),
        baseVersion = "7",
        observedAt = "2026-10-14T10:00:01Z",
        sourceDevice = ProgressSourceDevice(DEVICE_ID, "Browser"),
    )

    private companion object {
        const val BOOK_A = "11111111-1111-4111-8111-111111111111"
        const val BOOK_B = "22222222-2222-4222-8222-222222222222"
        const val MUTATION_ID = "33333333-3333-4333-8333-333333333333"
        const val DEVICE_ID = "44444444-4444-4444-8444-444444444444"
        const val ADDRESS = "http://127.0.0.1:54321/rest/v1/rpc/push_sync_changes"
        const val KEY = "publishable-key"
        const val TOKEN = "access-token"
    }
}
