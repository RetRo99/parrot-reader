package com.retro99.server.parrotcloud

import com.retro99.base.book.DropboxChapterRef
import com.retro99.base.book.DropboxElementRef
import com.retro99.base.text.sameChapterHref
import com.retro99.database.api.books.PositionDatabase
import com.retro99.server.api.DropboxLocalCopy
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.DropboxReadingPositionMutation
import com.retro99.server.api.isBookKey
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.RemoteProgressSnapshot
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * What Parrot Cloud stores and sends back for the place of a Dropbox book (entity type
 * `dropbox_reading_position`): the book key, the place and the device, nothing else.
 */
@Serializable
internal data class ParrotCloudDropboxPositionPayload(
    @SerialName("book_key")
    val bookKey: String,
    val position: ParrotCloudDropboxPlace,
    @SerialName("source_device")
    val sourceDevice: ParrotCloudSourceDevice? = null,
)

/**
 * The place's fields that may leave the device for a Dropbox book: exactly these keys, written
 * under the names `ServerPosition` uses. Left out on purpose: the chapter title (text of the book),
 * and the book id, server id and library book id (per device or already in `book_key`). [locatorHref]
 * is never the chapter file's path (its name can hold words of the book) but a [DropboxChapterRef], made by
 * [DropboxPlaces.forPush]: anything else is left out here. A row an older build wrote holds the plain path and is still read.
 */
@Serializable
internal data class ParrotCloudDropboxPlace(
    val timestamp: Long? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val locatorHref: String? = null,
    val locatorType: String? = null,
    val locatorTarget: Int? = null,
    val cssSelector: String? = null,
    val audioTimestampMs: Long? = null,
    val chapterIndex: Int? = null,
    val progression: Double? = null,
    val totalChapters: Int? = null,
    val totalDurationMs: Long? = null,
    val totalProgression: Double? = null,
    val position: Int? = null,
    val bookTimeMs: Long? = null,
) {
    fun toSnapshot() = ProgressSnapshot(
        timestamp = timestamp,
        createdAt = createdAt,
        updatedAt = updatedAt,
        locator = ProgressLocator(
            href = locatorHref,
            type = locatorType,
            title = null,
            target = locatorTarget,
            cssSelector = cssSelector,
        ),
        audioTimestampMs = audioTimestampMs,
        chapterIndex = chapterIndex,
        progression = progression,
        totalChapters = totalChapters,
        totalDurationMs = totalDurationMs,
        totalProgression = totalProgression,
        position = position,
        bookTimeMs = bookTimeMs,
    )

    /**
     * What the server needs to accept the place: a non-empty href or a progression number. Without
     * one it refuses the place for good, so such a row is never sent.
     */
    fun hasPlace() = !locatorHref.isNullOrEmpty() || progression != null || totalProgression != null

    companion object {
        /** The server refuses a text value over this many characters. */
        private const val MAX_TEXT = 1024

        private fun String?.fitting() = this?.takeIf { it.length <= MAX_TEXT }

        fun from(snapshot: ProgressSnapshot) = ParrotCloudDropboxPlace(
            timestamp = snapshot.timestamp,
            createdAt = snapshot.createdAt.fitting(),
            updatedAt = snapshot.updatedAt.fitting(),
            locatorHref = snapshot.locator?.href?.takeIf(DropboxChapterRef::isRef),
            locatorType = snapshot.locator?.type.fitting(),
            locatorTarget = snapshot.locator?.target,
            cssSelector = placeOnlySelector(snapshot.locator?.cssSelector).fitting(),
            audioTimestampMs = snapshot.audioTimestampMs,
            chapterIndex = snapshot.chapterIndex,
            progression = snapshot.progression,
            totalChapters = snapshot.totalChapters,
            totalDurationMs = snapshot.totalDurationMs,
            totalProgression = snapshot.totalProgression,
            position = snapshot.position,
            bookTimeMs = snapshot.bookTimeMs,
        )
    }
}

/** This row's Dropbox payload, or null when it is a library book's (or unreadable). */
internal fun SyncOutboxEntry.dropboxMutationOrNull(json: Json): DropboxReadingPositionMutation? =
    try {
        json.decodeFromString<DropboxReadingPositionMutation>(payload)
    } catch (_: SerializationException) {
        null
    }

/** A Dropbox row as the engine's mutation: the book key is the book id and there is no library book. */
internal fun DropboxReadingPositionMutation.toProgressMutation(entry: SyncOutboxEntry) = ProgressMutation(
    mutationId = entry.mutationId,
    entityId = entry.entityId,
    remoteBookId = bookKey,
    libraryBookId = null,
    kind = ProgressKind.EBOOK,
    snapshot = position.toProgressSyncSnapshot(),
    baseVersion = entry.baseRevision?.toString(),
    observedAt = entry.createdAt,
    sourceDevice = sourceDevice?.let { ProgressSourceDevice(id = it.id, name = it.name) },
)

/** What goes on the wire for a Dropbox mutation. */
internal fun ProgressMutation.toDropboxPayload() = ParrotCloudDropboxPositionPayload(
    bookKey = remoteBookId,
    position = ParrotCloudDropboxPlace.from(snapshot),
    sourceDevice = sourceDevice?.let { ParrotCloudSourceDevice(id = it.id, name = it.name) },
)

internal fun ParrotCloudDropboxPositionPayload.toRemoteProgressSnapshot(revision: Long?) = RemoteProgressSnapshot(
    entityId = bookKey,
    remoteBookId = bookKey,
    libraryBookId = null,
    kind = ProgressKind.EBOOK,
    snapshot = position.toSnapshot(),
    version = revision?.toString(),
    observedAt = position.updatedAt ?: position.createdAt,
    marker = revision?.toString(),
    sourceDevice = sourceDevice?.let { ProgressSourceDevice(id = it.id, name = it.name) },
)

/** Whether a stored place is a Dropbox book's: no library book id and a book key for an id. */
internal fun com.retro99.database.api.books.PositionEntity.isDropboxPlace(): Boolean =
    libraryBookId == null && bookUuid.isBookKey()

/**
 * A CSS selector that finds its element by its place only (`body > :nth-child(3)`), or null. An id or class selector (`#emma-ch5`,
 * the reader's usual `#<element id>`) names the book's own markup, which can hold words of the book or its file names, so a
 * Dropbox book's place goes without it and the other phone opens it by its progression.
 */
internal fun placeOnlySelector(selector: String?): String? = selector?.takeIf { PLACE_ONLY.matches(it) }

private val PLACE_ONLY = Regex("^[a-z0-9 >+~*:()-]+$")

/**
 * A Dropbox book's reading place on its way to and from Parrot Cloud (QA-BUG-0561): its own (`dropbox_reading_position`, a book
 * key for an id) and its library twin's (`reading_position` of a library book [DropboxBookCheck] says is one). Out ([forPush]): the chapter becomes its
 * place in this copy's reading order ([DropboxChapterRef]), a reference already there goes out as it is, a chapter this phone
 * cannot place goes as [DropboxChapterRef.UNKNOWN]; no chapter title, and a CSS selector only when it names no id or class.
 * In ([onPull]): a reference becomes this copy's chapter file again, spelled as this phone's stored place spells it when that is
 * the same file (the echo of this phone's own write is then the same place as the stored one), with the chapter title this
 * phone has for it. So everything that reads a stored place (the reader, Android Auto, widgets, Continue reading, the conflict
 * prompt) sees a path. Without a copy on this phone the reference is kept; the reader resolves it when the book opens.
 */
@Single
class DropboxPlaces(
    @Provided private val positions: PositionDatabase,
    @Provided private val copies: DropboxLocalCopy,
    private val dropbox: DropboxBookCheck,
) {
    /** The id this phone keeps a Dropbox book's (or its twin's) place and copy under; null for any other book. */
    private suspend fun dropboxBookOf(libraryBookId: String?, remoteBookId: String): String? = when {
        libraryBookId == null -> remoteBookId.takeIf { it.isBookKey() }
        dropbox.isDropbox(libraryBookId) -> libraryBookId
        else -> null
    }

    /** The copy's reading order, read once per [orders] (one pass): opening a book's zip is the cost. */
    private suspend fun readingOrderOf(bookId: String, orders: MutableMap<String, List<String>?>): List<String>? =
        if (bookId in orders) orders[bookId] else copies.readingOrder(bookId).also { orders[bookId] = it }

    suspend fun forPush(
        mutations: List<ProgressMutation>,
        orders: MutableMap<String, List<String>?> = HashMap(),
    ): List<ProgressMutation> {
        val chapterElementIds = HashMap<Pair<String, String>, List<String>?>()
        return mutations.map { mutation ->
            val locator = mutation.snapshot.locator ?: return@map mutation
            val bookId = dropboxBookOf(mutation.libraryBookId, mutation.remoteBookId) ?: return@map mutation
            val href = locator.href?.takeIf { it.isNotEmpty() }?.let { href ->
                if (DropboxChapterRef.isRef(href)) href
                else DropboxChapterRef.of(href, readingOrderOf(bookId, orders).orEmpty()) ?: DropboxChapterRef.UNKNOWN
            }
            // An id selector goes as the element's index among the chapter's ids (QA-BUG-0683), never as the id.
            val selector = placeOnlySelector(locator.cssSelector) ?: locator.cssSelector?.let { raw ->
                val file = locator.href?.let { h -> readingOrderOf(bookId, orders)?.let { DropboxChapterRef.fileOf(h, it) } }
                file?.let { chapterFile ->
                    val chapter = bookId to chapterFile
                    val ids = if (chapter in chapterElementIds) chapterElementIds[chapter]
                    else copies.elementIds(bookId, chapterFile).also { chapterElementIds[chapter] = it }
                    ids?.let { DropboxElementRef.of(raw, it) }
                }
            }
            mutation.copy(
                snapshot = mutation.snapshot.copy(
                    locator = locator.copy(href = href, title = null, cssSelector = selector),
                ),
            )
        }
    }

    suspend fun onPull(remote: RemoteProgressSnapshot, orders: MutableMap<String, List<String>?> = HashMap()): RemoteProgressSnapshot {
        val locator = remote.snapshot.locator ?: return remote
        val ref = locator.href?.takeIf(DropboxChapterRef::isRef) ?: return remote
        val bookId = dropboxBookOf(remote.libraryBookId, remote.remoteBookId) ?: return remote
        val stored = positions.getPositionByBookUuid(bookId)
        // An element reference no id of this copy answers to is no selector: the reader would hand it to the page as one.
        val unresolved = remote.copy(snapshot = remote.snapshot.copy(locator = locator.copy(cssSelector = locator.cssSelector.takeUnless(DropboxElementRef::isRef))))
        val file = readingOrderOf(bookId, orders)?.let { order -> DropboxChapterRef.resolve(ref, order) }
            ?: return unresolved
        val own = stored?.locatorHref?.takeIf { sameChapterHref(it, file) }
        val title = if (own != null) stored.locatorTitle else copies.chapterTitle(bookId, file)
        val selector = locator.cssSelector?.takeIf(DropboxElementRef::isRef)
            ?.let { elementRef -> copies.elementIds(bookId, file)?.let { ids -> DropboxElementRef.resolve(elementRef, ids) } }
            ?: locator.cssSelector.takeUnless(DropboxElementRef::isRef)
        return remote.copy(snapshot = remote.snapshot.copy(locator = locator.copy(href = own ?: file, title = title, cssSelector = selector)))
    }

    /** A refused write's answer holds the server's place: stored like a pulled one. */
    suspend fun onPull(result: ProgressPushResult, orders: MutableMap<String, List<String>?> = HashMap()): ProgressPushResult =
        if (result is ProgressPushResult.Conflict) result.copy(remote = onPull(result.remote, orders)) else result
}
