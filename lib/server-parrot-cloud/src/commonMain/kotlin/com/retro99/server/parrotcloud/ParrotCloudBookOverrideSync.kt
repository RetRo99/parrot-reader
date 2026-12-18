package com.retro99.server.parrotcloud

import co.touchlab.kermit.Logger
import com.retro99.base.BookEditKey
import com.retro99.base.nowMillis
import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.BookOverrideSyncRow
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.api.overrides.OverrideCover
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.enqueueUpsert
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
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
 * Edited book details in Parrot Cloud (R6), one row per copy key: pushed with `push_book_overrides`,
 * pulled with every other kind through `pull_sync_changes`. The rule is the shelves' one, and the
 * server's: the later updated_at wins; on an equal time the server keeps its row and every device
 * takes it. Saves mark rows unsent and each pass queues them; a reset reaches the outbox when it
 * happens and goes out as a tombstone. Edits under a `device:` key never leave the device.
 *
 * A picked cover travels in the row while it is at most [COVER_SYNC_MAX_BYTES]; a larger one stays
 * on the device that picked it and the other devices show the book's own cover.
 *
 * Until the server has `push_book_overrides` (migration 20261016180000), the call answers "function
 * not found": override sync is then off for six hours, quietly ([ParrotCloudRowRpc]), and every other kind syncs.
 */
@Single
class ParrotCloudBookOverrideSync(
    @Provided private val overrides: BookOverridesDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
) {
    private val rpc = ParrotCloudRowRpc(
        rpc = PUSH_BOOK_OVERRIDES_RPC,
        entityTypes = setOf(SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE),
        permanentRejections = setOf("payload_too_large", "invalid_book_override", "unsupported_mutation"),
        syncOutboxDatabase = syncOutboxDatabase,
        log = Logger.withTag("BookOverrideSync"),
        skippedWhat = "edit sync",
    )

    fun isAvailable(nowMs: Long = nowMillis()): Boolean = rpc.isAvailable(nowMs)

    /** Each pass: queues the rows Parrot Cloud does not have as they are now. */
    suspend fun enqueueUnsynced(cloudUserId: String, nowMs: Long = nowMillis()) {
        if (!isAvailable(nowMs)) return
        val pending = rpc.pendingKeys(cloudUserId)
        overrides.getUnsynced()
            .filter { row -> BookEditKey.syncs(row.key) && SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE to row.key !in pending }
            .forEach { row -> syncOutboxDatabase.enqueueUpsert(SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE, row.key, row.encoded(), cloudUserId) }
    }

    /** Sends each override entry's row as it is now; an upsert whose row is gone is dropped (its delete follows). */
    suspend fun preparePush(entries: List<SyncOutboxEntry>): List<SyncOutboxEntry> = rpc.preparePush(
        entries,
        currentPayload = { entry -> overrides.getCurrent(entry.entityId)?.encoded() },
        keepsDelete = { true },
    )

    /** Calls `push_book_overrides` through [call], one row per call: a row with a cover is large. */
    suspend fun push(
        mutations: List<SyncMutationRequest>,
        nowMs: Long = nowMillis(),
        call: suspend (List<SyncMutationRequest>) -> List<SyncMutationResponse>,
    ): List<SyncMutationResponse> = mutations.flatMap { mutation -> rpc.push(listOf(mutation), nowMs, call) }

    /** A pulled change. A row with an edit of this device still queued waits: the server settles it. */
    suspend fun applyRemote(payload: JsonElement, revision: Long?, cloudUserId: String) {
        val remote = runCatching { overrideJson.decodeFromJsonElement<ParrotCloudBookOverridePayload>(payload) }.getOrNull() ?: return
        val row = remote.toRow() ?: return
        if (SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE to row.key in rpc.pendingKeys(cloudUserId)) return
        overrides.applyRemote(row, remote.deleted, revision ?: remote.remoteRevision ?: 0L)
    }

    suspend fun onAccepted(entry: SyncOutboxEntry, response: SyncMutationResponse) {
        val revision = response.revision ?: return
        if (entry.operation != SyncOutboxEntry.OPERATION_UPSERT) return
        entry.decodeRow()?.let { overrides.markSynced(it, revision) }
    }

    /** The server has a row as new or newer: take it, unless this device changed the row again since. */
    suspend fun onConflict(response: SyncMutationResponse) {
        val payload = response.payload ?: return
        val remote = runCatching { overrideJson.decodeFromString(ParrotCloudBookOverridePayload.serializer(), payload) }.getOrNull() ?: return
        val row = remote.toRow() ?: return
        overrides.applyRemote(row, remote.deleted, response.revision ?: remote.remoteRevision ?: 0L)
    }

    private fun BookOverrideSyncRow.encoded(): String =
        overrideJson.encodeToString(ParrotCloudBookOverridePayload.serializer(), toPayload())

    private fun SyncOutboxEntry.decodeRow(): BookOverrideSyncRow? =
        runCatching { overrideJson.decodeFromString(ParrotCloudBookOverridePayload.serializer(), payload) }.getOrNull()?.toRow()
}

/** A picked cover larger than this stays on its device (base64 in the row is a third larger). */
const val COVER_SYNC_MAX_BYTES = 512 * 1024

/** The `push_book_overrides` payload. Null fields keep the book's own value; times are epoch ms. */
@Serializable
internal data class ParrotCloudBookOverridePayload(
    @SerialName("copy_key") val copyKey: String,
    val title: String? = null,
    val authors: String? = null,
    @SerialName("series_name") val seriesName: String? = null,
    @SerialName("series_number") val seriesNumber: String? = null,
    val description: String? = null,
    val cover: String? = null,
    @SerialName("cover_type") val coverType: String? = null,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    @SerialName("remote_revision") val remoteRevision: Long? = null,
) {
    @OptIn(ExperimentalEncodingApi::class)
    fun toRow(): BookOverrideSyncRow? {
        if (!BookEditKey.syncs(copyKey)) return null
        val coverBytes = cover?.let { runCatching { Base64.decode(it) }.getOrNull() }
        return BookOverrideSyncRow(
            override = BookOverrideEntity(
                key = copyKey,
                title = title,
                authors = authors,
                seriesName = seriesName,
                seriesNumber = seriesNumber,
                description = description,
                hasCover = coverBytes != null,
                updatedAt = updatedAt,
            ),
            cover = coverBytes?.let { OverrideCover(it, coverType ?: "image/jpeg") },
        )
    }
}

@OptIn(ExperimentalEncodingApi::class)
internal fun BookOverrideSyncRow.toPayload(): ParrotCloudBookOverridePayload {
    val sentCover = cover?.takeIf { it.bytes.size <= COVER_SYNC_MAX_BYTES }
    return ParrotCloudBookOverridePayload(
        copyKey = key,
        title = override.title,
        authors = override.authors,
        seriesName = override.seriesName,
        seriesNumber = override.seriesNumber,
        description = override.description,
        cover = sentCover?.let { Base64.encode(it.bytes) },
        coverType = sentCover?.mediaType,
        updatedAt = updatedAt,
    )
}

internal const val PUSH_BOOK_OVERRIDES_RPC = "push_book_overrides"

private val overrideJson = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
    coerceInputValues = true
}
