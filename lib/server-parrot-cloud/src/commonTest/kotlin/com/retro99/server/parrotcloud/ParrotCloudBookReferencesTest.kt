package com.retro99.server.parrotcloud

import com.retro99.database.api.pen.PenStrokeOutbox
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.data.PayloadBookReferences
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Where each kind keeps the library book it names (docs/sync-book-dependency-plan.md), and the closing push's hold rule. */
class ParrotCloudBookReferencesTest {
    private val items = InMemorySavedItems()
    private val savedItems = ParrotCloudSavedItemSync(items, DeletingOutbox(), NO_DROPBOX, NoDropboxCopy)
    private val strokes = InMemoryPenStrokes()
    private val pen = ParrotCloudPenStrokeSync(strokes, PenOutbox())

    private fun entry(
        type: String,
        id: String,
        operation: String = SyncOutboxEntry.OPERATION_UPSERT,
        payload: String = "{}",
        state: String = SyncOutboxEntry.STATE_PENDING,
        attempts: Int = 0,
        lastError: String? = null,
    ) = SyncOutboxEntry(
        "m-$type-$id-$operation", "me", type, id, operation, payload, null, "2026-11-18T00:00:00Z", attempts, null, lastError, state = state,
    )

    private fun item(id: String, bookKey: String, deletedAt: String? = null) = Json { ignoreUnknownKeys = true }.decodeFromString(
        ParrotCloudSavedItemPayload.serializer(),
        """{"item_id":"$id","book_key":"$bookKey","type":"bookmark","href":"c1.xhtml","created_at":"2026-11-18T10:00:00+00:00",""" +
            """"updated_at":"2026-11-18T10:00:00Z","deleted_at":${deletedAt?.let { "\"$it\"" } ?: "null"},"remote_revision":1}""",
    ).toEntity(localBookUuid = null)

    @Test
    fun `a bookmark upload names the library book in its row`() = runTest {
        items.put(item("i1", "library:book-a"))

        assertEquals("book-a", savedItems.libraryBookOf(entry(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "i1", payload = """{"item_id":"i1"}""")))
    }

    @Test
    fun `a bookmark delete and an item of another source name no library book`() = runTest {
        items.put(item("i1", "library:book-a"))
        items.put(item("i2", "storyteller:book-b"))
        items.put(item("i3", "library:book-c", deletedAt = "2026-11-18T11:00:00Z"))

        assertNull(savedItems.libraryBookOf(entry(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "i1", SyncOutboxEntry.OPERATION_DELETE)))
        assertNull(savedItems.libraryBookOf(entry(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "i2")))
        assertNull(savedItems.libraryBookOf(entry(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "i3")), "a deleted item goes as a delete")
        assertNull(savedItems.libraryBookOf(entry(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "gone")))
    }

    @Test
    fun `a pen upload names the book of its stroke and an erase names none`() = runTest {
        strokes.preload("s1")

        assertEquals(PEN_BOOK, pen.libraryBookOf(entry(SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, "s1", payload = PenStrokeOutbox.upsertPayload("s1"))))
        val erase = entry(
            SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, "s1", SyncOutboxEntry.OPERATION_DELETE,
            payload = PenStrokeOutbox.deletePayload("s1", PEN_BOOK),
        )
        assertNull(pen.libraryBookOf(erase), "the book key in an erase's payload is not a dependency")
        assertNull(pen.libraryBookOf(entry(SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, "no-row")))
    }

    @Test
    fun `a reading place names its book by library_book_id and a Dropbox place names none`() = runTest {
        val cloud = entry(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, "local-id", payload = """{"library_book_id":"book-a","position":{}}""")
        val local = entry(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, "book-b", payload = """{"bookUuid":"book-b","position":{}}""")
        val dropbox = entry(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, "dropbox:x", payload = """{"book_key":"dropbox:x","position":{}}""")
        val broken = entry(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, "book-c", payload = "not json")

        assertEquals("book-a", PayloadBookReferences.libraryBookOf(cloud))
        assertEquals("book-b", PayloadBookReferences.libraryBookOf(local))
        assertNull(PayloadBookReferences.libraryBookOf(dropbox))
        assertNull(PayloadBookReferences.libraryBookOf(broken))
    }

    @Test
    fun `the closing push leaves a place out only while its book can still go`() {
        fun book(state: String = SyncOutboxEntry.STATE_PENDING, attempts: Int = 0) =
            entry(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, BOOK, payload = """{"library_book_id":"$BOOK"}""", state = state, attempts = attempts)
        val place = entry(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK, payload = """{"library_book_id":"$BOOK","position":{}}""")

        assertEquals(emptyList(), listOf(book(), place).progressReadyToSendAlone(), "a queued book holds its place")
        assertEquals(emptyList(), listOf(book(attempts = 4), place).progressReadyToSendAlone())
        assertEquals(emptyList(), listOf(book(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED), place).progressReadyToSendAlone(), "a refused book is reopened by the next pass: it still holds its place")
        assertEquals(emptyList(), listOf(book(attempts = 5), place).progressReadyToSendAlone(), "a book that keeps failing holds its place as long as it is queued")
    }

    @Test
    fun `the closing push leaves out a place the server already refused for a missing book`() {
        val refused = entry(
            SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK, payload = """{"library_book_id":"$BOOK","position":{}}""",
            attempts = 1, lastError = "library_book_not_found",
        )

        assertEquals(emptyList(), listOf(refused).progressReadyToSendAlone(), "it needs a new id, which a pass gives it")
    }

    private companion object {
        const val PEN_BOOK = "book-1"
        const val BOOK = "11111111-1111-4111-8111-111111111111"
    }
}
