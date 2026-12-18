package com.retro99.server.parrotcloud

import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.saved.SavedItemEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * QA-BUG-0561: what Parrot Cloud receives for a Dropbox book never holds its title or author. A saved item and a reading
 * session are pushed as the sync adapter sends them: built, then scrubbed.
 */
class DropboxTitlesNeverLeaveTest {
    private val dropboxId = "0123456789abcdef0123456789abcdef"
    private val storytellerId = "7c1e3a52-9b0d-4f6a-8e21-0d5b6c7a8f90"
    private val isDropbox = DropboxBookCheck { id -> id == dropboxId }
    private val copy = FakeDropboxCopy(orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml")))
    private val scrubber = DropboxBookScrubber(isDropbox, copy, InMemorySavedItems())

    private fun savedItem(
        bookId: String,
        id: String = "11111111-1111-4111-8111-111111111111",
        chapterTitle: String? = null,
        audioHref: String? = null,
        audioMs: Long? = null,
    ): SavedItemEntity =
        ParrotCloudSavedItemPayload(
            itemId = id, bookKey = "storyteller:$bookId", bookTitle = "Emma", bookAuthor = "Jane Austen", type = "highlight",
            href = "OEBPS/ch05.xhtml", textQuote = "It is a truth", note = "my note", updatedAt = "2026-10-05T10:00:00Z",
            chapterTitle = chapterTitle, audioHref = audioHref, audioMs = audioMs,
        ).toEntity(localBookUuid = bookId)

    private suspend fun pushedSavedItem(item: SavedItemEntity): SyncOutboxEntry {
        val items = InMemorySavedItems().also { it.put(item) }
        val sync = ParrotCloudSavedItemSync(items, DeletingOutbox(), isDropbox, NoDropboxCopy)
        val queued = SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, item.id, SyncOutboxEntry.OPERATION_UPSERT, """{"item_id":"${item.id}"}""")
        return scrubber.scrub(sync.preparePush(listOf(queued))).single()
    }

    private suspend fun pushedSession(bookUuid: String): SyncOutboxEntry {
        val outbox = RecordingSyncOutboxDatabase()
        val session = TestReadingSession(1L, bookUuid, "Emma", "ebook", 1_000L, 2_000L, 1_000L)
        ParrotCloudReadingSessionSyncService(RecordingReadingSessionDatabase(listOf(session)), outbox, InMemorySyncCheckpointDatabase())
            .enqueueNewSessions("account-1")
        return scrubber.scrub(outbox.enqueued).single()
    }

    @Test
    fun `a Dropbox book's highlight is pushed with the placeholder title and no author`() = runTest {
        val payload = Json.parseToJsonElement(pushedSavedItem(savedItem(dropboxId)).payload).jsonObject

        assertEquals("Dropbox book", payload.getValue("book_title").jsonPrimitive.content)
        assertEquals(JsonNull, payload.getValue("book_author"))
        // The highlight itself still syncs (owner, 2026-11-15).
        assertEquals("It is a truth", payload.getValue("text_quote").jsonPrimitive.content)
        assertEquals("my note", payload.getValue("note").jsonPrimitive.content)
    }

    @Test
    fun `a Storyteller book's highlight keeps its real title and author`() = runTest {
        val payload = Json.parseToJsonElement(pushedSavedItem(savedItem(storytellerId)).payload).jsonObject

        assertEquals("Emma", payload.getValue("book_title").jsonPrimitive.content)
        assertEquals("Jane Austen", payload.getValue("book_author").jsonPrimitive.content)
    }

    @Test
    fun `a Dropbox book's reading session is pushed with the placeholder title`() = runTest {
        val payload = Json.parseToJsonElement(pushedSession(dropboxId).payload).jsonObject

        assertEquals("Dropbox book", payload.getValue("book_title").jsonPrimitive.content)
        assertEquals(dropboxId, payload.getValue("book_uuid").jsonPrimitive.content)
        assertEquals("1000", payload.getValue("duration_ms").jsonPrimitive.content)
    }

    @Test
    fun `a Storyteller book's reading session keeps its real title`() = runTest {
        val payload = Json.parseToJsonElement(pushedSession(storytellerId).payload).jsonObject

        assertEquals("Emma", payload.getValue("book_title").jsonPrimitive.content)
    }

    @Test
    fun `a session queued before the fix leaves with the placeholder too`() = runTest {
        val old = SyncOutboxEntry.new(
            SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, "rs1|x", SyncOutboxEntry.OPERATION_UPSERT,
            """{"session_id":"rs1|x","book_uuid":"$dropboxId","book_title":"Emma","book_type":"ebook","start_time":1,"end_time":2,"duration_ms":1}""",
        )

        val sent = scrubber.scrub(listOf(old)).single()

        assertEquals("Dropbox book", Json.parseToJsonElement(sent.payload).jsonObject.getValue("book_title").jsonPrimitive.content)
        assertEquals(old.mutationId, sent.mutationId)
    }

    @Test
    fun `entries of other kinds and unreadable payloads pass through untouched`() = runTest {
        val position = SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, dropboxId, SyncOutboxEntry.OPERATION_UPSERT, """{"book_key":"$dropboxId"}""")
        val broken = SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "x", SyncOutboxEntry.OPERATION_UPSERT, "not json")

        assertEquals(listOf(position, broken), scrubber.scrub(listOf(position, broken)))
    }

    @Test
    fun `the check knows a Dropbox book row and a book whose row is gone`() {
        assertTrue(isDropboxBook(dropboxId, serverType = "dropbox", rowExists = true))
        assertTrue(isDropboxBook(dropboxId, serverType = null, rowExists = false))
        assertFalse(isDropboxBook(storytellerId, serverType = "storyteller", rowExists = true))
        assertFalse(isDropboxBook(dropboxId, serverType = "storyteller", rowExists = true))
        assertFalse(isDropboxBook("library-id", serverType = null, rowExists = false))
    }

    @Test
    fun `a legacy row with no server type and a 32 hex id is a Dropbox book`() {
        assertTrue(isDropboxBook(dropboxId, serverType = null, rowExists = true))
        assertFalse(isDropboxBook(storytellerId, serverType = null, rowExists = true))
    }

    @Test
    fun `the scrubber takes one check for a whole pass`() = runTest {
        var passes = 0
        val counting = object : DropboxBookCheck {
            override suspend fun isDropbox(bookId: String) = bookId == dropboxId
            override suspend fun forPass(): DropboxBookCheck { passes++; return this }
        }
        val entries = List(3) { pushedSavedItem(savedItem(dropboxId, id = "11111111-1111-4111-8111-11111111111$it")) }

        DropboxBookScrubber(counting, copy, InMemorySavedItems()).scrub(entries)

        assertEquals(1, passes)
    }

    @Test
    fun `a Dropbox book's saved item leaves with no chapter title and no audio file name`() = runTest {
        val item = savedItem(dropboxId, chapterTitle = "Chapter 5 - Emma", audioHref = "audio/emma_05.mp3", audioMs = 5L)
        val payload = Json.parseToJsonElement(pushedSavedItem(item).payload).jsonObject

        assertEquals(JsonNull, payload.getValue("chapter_title"))
        assertEquals(JsonNull, payload.getValue("audio_href"))
        assertEquals("5", payload.getValue("audio_ms").jsonPrimitive.content)
    }

    @Test
    fun `a Storyteller book's saved item keeps its chapter title and audio file`() = runTest {
        val item = savedItem(storytellerId, chapterTitle = "Chapter 5", audioHref = "audio/05.mp3")
        val payload = Json.parseToJsonElement(pushedSavedItem(item).payload).jsonObject

        assertEquals("Chapter 5", payload.getValue("chapter_title").jsonPrimitive.content)
        assertEquals("audio/05.mp3", payload.getValue("audio_href").jsonPrimitive.content)
    }

    @Test
    fun `the scrubber asks once per book in one pass`() = runTest {
        var asked = 0
        val counting = DropboxBookScrubber({ id -> asked++; id == dropboxId }, copy, InMemorySavedItems())
        val entries = List(3) { pushedSavedItem(savedItem(dropboxId, id = "11111111-1111-4111-8111-11111111111$it")) } +
            pushedSavedItem(savedItem(storytellerId))

        counting.scrub(entries + entries)

        assertEquals(2, asked)
    }

    @Test
    fun `a Dropbox book's saved item names its chapter by its place in the reading order`() = runTest {
        val payload = Json.parseToJsonElement(pushedSavedItem(savedItem(dropboxId)).payload).jsonObject

        assertEquals("ch:1/2", payload.getValue("href").jsonPrimitive.content)
        listOf("ch05", "OEBPS", "xhtml").forEach { assertFalse(it in payload.toString(), "$it must not be sent") }
    }

    @Test
    fun `a Dropbox saved item whose chapter this phone cannot place goes with the unknown reference`() = runTest {
        val gone = DropboxBookScrubber(isDropbox, NoDropboxCopy, InMemorySavedItems())
        val queued = pushedSavedItem(savedItem(dropboxId)).let { gone.scrub(listOf(it)).single() }

        assertTrue(Json.parseToJsonElement(queued.payload).jsonObject.getValue("href").jsonPrimitive.content.startsWith("ch:"))
    }

    @Test
    fun `a Storyteller book's saved item keeps its chapter path`() = runTest {
        val payload = Json.parseToJsonElement(pushedSavedItem(savedItem(storytellerId)).payload).jsonObject

        assertEquals("OEBPS/ch05.xhtml", payload.getValue("href").jsonPrimitive.content)
    }
}
