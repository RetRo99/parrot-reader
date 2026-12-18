package com.retro99.server.parrotcloud

import com.retro99.server.api.SyncJson
import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.SyncChange
import com.retro99.sync.domain.SyncChangePage
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Supabase RPC mapping for Parrot library mutations.
 *
 * This adapter performs no outbox or local-database work. It only translates
 * the shared request/page models to and from the RPC wire format.
 */
@Single(binds = [LibraryMutationSyncTransport::class])
class ParrotCloudLibraryMutationSyncTransport(
    @Provided private val clientProvider: SupabaseClientProvider,
    private val shelvesSync: ParrotCloudShelvesSync,
    private val bookOverrideSync: ParrotCloudBookOverrideSync,
    private val penStrokeSync: ParrotCloudPenStrokeSync,
) : LibraryMutationSyncTransport {
    private val json = SyncJson

    override suspend fun push(
        mutations: List<SyncMutationRequest>,
        cursor: String?,
    ): List<SyncMutationResponse> = pushPrepared(mutations, cursor) { it }

    override suspend fun pushPrepared(
        mutations: List<SyncMutationRequest>,
        cursor: String?,
        prepare: suspend (List<SyncMutationRequest>) -> List<SyncMutationRequest>,
    ): List<SyncMutationResponse> {
        if (mutations.isEmpty()) return emptyList()
        return pushWithShelves(mutations, shelvesSync, bookOverrideSync, penStrokeSync) { functionName, part ->
            val ready = prepare(part)
            if (ready.isEmpty()) emptyList() else pushRpc(functionName, ready, cursor)
        }
    }

    private suspend fun pushRpc(
        functionName: String,
        mutations: List<SyncMutationRequest>,
        cursor: String?,
    ): List<SyncMutationResponse> {
        val response = clientProvider.client.postgrest
            .rpc(
                functionName,
                buildJsonObject {
                    put(
                        "mutations",
                        json.encodeToJsonElement(mutations.map { it.toRpcRequest() }),
                    )
                    put("client_cursor", cursor?.toLongOrNull() ?: 0L)
                },
            )
            .decodeAs<List<ParrotCloudLibraryMutationResponse>>()

        return response.map { result ->
            SyncMutationResponse(
                mutationId = result.mutationId,
                status = result.status,
                revision = result.revision,
                payload = result.payload?.let(json::encodeToString),
                reason = result.reason,
                retryAfterMillis = result.retryAfterMillis,
                existingBookId = result.existingBookId,
            )
        }
    }

    override suspend fun pull(
        cursor: String?,
        limit: Int,
    ): SyncChangePage {
        val response = clientProvider.client.postgrest
            .rpc(
                "pull_sync_changes",
                buildJsonObject {
                    put("cursor", cursor?.toLongOrNull() ?: 0L)
                    put("limit", limit.coerceIn(1, MAX_BATCH_SIZE))
                },
            )
            .decodeAs<ParrotCloudLibraryMutationPullResponse>()

        return SyncChangePage(
            changes = response.changes.map { change ->
                SyncChange(
                    entityType = change.entityType,
                    payload = json.encodeToString(change.payload),
                    revision = change.revision,
                    operation = change.operation,
                )
            },
            nextCursor = response.nextCursor.toString(),
            hasMore = response.hasMore,
        )
    }

    private fun SyncMutationRequest.toRpcRequest() = ParrotCloudLibraryMutationRequest(
        mutationId = mutationId,
        entityType = entityType,
        entityId = entityId,
        operation = operation,
        payload = json.parseToJsonElement(payload),
        baseRevision = baseRevision,
        createdAt = createdAt,
    )

    private companion object {
        const val MAX_BATCH_SIZE = 50
    }
}

@Serializable
private data class ParrotCloudLibraryMutationRequest(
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
private data class ParrotCloudLibraryMutationResponse(
    @SerialName("mutation_id")
    val mutationId: String,
    val status: String,
    val revision: Long? = null,
    val payload: JsonElement? = null,
    val reason: String? = null,
    @SerialName("retry_after_ms")
    val retryAfterMillis: Long? = null,
    @SerialName("existing_book_id")
    val existingBookId: String? = null,
)

@Serializable
private data class ParrotCloudLibraryMutationPullResponse(
    val changes: List<ParrotCloudLibraryMutationRemoteChange>,
    @SerialName("next_cursor")
    val nextCursor: Long,
    @SerialName("has_more")
    val hasMore: Boolean = false,
)

@Serializable
private data class ParrotCloudLibraryMutationRemoteChange(
    @SerialName("entity_type")
    val entityType: String,
    val payload: JsonElement,
    val revision: Long,
    val operation: String = "upsert",
)
