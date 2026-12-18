package com.retro99.server.parrotcloud

import co.touchlab.kermit.Logger
import com.retro99.base.nowMillis
import com.retro99.database.api.pen.PenStrokeEntity
import com.retro99.database.api.pen.PenStrokeOutbox
import com.retro99.database.api.pen.PenStrokeSyncDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.enqueueUpsert
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Pen strokes in Parrot Cloud (docs/sync-pen-strokes-plan.md): pushed with `push_pen_strokes`, pulled with every
 * other kind through `pull_sync_changes`. A stroke never changes, so the rule needs no clocks: it is added once
 * and deleted once, and a delete beats every upload of its id. Each pass queues the strokes Parrot Cloud has
 * never had (every stroke drawn before this sync existed, once); an erase queues its own delete.
 *
 * Until the server has `push_pen_strokes` (migration 20261118120000) the call answers "function not found": pen
 * sync is then off for six hours, quietly ([ParrotCloudRowRpc]), what is queued waits there (an erase is not lost), and every other kind syncs.
 */
@Single
class ParrotCloudPenStrokeSync(
    @Provided private val strokes: PenStrokeSyncDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
) {
    private val rpc = ParrotCloudRowRpc(
        rpc = PUSH_PEN_STROKES_RPC,
        entityTypes = setOf(SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE),
        // The server refuses these again for the same stroke: marked synced at revision 0, so passes stop sending it.
        permanentRejections = setOf(
            "invalid_pen_stroke", "pen_stroke_too_large", "book_deleted", "pen_stroke_book_limit", "unsupported_mutation",
            "cloud_account_storage_limit",
        ),
        syncOutboxDatabase = syncOutboxDatabase,
        log = Logger.withTag("PenStrokeSync"),
        skippedWhat = "pen sync",
        // An erase cannot be rebuilt from the table, so it must not be dropped: it waits for the call.
        keepQueuedWhileMissing = true,
    )

    private var capRefusedRequeued = false

    fun isAvailable(nowMs: Long = nowMillis()): Boolean = rpc.isAvailable(nowMs)

    /**
     * Each pass, before it pulls: the ink on the phone is told whose it is. After the pull it would be too late, as the
     * strokes just pulled for this account would be taken for another account's and kept local.
     */
    suspend fun adoptAccount(cloudUserId: String) = strokes.adoptAccount(cloudUserId)

    /** Each pass: queues up to [UNSYNCED_PER_PASS] strokes Parrot Cloud does not have. */
    suspend fun enqueueUnsynced(cloudUserId: String, nowMs: Long = nowMillis()) {
        if (!isAvailable(nowMs)) return
        strokes.adoptAccount(cloudUserId)
        // Once per app launch: a stroke refused at the storage cap gets another chance, then stays put until the next launch (QA-BUG-1063).
        if (!capRefusedRequeued) {
            strokes.requeueCapRefused()
            capRefusedRequeued = true
        }
        strokes.unsyncedIds(UNSYNCED_PER_PASS).forEach { id ->
            syncOutboxDatabase.enqueueUpsert(SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, id, PenStrokeOutbox.upsertPayload(id), cloudUserId)
        }
    }

    /**
     * The library book an upload names, for the pass to send it after the book (docs/sync-book-dependency-plan.md). The outbox
     * row holds only the stroke id, so the book is the stroke's row. An erase names none: its payload's `book_key` is not a
     * dependency, and an erase never waits.
     */
    suspend fun libraryBookOf(entry: SyncOutboxEntry): String? =
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE && entry.operation == SyncOutboxEntry.OPERATION_UPSERT) {
            strokes.get(entry.entityId)?.bookUuid
        } else {
            null
        }

    /**
     * Sends each upload with its stroke as it is now. An upload whose stroke is gone leaves the outbox (its delete
     * follows); one over the stroke limit never leaves the phone and is marked refused, so passes stop queuing it.
     */
    suspend fun preparePush(entries: List<SyncOutboxEntry>): List<SyncOutboxEntry> = rpc.preparePush(
        entries,
        currentPayload = { entry ->
            val stroke = if (entry.operation == SyncOutboxEntry.OPERATION_UPSERT) strokes.get(entry.entityId) else null
            when {
                stroke == null -> null
                stroke.points.size > MAX_POINTS_BYTES -> {
                    strokes.markSynced(stroke.id, 0L)
                    null
                }
                else -> stroke.encoded()
            }
        },
        keepsDelete = { true },
    )

    /**
     * Calls `push_pen_strokes` through [call], in calls of at most [MAX_CALL_STROKES] strokes and [MAX_CALL_CHARS] characters.
     * Deletes go first and in calls of their own: one upload over the account's storage cap raises P0001 and fails the
     * whole call, which must not take an erase down with it.
     */
    suspend fun push(
        mutations: List<SyncMutationRequest>,
        nowMs: Long = nowMillis(),
        call: suspend (List<SyncMutationRequest>) -> List<SyncMutationResponse>,
    ): List<SyncMutationResponse> {
        val (deletes, uploads) = mutations.partition { it.operation == SyncOutboxEntry.OPERATION_DELETE }
        return (deletes.chunkedForCall() + uploads.chunkedForCall()).flatMap { part -> rpc.push(part, nowMs, call) }
    }

    /** A pulled change: a delete removes the stroke, an upload adds it (the database keeps out what this phone erased). */
    suspend fun applyRemote(payload: JsonElement, revision: Long?) {
        val remote = runCatching { penJson.decodeFromJsonElement<ParrotCloudPenStrokePayload>(payload) }.getOrNull() ?: return
        apply(remote, revision ?: remote.remoteRevision ?: 1L)
    }

    suspend fun onAccepted(entry: SyncOutboxEntry, response: SyncMutationResponse) {
        val revision = response.revision ?: return
        if (entry.operation == SyncOutboxEntry.OPERATION_UPSERT) strokes.markSynced(entry.entityId, revision)
    }

    /** The server has the stroke already: a tombstone removes it here, a live stroke just stops it being sent again. */
    suspend fun onConflict(response: SyncMutationResponse) {
        val remote = response.payload
            ?.let { runCatching { penJson.decodeFromString(ParrotCloudPenStrokePayload.serializer(), it) }.getOrNull() } ?: return
        if (remote.deleted) strokes.applyRemoteDelete(remote.strokeId)
        else strokes.markSynced(remote.strokeId, response.revision ?: remote.remoteRevision ?: 1L)
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun apply(remote: ParrotCloudPenStrokePayload, revision: Long) {
        val bookId = remote.bookKey.takeIf { it.startsWith(LIBRARY_KEY_PREFIX) }?.removePrefix(LIBRARY_KEY_PREFIX)
        if (remote.deleted) {
            strokes.applyRemoteDelete(remote.strokeId)
            return
        }
        val points = remote.points?.let { runCatching { Base64.decode(it) }.getOrNull() }
        if (bookId == null || points == null) return
        strokes.applyRemote(
            PenStrokeEntity(remote.strokeId, bookId, remote.page, remote.color, remote.width, points, remote.createdAt),
            revision,
        )
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun PenStrokeEntity.encoded(): String = penJson.encodeToString(
        ParrotCloudPenStrokePayload.serializer(),
        ParrotCloudPenStrokePayload(
            strokeId = id,
            bookKey = PenStrokeOutbox.bookKey(bookUuid),
            page = page,
            color = color,
            width = width,
            points = Base64.encode(points),
            createdAt = createdAt,
        ),
    )

    private fun List<SyncMutationRequest>.chunkedForCall(): List<List<SyncMutationRequest>> {
        val calls = mutableListOf<MutableList<SyncMutationRequest>>()
        var chars = 0
        forEach { mutation ->
            val size = mutation.payload.length
            if (calls.isEmpty() || calls.last().size >= MAX_CALL_STROKES || chars + size > MAX_CALL_CHARS) {
                calls.add(mutableListOf())
                chars = 0
            }
            calls.last().add(mutation)
            chars += size
        }
        return calls
    }

    companion object {
        /** The server's limit per stroke (64 KiB of points). */
        const val MAX_POINTS_BYTES = 65_536
        const val MAX_CALL_STROKES = 100
        // The server takes 2 MiB of payload per call; a stroke is base64, so this leaves room for the envelope.
        const val MAX_CALL_CHARS = 1_000_000
        const val UNSYNCED_PER_PASS = 500
        private const val LIBRARY_KEY_PREFIX = "library:"
    }
}

/** The `push_pen_strokes` payload and the stroke Parrot Cloud returns; the app's own fields, plus the server's `deleted` and revision. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class ParrotCloudPenStrokePayload(
    @SerialName("stroke_id") val strokeId: String,
    @SerialName("book_key") val bookKey: String,
    // EncodeDefault: the server reads these three as numbers, and page 1 is the default (QA-BUG-1059).
    @EncodeDefault val page: Int = 1,
    @EncodeDefault val color: Long = 0L,
    val width: Double = 0.0,
    val points: String? = null,
    @EncodeDefault @SerialName("created_at") val createdAt: Long = 0L,
    val deleted: Boolean = false,
    @SerialName("remote_revision") val remoteRevision: Long? = null,
)

internal const val PUSH_PEN_STROKES_RPC = "push_pen_strokes"

private val penJson = Json {
    encodeDefaults = false
    explicitNulls = false
    ignoreUnknownKeys = true
    coerceInputValues = true
}
