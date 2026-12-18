package com.retro99.server.parrotcloud

import com.retro99.server.api.SyncJson
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.server.api.ServerPosition
import com.retro99.sync.domain.ProgressChangePage
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.ProgressSyncTransport
import com.retro99.sync.domain.ProgressTransportCapabilities
import com.retro99.sync.domain.RemoteProgressSnapshot
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock

/**
 * Supabase RPC transport for reading progress.
 *
 * This class maps the shared transport contract to RPC payloads only. Queue
 * ownership, local persistence, retries, and conflict decisions remain in the
 * shared synchronization layer.
 */
@Single(binds = [ProgressSyncTransport::class])
class ParrotCloudProgressTransport(
    @Provided private val clientProvider: SupabaseClientProvider,
    private val dropboxPlaces: DropboxPlaces,
) : ProgressSyncTransport {

    private val json = SyncJson

    override val capabilities = ProgressTransportCapabilities(
        supportsBatching = true,
        maxBatchSize = MAX_BATCH_SIZE,
        supportsConditionalWrites = true,
        supportsIdempotency = true,
        supportsChangeFeed = true,
        supportsRemoteFetch = false,
    )

    override suspend fun fetchProgress(
        remoteBookIds: Set<String>,
    ): Map<String, RemoteProgressSnapshot> {
        if (!capabilities.supportsRemoteFetch) {
            throw UnsupportedOperationException(
                "Parrot Cloud does not expose a direct progress fetch",
            )
        }
        return emptyMap()
    }

    override suspend fun fetchChanges(cursor: String?, limit: Int): ProgressChangePage {
        val response = clientProvider.client.postgrest
            .rpc(
                "pull_sync_changes",
                buildJsonObject {
                    put("cursor", cursor?.toLongOrNull() ?: 0L)
                    put("limit", limit.coerceIn(1, MAX_BATCH_SIZE))
                },
            )
            .decodeAs<ParrotCloudPullResponse>()

        val changes = response.changes
            .filter { change -> change.entityType == ENTITY_TYPE_READING_POSITION }
            .map { change ->
                val payload = json.decodeFromJsonElement<ParrotCloudReadingPositionPayload>(change.payload)
                payload.toRemoteProgressSnapshot(change.revision)
            }
        return ProgressChangePage(
            changes = changes,
            nextCursor = response.nextCursor.toString(),
            hasMore = response.hasMore,
        )
    }

    override suspend fun pushProgress(
        mutations: List<ProgressMutation>,
    ): List<ProgressPushResult> {
        if (mutations.isEmpty()) return emptyList()
        // A Dropbox book's chapter goes as its place in the reading order, never as the file's path.
        val orders = HashMap<String, List<String>?>()
        val sent = dropboxPlaces.forPush(mutations, orders)

        val response = clientProvider.client.postgrest
            .rpc("push_sync_changes", progressPushBody(sent))
            .decodeAs<List<ParrotCloudMutationResponse>>()

        return response.map { result ->
            dropboxPlaces.onPull(result.toPushResult(sent = sent.firstOrNull { it.mutationId == result.mutationId }), orders)
        }
    }

    /** [mutations] as the one request pushProgress would send, with the client's address, key and current token. */
    suspend fun readyPush(mutations: List<ProgressMutation>): ParrotCloudReadyRequest? {
        val client = clientProvider.client
        return readyProgressPush(
            mutations = dropboxPlaces.forPush(mutations),
            address = client.postgrest.resolveUrl("rpc/push_sync_changes"),
            publishableKey = client.supabaseKey,
            accessToken = client.auth.currentAccessTokenOrNull(),
        )
    }

    internal companion object {
        const val ENTITY_TYPE_READING_POSITION = "reading_position"
        const val ENTITY_TYPE_DROPBOX_READING_POSITION = "dropbox_reading_position"
        const val OPERATION_UPSERT = "upsert"
        const val STATUS_ACCEPTED = "accepted"
        const val STATUS_CONFLICT = "conflict"
        const val MAX_BATCH_SIZE = 50
    }
}

/** The engine's view of one server answer; [sent] is the mutation it answers, when still known. */
internal fun ParrotCloudMutationResponse.toPushResult(sent: ProgressMutation?): ProgressPushResult =
    when (status) {
        ParrotCloudProgressTransport.STATUS_ACCEPTED -> ProgressPushResult.Accepted(
            mutationId = mutationId,
            version = revision?.toString(),
        )

        ParrotCloudProgressTransport.STATUS_CONFLICT -> {
            if (payload == null) {
                ProgressPushResult.Rejected(
                    mutationId = mutationId,
                    reason = "Parrot Cloud conflict response omitted payload",
                )
            } else {
                ProgressPushResult.Conflict(mutationId, conflictRemoteSnapshot(payload, revision))
            }
        }

        else -> ProgressPushResult.Rejected(
            mutationId = mutationId,
            reason = reason ?: "Parrot Cloud mutation rejected",
            // Only a Dropbox place: library rejections keep the engine's retry.
            permanent = sent != null && sent.libraryBookId == null && reason in PERMANENT_DROPBOX_REASONS,
        )
    }

/** Reasons the server gives for a Dropbox place it will never take, however often it is sent. */
private val PERMANENT_DROPBOX_REASONS = setOf(
    "invalid_book_key", "position_required", "invalid_position", "invalid_source_device", "dropbox_position_limit",
)

/** The server's stored place from a conflict answer, decoded by its shape: `book_key` means a Dropbox book. */
internal fun conflictRemoteSnapshot(
    payload: JsonElement,
    revision: Long?,
): RemoteProgressSnapshot =
    if (payload is JsonObject && "book_key" in payload) {
        SyncJson.decodeFromJsonElement<ParrotCloudDropboxPositionPayload>(payload).toRemoteProgressSnapshot(revision)
    } else {
        SyncJson.decodeFromJsonElement<ParrotCloudReadingPositionPayload>(payload).toRemoteProgressSnapshot(revision)
    }

internal fun ParrotCloudReadingPositionPayload.toRemoteProgressSnapshot(
    revision: Long?,
): RemoteProgressSnapshot {
    return RemoteProgressSnapshot(
        entityId = libraryBookId,
        remoteBookId = libraryBookId,
        libraryBookId = libraryBookId,
        kind = ProgressKind.EBOOK,
        snapshot = position.toProgressSyncSnapshot(),
        version = revision?.toString(),
        observedAt = position.updatedAt ?: position.createdAt,
        marker = revision?.toString(),
        sourceDevice = sourceDevice?.let { device ->
            ProgressSourceDevice(id = device.id, name = device.name)
        },
    )
}

internal fun ProgressSnapshot.toServerPosition(
    bookUuid: String,
    libraryBookId: String,
): ServerPosition {
    return ServerPosition(
        bookUuid = bookUuid,
        serverId = PARROT_CLOUD_SERVER_ID,
        libraryBookId = libraryBookId,
        timestamp = timestamp,
        createdAt = createdAt,
        updatedAt = updatedAt,
        locatorHref = locator?.href,
        locatorType = locator?.type,
        locatorTitle = locator?.title,
        locatorTarget = locator?.target,
        audioTimestampMs = audioTimestampMs,
        chapterIndex = chapterIndex,
        progression = progression,
        totalChapters = totalChapters,
        totalDurationMs = totalDurationMs,
        totalProgression = totalProgression,
        bookTimeMs = bookTimeMs,
        position = position,
        cssSelector = locator?.cssSelector,
    )
}

internal fun ServerPosition.toProgressSyncSnapshot(): ProgressSnapshot {
    return ProgressSnapshot(
        timestamp = timestamp,
        createdAt = createdAt,
        updatedAt = updatedAt,
        locator = com.retro99.sync.domain.ProgressLocator(
            href = locatorHref,
            type = locatorType,
            title = locatorTitle,
            target = locatorTarget,
            cssSelector = cssSelector,
        ),
        audioTimestampMs = audioTimestampMs,
        chapterIndex = chapterIndex,
        progression = progression,
        totalChapters = totalChapters,
        totalDurationMs = totalDurationMs,
        totalProgression = totalProgression,
        bookTimeMs = bookTimeMs,
        position = position,
    )
}

@Serializable
private data class ParrotCloudMutationRequest(
    @SerialName("mutation_id")
    val mutationId: String,
    @SerialName("entity_type")
    val entityType: String,
    @SerialName("entity_id")
    val entityId: String,
    val operation: String,
    val payload: JsonElement,
    @SerialName("base_revision")
    val baseRevision: Long?,
    @SerialName("created_at")
    val createdAt: String,
)

@Serializable
internal data class ParrotCloudMutationResponse(
    @SerialName("mutation_id")
    val mutationId: String,
    val status: String,
    val revision: Long? = null,
    val payload: JsonElement? = null,
    val reason: String? = null,
)

@Serializable
private data class ParrotCloudPullResponse(
    val changes: List<ParrotCloudRemoteChange>,
    @SerialName("next_cursor")
    val nextCursor: Long,
    @SerialName("has_more")
    val hasMore: Boolean = false,
)

@Serializable
private data class ParrotCloudRemoteChange(
    @SerialName("entity_type")
    val entityType: String,
    val payload: JsonElement,
    val revision: Long,
)

/** One HTTP request ready to send without this app: for a page that is closing (web). */
data class ParrotCloudReadyRequest(
    val address: String,
    val headers: Map<String, String>,
    val body: String,
)

/** The push_sync_changes body for [mutations]: exactly what pushProgress sends. */
internal fun progressPushBody(mutations: List<ProgressMutation>): kotlinx.serialization.json.JsonObject =
    buildJsonObject {
        put("mutations", progressRequestJson.encodeToJsonElement(mutations.map { mutation -> mutation.toRequest() }))
        put("client_cursor", 0L)
    }

// The transport's own settings, for the body built outside it.
private val progressRequestJson = SyncJson

private fun ProgressMutation.toRequest(): ParrotCloudMutationRequest {
    // No library book id: a Dropbox book's place, sent under its book key and nothing else of the book.
    if (libraryBookId == null) return toDropboxRequest()
    return ParrotCloudMutationRequest(
        mutationId = mutationId,
        entityType = ParrotCloudProgressTransport.ENTITY_TYPE_READING_POSITION,
        entityId = entityId,
        operation = ParrotCloudProgressTransport.OPERATION_UPSERT,
        payload = progressRequestJson.encodeToJsonElement(
            ParrotCloudReadingPositionPayload(
                libraryBookId = remoteBookId,
                position = snapshot.toServerPosition(
                    bookUuid = remoteBookId,
                    libraryBookId = remoteBookId,
                ),
                sourceDevice = sourceDevice?.let { device ->
                    ParrotCloudSourceDevice(id = device.id, name = device.name)
                },
            ),
        ),
        baseRevision = baseVersion?.toLongOrNull(),
        createdAt = observedAt
            ?: snapshot.updatedAt
            ?: Clock.System.now().toString(),
    )
}

private fun ProgressMutation.toDropboxRequest() = ParrotCloudMutationRequest(
    mutationId = mutationId,
    entityType = ParrotCloudProgressTransport.ENTITY_TYPE_DROPBOX_READING_POSITION,
    entityId = remoteBookId,
    operation = ParrotCloudProgressTransport.OPERATION_UPSERT,
    payload = progressRequestJson.encodeToJsonElement(toDropboxPayload()),
    baseRevision = baseVersion?.toLongOrNull(),
    createdAt = observedAt ?: snapshot.updatedAt ?: Clock.System.now().toString(),
)

/** The push of [mutations] as one ready request, or null without a token or without mutations. */
internal fun readyProgressPush(
    mutations: List<ProgressMutation>,
    address: String,
    publishableKey: String,
    accessToken: String?,
): ParrotCloudReadyRequest? {
    if (accessToken == null || mutations.isEmpty()) return null
    return ParrotCloudReadyRequest(
        address = address,
        headers = mapOf(
            "apikey" to publishableKey,
            "Authorization" to "Bearer $accessToken",
            "Content-Type" to "application/json",
        ),
        body = progressPushBody(mutations).toString(),
    )
}
