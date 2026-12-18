package com.retro99.server.parrotcloud

import co.touchlab.kermit.Logger
import com.retro99.base.nowMillis
import com.retro99.database.api.shelves.ShelfSyncRow
import com.retro99.database.api.shelves.UserShelvesDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.enqueueUpsert
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import io.github.jan.supabase.exceptions.RestException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Shelves, books on shelves and book tags in Parrot Cloud: pushed with `push_shelves_tags`, pulled
 * with every other kind through `pull_sync_changes`. The rule is the saved items' one, and the
 * server's: the later updated_at wins; on an equal time the server keeps its row and every device
 * takes it. Edits mark rows unsynced and each pass queues them; a delete reaches the outbox when it
 * happens and goes out as a tombstone, so it reaches the other devices.
 *
 * Until the server has `push_shelves_tags` (migration 20261016120000), the call answers "function
 * not found". Shelf sync is then off for six hours, quietly ([ParrotCloudRowRpc]): the queued shelf entries are dropped
 * (their rows stay unsynced and go up once the call exists), and every other kind syncs as before.
 */
@Single
class ParrotCloudShelvesSync(
    @Provided private val shelves: UserShelvesDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
) {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val rpc = ParrotCloudRowRpc(
        rpc = PUSH_SHELVES_TAGS_RPC,
        entityTypes = SyncOutboxEntry.SHELF_ENTITY_TYPES,
        permanentRejections = setOf("payload_too_large", "invalid_shelf_item", "unsupported_mutation"),
        syncOutboxDatabase = syncOutboxDatabase,
        log = Logger.withTag("ShelvesSync"),
        skippedWhat = "shelf sync",
    )

    fun isAvailable(nowMs: Long = nowMillis()): Boolean = rpc.isAvailable(nowMs)

    /** Each pass: queues the rows Parrot Cloud does not have as they are now. */
    suspend fun enqueueUnsynced(cloudUserId: String, nowMs: Long = nowMillis()) {
        if (!isAvailable(nowMs)) return
        val pending = rpc.pendingKeys(cloudUserId)
        shelves.getUnsynced()
            .filterNot { row -> row.entityType to row.entityId in pending }
            .forEach { row -> syncOutboxDatabase.enqueueUpsert(row.entityType, row.entityId, row.encoded(), cloudUserId) }
    }

    /**
     * Sends each shelf entry's row as it is now: a row that exists goes up, one that is gone goes as
     * its delete. An upsert whose row is gone is dropped (its delete entry follows).
     */
    suspend fun preparePush(entries: List<SyncOutboxEntry>): List<SyncOutboxEntry> = rpc.preparePush(
        entries,
        currentPayload = { entry -> entry.decodeRow()?.let { shelves.getCurrent(it) }?.encoded() },
        keepsDelete = { entry -> entry.decodeRow() != null },
    )

    /** Calls `push_shelves_tags` through [call]; see the class comment for a server without it. */
    suspend fun push(
        mutations: List<SyncMutationRequest>,
        nowMs: Long = nowMillis(),
        call: suspend (List<SyncMutationRequest>) -> List<SyncMutationResponse>,
    ): List<SyncMutationResponse> = rpc.push(mutations, nowMs, call)

    /** A pulled change. A row with an edit of this device still queued waits: the server settles it. */
    suspend fun applyRemote(entityType: String, payload: JsonElement, revision: Long?, cloudUserId: String) {
        val remote = runCatching { json.decodeFromJsonElement<ParrotCloudShelfItemPayload>(payload) }.getOrNull() ?: return
        val row = remote.toRow(entityType) ?: return
        if (row.entityType to row.entityId in rpc.pendingKeys(cloudUserId)) return
        shelves.applyRemote(row, remote.deleted, revision ?: remote.remoteRevision ?: 0L)
    }

    suspend fun onAccepted(entry: SyncOutboxEntry, response: SyncMutationResponse) {
        val revision = response.revision ?: return
        if (entry.operation != SyncOutboxEntry.OPERATION_UPSERT) return
        entry.decodeRow()?.let { shelves.markSynced(it, revision) }
    }

    /** The server has a row as new or newer: take it, unless this device changed the row again since. */
    suspend fun onConflict(entry: SyncOutboxEntry, response: SyncMutationResponse) {
        val payload = response.payload ?: return
        val remote = runCatching { json.decodeFromString(ParrotCloudShelfItemPayload.serializer(), payload) }.getOrNull() ?: return
        val row = remote.toRow(entry.entityType) ?: return
        shelves.applyRemote(row, remote.deleted, response.revision ?: remote.remoteRevision ?: 0L)
    }

    private fun ShelfSyncRow.encoded(): String = json.encodeToString(ParrotCloudShelfItemPayload.serializer(), toPayload())

    private fun SyncOutboxEntry.decodeRow(): ShelfSyncRow? =
        runCatching { json.decodeFromString(ParrotCloudShelfItemPayload.serializer(), payload) }.getOrNull()?.toRow(entityType)
}

/**
 * The `push_shelves_tags` payload, one shape for every kind. Times are epoch ms. A smart shelf uses
 * shelf_id for its id and carries match_all and rules (its rules JSON object, {"v":1,...}); a saved item's tag
 * carries saved_item_id and tag. A kind this app does not know has no row ([toRow] is null): skipped.
 */
@Serializable
internal data class ParrotCloudShelfItemPayload(
    @SerialName("shelf_id") val shelfId: String? = null,
    @SerialName("book_uuid") val bookUuid: String? = null,
    val tag: String? = null,
    @SerialName("saved_item_id") val savedItemId: String? = null,
    val name: String? = null,
    @SerialName("match_all") val matchAll: Boolean? = null,
    val rules: JsonElement? = null,
    val position: Long? = null,
    @SerialName("created_at") val createdAt: Long? = null,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    @SerialName("remote_revision") val remoteRevision: Long? = null,
) {
    /** The row this payload names; a delete carries only the key, so the rest takes defaults. */
    fun toRow(entityType: String): ShelfSyncRow? = when (entityType) {
        SyncOutboxEntry.ENTITY_TYPE_USER_SHELF -> shelfId?.let {
            ShelfSyncRow.Shelf(it, name.orEmpty(), position ?: 0L, createdAt ?: updatedAt, updatedAt)
        }
        SyncOutboxEntry.ENTITY_TYPE_USER_SHELF_BOOK -> if (shelfId != null && bookUuid != null) {
            ShelfSyncRow.ShelfBook(shelfId, bookUuid, position ?: 0L, createdAt ?: updatedAt, updatedAt)
        } else {
            null
        }
        SyncOutboxEntry.ENTITY_TYPE_USER_BOOK_TAG -> if (bookUuid != null && !tag.isNullOrBlank()) {
            ShelfSyncRow.Tag(bookUuid, tag, createdAt ?: updatedAt, updatedAt)
        } else {
            null
        }
        SyncOutboxEntry.ENTITY_TYPE_USER_SMART_SHELF -> shelfId?.let {
            ShelfSyncRow.SmartShelf(
                it, name.orEmpty(), position ?: 0L, matchAll ?: true, rules?.toString() ?: EMPTY_RULES, createdAt ?: updatedAt, updatedAt,
            )
        }
        SyncOutboxEntry.ENTITY_TYPE_USER_SAVED_ITEM_TAG -> if (savedItemId != null && !tag.isNullOrBlank()) {
            ShelfSyncRow.SavedItemTag(savedItemId, tag, createdAt ?: updatedAt, updatedAt)
        } else {
            null
        }
        else -> null
    }
}

internal fun ShelfSyncRow.toPayload(): ParrotCloudShelfItemPayload = when (this) {
    is ShelfSyncRow.Shelf -> ParrotCloudShelfItemPayload(
        shelfId = id, name = name, position = position, createdAt = createdAt, updatedAt = updatedAt,
    )
    is ShelfSyncRow.ShelfBook -> ParrotCloudShelfItemPayload(
        shelfId = shelfId, bookUuid = bookUuid, position = position, createdAt = addedAt, updatedAt = updatedAt,
    )
    is ShelfSyncRow.Tag -> ParrotCloudShelfItemPayload(
        bookUuid = bookUuid, tag = tag, createdAt = addedAt, updatedAt = updatedAt,
    )
    is ShelfSyncRow.SmartShelf -> ParrotCloudShelfItemPayload(
        shelfId = id, name = name, position = position, matchAll = matchAll,
        rules = runCatching { Json.parseToJsonElement(rulesJson) }.getOrNull(),
        createdAt = createdAt, updatedAt = updatedAt,
    )
    is ShelfSyncRow.SavedItemTag -> ParrotCloudShelfItemPayload(
        savedItemId = savedItemId, tag = tag, createdAt = addedAt, updatedAt = updatedAt,
    )
}

private const val EMPTY_RULES = """{"v":1,"rules":[]}"""

/** PostgREST answers a call to a function it does not have with 404, code PGRST202 (in the message). */
internal fun Throwable.isMissingRpc(): Boolean =
    (this as? RestException)?.statusCode == 404 || message?.contains("PGRST202") == true

internal const val PUSH_SHELVES_TAGS_RPC = "push_shelves_tags"

/**
 * Shelf entries to `push_shelves_tags`, edited book details to `push_book_overrides`, pen strokes to `push_pen_strokes`, everything else
 * as [pushPartitioned] sends it.
 */
internal suspend fun pushWithShelves(
    mutations: List<SyncMutationRequest>,
    shelvesSync: ParrotCloudShelvesSync,
    bookOverrideSync: ParrotCloudBookOverrideSync,
    penStrokeSync: ParrotCloudPenStrokeSync,
    push: suspend (rpc: String, List<SyncMutationRequest>) -> List<SyncMutationResponse>,
): List<SyncMutationResponse> {
    val (shelves, rest) = mutations.partition { it.entityType in SyncOutboxEntry.SHELF_ENTITY_TYPES }
    val (edits, rest2) = rest.partition { it.entityType == SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE }
    val (ink, others) = rest2.partition { it.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE }
    return pushPartitioned(others, push) +
        shelvesSync.push(shelves) { part -> push(PUSH_SHELVES_TAGS_RPC, part) } +
        bookOverrideSync.push(edits) { part -> push(PUSH_BOOK_OVERRIDES_RPC, part) } +
        penStrokeSync.push(ink) { part -> push(PUSH_PEN_STROKES_RPC, part) }
}
