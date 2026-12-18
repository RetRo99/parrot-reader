package com.retro99.server.parrotcloud

import com.retro99.base.book.CloudBookIdentity
import com.retro99.base.book.DropboxChapterRef
import com.retro99.base.server.ServerType
import com.retro99.database.api.library.CopyFingerprintDatabase
import com.retro99.database.api.library.CopyFingerprintEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.saved.SavedItemsDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.DropboxLocalCopy
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.isBookKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Whether the book a sync row names is a Dropbox book, or the library twin made for one. This is the one place that says it
 * (`isDropbox(bookId)`): every push and pull path asks here (scrubber, saved items, reading places, app preferences).
 */
fun interface DropboxBookCheck {
    suspend fun isDropbox(bookId: String): Boolean

    /** A check for one sync pass: loads what it needs once, then answers every row of the pass from that. */
    suspend fun forPass(): DropboxBookCheck = this
}

/**
 * Rule 2 of [DropboxBookCheck] on its own: whether a library book is the twin made for a Dropbox copy: its placeholder
 * title, or its file matching a Dropbox copy's fingerprint ([DropboxTwinCheckImpl]).
 */
fun interface DropboxTwinCheck {
    suspend fun isTwin(libraryBookId: String): Boolean

    suspend fun forPass(): DropboxTwinCheck = this
}

/** True when a fingerprint of a copy on one of [dropboxServerIds] hashes the same as the library book's file. */
internal fun isLinkedToDropboxCopy(book: LibraryBookEntity, fingerprints: List<CopyFingerprintEntity>, dropboxServerIds: Set<String>): Boolean {
    val hash = book.sourceContentHash ?: return false
    return fingerprints.any { it.serverId in dropboxServerIds && it.hash == hash && it.algorithm == book.sourceContentHashAlgorithm }
}

/** The placeholder title (a twin nobody has renamed) or its file matching a Dropbox copy (a twin whose title was edited). */
@Single(binds = [DropboxTwinCheck::class])
class DropboxTwinCheckImpl(
    @Provided private val library: LibraryBooksDatabase,
    @Provided private val fingerprints: CopyFingerprintDatabase,
    @Provided private val registry: ServerRegistry,
) : DropboxTwinCheck {
    override suspend fun isTwin(libraryBookId: String): Boolean = forPass().isTwin(libraryBookId)

    /** Loads the Dropbox server ids and the fingerprints on first need, once for the pass. */
    override suspend fun forPass(): DropboxTwinCheck = object : DropboxTwinCheck {
        private var linked: Pair<Set<String>, List<CopyFingerprintEntity>>? = null

        override suspend fun isTwin(libraryBookId: String): Boolean {
            val book = library.getLibraryBookById(libraryBookId) ?: return false
            if (book.title == CloudBookIdentity.DROPBOX_TITLE) return true
            if (book.sourceContentHash == null) return false
            val (dropbox, prints) = linked ?: Pair(
                registry.getAllServers().filter { it.type == ServerType.Dropbox }.map { it.id }.toSet(),
                fingerprints.all(),
            ).also { linked = it }
            return dropbox.isNotEmpty() && isLinkedToDropboxCopy(book, prints, dropbox)
        }
    }
}

@Single(binds = [DropboxBookCheck::class])
class DatabaseDropboxBookCheck(
    @Provided private val books: BooksDatabase,
    private val twins: DropboxTwinCheck,
) : DropboxBookCheck {
    override suspend fun isDropbox(bookId: String): Boolean {
        val row = books.getBookByUuid(bookId)
        return isDropboxBook(bookId, row?.serverType, row != null) || twins.isTwin(bookId)
    }

    override suspend fun forPass(): DropboxBookCheck = DatabaseDropboxBookCheck(books, twins.forPass())
}

/**
 * Rules 1 and 3 (rule 2 is [DropboxTwinCheck]). Rule 1: a server book row of type dropbox. Rule 3: an id of the 32 hex
 * characters a Dropbox book id has, when its row is gone or has no server type (a legacy cached row). No other source makes
 * such a book id: Storyteller ids are dashed uuids, Audiobookshelf `li_...`, library ids dashed uuids; a KOReader document id
 * (an MD5, also 32 hex) is only ever a remote id mapped to a library book, never a saved item's or session's book id; the 32
 * hex in DropboxPreparedLayout names a cache folder.
 */
internal fun isDropboxBook(bookId: String, serverType: String?, rowExists: Boolean): Boolean =
    serverType == "dropbox" || (bookId.isBookKey() && (!rowExists || serverType == null))

/**
 * The one place a Dropbox book's title and author are taken off what is pushed to Parrot Cloud (QA-BUG-0561): saved items
 * (highlights, notes, bookmarks, words) and reading sessions name their book in `book_title` and `book_author`. A saved item
 * also carries `chapter_title` (the reader falls back to the position's locator title when the Contents name nothing, which
 * this code cannot tell apart, and a read-aloud book's chapter text can name its files) and `audio_href` (an audio file's path
 * in the book), so a Dropbox book's go too. Its `href`, the chapter file's path, goes as the chapter's place in the reading
 * order of this phone's copy ([DropboxChapterRef]; a reference already there as it is, [DropboxChapterRef.UNKNOWN] when this
 * phone cannot place it or recover a previously mapped saved-item chapter). It works on the finished payload, so an entry
 * queued by an older build leaves clean too. The device
 * keeps the real values. One lookup per book id in a pass.
 */
@Single
class DropboxBookScrubber(
    private val dropbox: DropboxBookCheck,
    @Provided private val copies: DropboxLocalCopy,
    @Provided private val savedItems: SavedItemsDatabase,
) {
    suspend fun scrub(entries: List<SyncOutboxEntry>): List<SyncOutboxEntry> {
        val dropbox = dropbox.forPass()
        val known = HashMap<String, Boolean>()
        val orders = HashMap<String, List<String>?>()
        return entries.map { entry ->
            scrubOne(entry, { id -> known.getOrPut(id) { dropbox.isDropbox(id) } }) { id ->
                if (id !in orders) orders[id] = copies.readingOrder(id)
                orders[id]
            }
        }
    }

    private suspend fun scrubOne(
        entry: SyncOutboxEntry,
        isDropbox: suspend (String) -> Boolean,
        readingOrder: suspend (String) -> List<String>?,
    ): SyncOutboxEntry {
        val bookId = when (entry.entityType) {
            SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM -> "book_key"
            SyncOutboxEntry.ENTITY_TYPE_READING_SESSION -> "book_uuid"
            else -> return entry
        }
        val payload = runCatching { Json.parseToJsonElement(entry.payload) as? JsonObject }.getOrNull() ?: return entry
        val bookKey = (payload[bookId] as? JsonPrimitive)?.contentOrNull ?: return entry
        val id = bookKey.substringAfter(':')
        if (!isDropbox(id)) return entry
        val clean = payload.toMutableMap().apply {
            if (containsKey("book_title")) put("book_title", JsonPrimitive(CloudBookIdentity.DROPBOX_TITLE))
            for (key in listOf("book_author", "chapter_title", "audio_href")) if (containsKey(key)) put(key, JsonNull)
            (get("href") as? JsonPrimitive)?.contentOrNull?.let { href ->
                val ref = if (DropboxChapterRef.isRef(href)) href else {
                    val order = readingOrder(id)
                    val current = order?.let { DropboxChapterRef.of(href, it) }?.takeIf(DropboxChapterRef::isKnown)
                    if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM && entry.operation == SyncOutboxEntry.OPERATION_UPSERT) {
                        if (order != null) savedItems.rememberDropboxChapterRef(entry.entityId, bookKey, href, current)
                        if (order == null) savedItems.getDropboxChapterRef(entry.entityId, bookKey, href)
                            ?.takeIf(DropboxChapterRef::isKnown) else current
                    } else current
                }
                put("href", JsonPrimitive(ref ?: DropboxChapterRef.UNKNOWN))
            }
        }
        return entry.copy(payload = JsonObject(clean).toString())
    }
}
