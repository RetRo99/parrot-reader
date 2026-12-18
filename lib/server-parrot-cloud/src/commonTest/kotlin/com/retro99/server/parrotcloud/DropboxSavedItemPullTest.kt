package com.retro99.server.parrotcloud

import com.retro99.base.book.CloudBookIdentity
import com.retro99.database.api.saved.SavedItemEntity
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * QA-BUG-0561, the other way: a Dropbox book's saved item comes back from Parrot Cloud with the placeholder title and no author,
 * chapter title or audio file. What this phone has for them stays; every other field follows the pull.
 */
class DropboxSavedItemPullTest {
    private val dropboxId = "0123456789abcdef0123456789abcdef"
    private val storytellerId = "7c1e3a52-9b0d-4f6a-8e21-0d5b6c7a8f90"
    private val isDropbox = DropboxBookCheck { id -> id == dropboxId }
    private val itemId = "11111111-1111-4111-8111-111111111111"

    private fun payload(
        bookId: String = dropboxId,
        title: String? = "Emma",
        author: String? = "Jane Austen",
        chapterTitle: String? = "Chapter 5 - Emma",
        audioHref: String? = "audio/emma_05.mp3",
        note: String = "my note",
        updatedAt: String = "2026-10-05T10:00:00Z",
    ) = ParrotCloudSavedItemPayload(
        itemId = itemId, bookKey = "storyteller:$bookId", bookTitle = title, bookAuthor = author, type = "highlight",
        href = "OEBPS/ch05.xhtml", textQuote = "It is a truth", note = note, updatedAt = updatedAt,
        chapterTitle = chapterTitle, audioHref = audioHref, audioMs = 5L,
    )

    /** As Parrot Cloud holds a Dropbox book's item since round 1 and 2 (DropboxBookScrubber). */
    private fun scrubbed(note: String = "edited on the other phone") = payload(
        title = CloudBookIdentity.DROPBOX_TITLE, author = null, chapterTitle = null, audioHref = null, note = note,
        updatedAt = "2026-10-06T10:00:00Z",
    )

    private suspend fun pulled(
        local: SavedItemEntity?,
        remote: ParrotCloudSavedItemPayload,
        copy: FakeDropboxCopy = FakeDropboxCopy(),
    ): SavedItemEntity {
        val items = InMemorySavedItems().also { store -> local?.let(store::put) }
        ParrotCloudSavedItemSync(items, DeletingOutbox(), isDropbox, copy).applyRemote(Json.parseToJsonElement(Json.encodeToString(remote)))
        return items.rows.getValue(itemId)
    }

    @Test
    fun `a pulled Dropbox highlight keeps this phone's title author chapter title and audio file`() = runTest {
        val stored = pulled(local = payload().toEntity(dropboxId), remote = scrubbed())

        assertEquals("Emma", stored.bookTitle)
        assertEquals("Jane Austen", stored.bookAuthor)
        assertEquals("Chapter 5 - Emma", stored.chapterTitle)
        assertEquals("audio/emma_05.mp3", stored.audioHref)
        // What was not taken off follows the pull.
        assertEquals("edited on the other phone", stored.note)
        assertEquals("2026-10-06T10:00:00Z", stored.updatedAt)
    }

    @Test
    fun `a Dropbox highlight that came back through a refused write keeps them too`() = runTest {
        val items = InMemorySavedItems().also { it.put(payload().toEntity(dropboxId)) }
        val sync = ParrotCloudSavedItemSync(items, DeletingOutbox(), isDropbox, FakeDropboxCopy())

        sync.onConflict(com.retro99.sync.domain.SyncMutationResponse(mutationId = "m", status = "conflict", revision = 4L, payload = Json.encodeToString(scrubbed()), reason = null))

        assertEquals("Emma", items.rows.getValue(itemId).bookTitle)
        assertEquals("Chapter 5 - Emma", items.rows.getValue(itemId).chapterTitle)
    }

    @Test
    fun `a new phone fills them from its own copy of the book`() = runTest {
        val copy = FakeDropboxCopy(
            orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml")),
            titles = mapOf("OEBPS/ch05.xhtml" to "Chapter Five"),
            books = mapOf(dropboxId to ("Emma" to "Jane Austen")),
        )

        val stored = pulled(local = null, remote = scrubbed(), copy = copy)

        assertEquals("Emma", stored.bookTitle)
        assertEquals("Jane Austen", stored.bookAuthor)
        assertEquals("Chapter Five", stored.chapterTitle)
    }

    @Test
    fun `a new phone without the book shows the placeholder`() = runTest {
        val stored = pulled(local = null, remote = scrubbed())

        assertEquals(CloudBookIdentity.DROPBOX_TITLE, stored.bookTitle)
        assertNull(stored.bookAuthor)
        assertNull(stored.chapterTitle)
    }

    @Test
    fun `another book's pull still replaces every field`() = runTest {
        val remote = payload(bookId = storytellerId, title = "Persuasion", author = null, chapterTitle = null, audioHref = null,
            updatedAt = "2026-10-06T10:00:00Z")

        val stored = pulled(local = payload(bookId = storytellerId).toEntity(storytellerId), remote = remote)

        assertEquals("Persuasion", stored.bookTitle)
        assertNull(stored.bookAuthor)
        assertNull(stored.chapterTitle)
        assertNull(stored.audioHref)
    }

    @Test
    fun `a pulled Dropbox highlight keeps this phone's chapter file`() = runTest {
        val local = payload().copy(href = "OEBPS/ch05.xhtml#p3").toEntity(dropboxId)

        assertEquals("OEBPS/ch05.xhtml#p3", pulled(local = local, remote = scrubbed().copy(href = "ch:1/2")).href)
    }

    @Test
    fun `a blank local chapter file does not win over the pulled reference`() = runTest {
        val copy = FakeDropboxCopy(orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml")))
        val local = payload().copy(href = "").toEntity(dropboxId)

        assertEquals("OEBPS/ch05.xhtml", pulled(local = local, remote = scrubbed().copy(href = "ch:1/2"), copy = copy).href)
    }

    @Test
    fun `a new phone with the book stores a pulled Dropbox highlight in its chapter file`() = runTest {
        val copy = FakeDropboxCopy(
            orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml")),
            titles = mapOf("OEBPS/ch05.xhtml" to "Chapter Five"),
        )

        val stored = pulled(local = null, remote = scrubbed().copy(href = "ch:1/2"), copy = copy)

        assertEquals("OEBPS/ch05.xhtml", stored.href)
        assertEquals("Chapter Five", stored.chapterTitle)
        // Without the book the reference is kept; the reader resolves it when the book opens.
        assertEquals("ch:1/2", pulled(local = null, remote = scrubbed().copy(href = "ch:1/2")).href)
    }

    @Test
    fun `an incompatible incoming ordinal keeps the readable local chapter and its fragment`() = runTest {
        val local = payload().copy(href = "OEBPS/ch05.xhtml#p3").toEntity(dropboxId)
        val copy = FakeDropboxCopy(orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml")))

        val stored = pulled(local = local, remote = scrubbed().copy(href = "ch:1/3"), copy = copy)

        assertEquals(local.href, stored.href)
        assertEquals(local.chapterTitle, stored.chapterTitle)
        assertEquals(local.audioHref, stored.audioHref)
        assertEquals("edited on the other phone", stored.note)
    }

    @Test
    fun `the readable copy verifies the current ordinal when an incoming edit repeats the old one`() = runTest {
        val local = payload().copy(href = "OEBPS/ch05.xhtml#p3").toEntity(dropboxId)
        val copy = FakeDropboxCopy(orders = mapOf(dropboxId to listOf("OEBPS/ch05.xhtml", "OEBPS/cover.xhtml")))
        val items = InMemorySavedItems().also { it.put(local) }
        items.rememberDropboxChapterRef(local.id, local.bookKey, local.href, "ch:1/2")
        val sync = ParrotCloudSavedItemSync(items, DeletingOutbox(), isDropbox, copy)

        sync.applyRemote(Json.parseToJsonElement(Json.encodeToString(scrubbed().copy(href = "ch:1/2"))))

        assertEquals(local.href, items.rows.getValue(itemId).href)
        assertEquals("ch:0/2", items.getDropboxChapterRef(local.id, local.bookKey, local.href))
    }

    @Test
    fun `a readable replacement without the old chapter clears its private ordinal on pull`() = runTest {
        val local = payload().copy(href = "OEBPS/ch05.xhtml#p3").toEntity(dropboxId)
        val copy = FakeDropboxCopy(orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/replacement.xhtml")))
        val items = InMemorySavedItems().also { it.put(local) }
        items.rememberDropboxChapterRef(local.id, local.bookKey, local.href, "ch:1/2")
        val sync = ParrotCloudSavedItemSync(items, DeletingOutbox(), isDropbox, copy)

        sync.applyRemote(Json.parseToJsonElement(Json.encodeToString(scrubbed().copy(href = "ch:1/2"))))

        assertEquals(local.href, items.rows.getValue(itemId).href)
        assertNull(items.getDropboxChapterRef(local.id, local.bookKey, local.href))
    }

    @Test
    fun `a note pull for the same book keeps its established local chapter`() = runTest {
        val copy = FakeDropboxCopy(
            orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml")),
            titles = mapOf("OEBPS/cover.xhtml" to "Cover"),
        )
        val local = payload().copy(href = "OEBPS/ch05.xhtml#p3").toEntity(dropboxId)

        val stored = pulled(local = local, remote = scrubbed().copy(href = "ch:0/2"), copy = copy)

        assertEquals(local.href, stored.href)
        assertEquals(local.chapterTitle, stored.chapterTitle)
        assertEquals(local.audioHref, stored.audioHref)
        assertEquals("edited on the other phone", stored.note)
    }

    @Test
    fun `a pull for a different Dropbox book cannot borrow an older item's chapter`() = runTest {
        val oldLocal = payload(bookId = storytellerId).toEntity(storytellerId)

        val stored = pulled(local = oldLocal, remote = scrubbed().copy(href = "ch:1/2"))

        assertEquals("ch:1/2", stored.href)
        assertEquals(CloudBookIdentity.DROPBOX_TITLE, stored.bookTitle)
        assertNull(stored.chapterTitle)
        assertNull(stored.audioHref)
    }

    @Test
    fun `a deferred local chapter survives a conflicting note pull with no book file`() = runTest {
        val local = payload().copy(href = "ch:0/2").toEntity(dropboxId)
        val remote = scrubbed().copy(href = "ch:0/3")

        val stored = pulled(local = local, remote = remote)

        assertEquals("ch:0/2", stored.href)
        assertEquals(remote.note, stored.note)
    }

    @Test
    fun `an unknown incoming chapter preserves the known deferred chapter without a compatible copy`() = runTest {
        val local = payload().copy(href = "ch:0/2").toEntity(dropboxId)
        val remote = scrubbed().copy(href = "ch:none")
        val incompatible = FakeDropboxCopy(
            orders = mapOf(dropboxId to listOf("OEBPS/1.xhtml", "OEBPS/2.xhtml", "OEBPS/3.xhtml", "OEBPS/4.xhtml")),
        )

        assertEquals("ch:0/2", pulled(local = local, remote = remote).href)
        assertEquals("ch:0/2", pulled(local = local, remote = remote, copy = incompatible).href)
    }

    @Test
    fun `an unknown local chapter cannot hide the known incoming chapter when there is no book file`() = runTest {
        val local = payload().copy(href = "ch:none").toEntity(dropboxId)

        val stored = pulled(local = local, remote = scrubbed().copy(href = "ch:0/3"))

        assertEquals("ch:0/3", stored.href)
    }

    @Test
    fun `a readable book favors its compatible deferred local chapter before the incoming chapter`() = runTest {
        val copy = FakeDropboxCopy(orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml")))
        val remote = scrubbed().copy(href = "ch:0/2")
        val compatible = payload().copy(href = "ch:1/2").toEntity(dropboxId)
        val incompatible = payload().copy(href = "ch:1/3").toEntity(dropboxId)

        assertEquals(
            "OEBPS/ch05.xhtml" to "OEBPS/cover.xhtml",
            pulled(local = compatible, remote = remote, copy = copy).href to
                pulled(local = incompatible, remote = remote, copy = copy).href,
        )
    }

    @Test
    fun `an unknown incoming chapter still verifies the native chapter against a readable replacement`() = runTest {
        val local = payload().copy(href = "OEBPS/ch05.xhtml#p3").toEntity(dropboxId)
        val copy = FakeDropboxCopy(orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/replacement.xhtml")))
        val items = InMemorySavedItems().also { it.put(local) }
        items.rememberDropboxChapterRef(local.id, local.bookKey, local.href, "ch:1/2")
        val sync = ParrotCloudSavedItemSync(items, DeletingOutbox(), isDropbox, copy)

        sync.applyRemote(Json.parseToJsonElement(Json.encodeToString(scrubbed().copy(href = "ch:none"))))

        assertEquals(local.href, items.rows.getValue(itemId).href)
        assertNull(items.getDropboxChapterRef(local.id, local.bookKey, local.href))
        assertEquals(1, copy.reads)
    }

    @Test
    fun `a pull pass reads a Dropbox book's reading order once for all its items`() = runTest {
        val copy = FakeDropboxCopy(orders = mapOf(dropboxId to listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml")))
        val items = InMemorySavedItems()
        val sync = ParrotCloudSavedItemSync(items, DeletingOutbox(), isDropbox, copy)
        val orders = HashMap<String, List<String>?>()

        for (id in listOf(itemId, "22222222-2222-4222-8222-222222222222", "33333333-3333-4333-8333-333333333333")) {
            sync.applyRemote(Json.parseToJsonElement(Json.encodeToString(scrubbed().copy(itemId = id, href = "ch:1/2"))), orders)
        }

        assertEquals(1, copy.reads)
        assertEquals("OEBPS/ch05.xhtml", items.rows.getValue(itemId).href)
    }
}
