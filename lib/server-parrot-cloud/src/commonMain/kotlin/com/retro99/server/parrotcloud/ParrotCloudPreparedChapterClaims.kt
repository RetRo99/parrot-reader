package com.retro99.server.parrotcloud

import com.retro99.books.domain.PreparedChapterClaim
import com.retro99.books.domain.PreparedChapterClaimResult
import com.retro99.books.domain.PreparedChapterClaims
import com.retro99.cloud.implementation.SupabaseClientProvider
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The claims port over the Part 1 RPCs. */
@Single(binds = [PreparedChapterClaims::class])
class ParrotCloudPreparedChapterClaims(
    @Provided clientProvider: SupabaseClientProvider,
) : PreparedChapterClaims by PreparedChapterClaimsRpc(
    rpc = { name, body -> clientProvider.client.postgrest.rpc(name, body).decodeAs<JsonElement>() },
)

/** The mapping, apart from the Supabase client so a test can answer for the server. */
internal class PreparedChapterClaimsRpc(
    private val rpc: suspend (String, JsonObject) -> JsonElement,
    private val timeoutMillis: Long = CLAIM_CALL_TIMEOUT_MS,
) : PreparedChapterClaims {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun claim(
        libraryBookId: String,
        relativePath: String,
        deviceId: String,
        deviceKind: String?,
    ): PreparedChapterClaimResult = reach(
        "claim_prepared_chapter",
        buildJsonObject {
            put("p_cloud_book_id", libraryBookId)
            put("p_relative_path", relativePath)
            put("p_device_id", deviceId)
            put("p_device_kind", deviceKind)
        },
    ) { answer ->
        val claim = json.decodeFromJsonElement<ClaimAnswer>(answer)
        when (claim.status) {
            "granted" -> PreparedChapterClaimResult.Granted(claim.secondsLeft)
            "held" -> PreparedChapterClaimResult.Held(claim.deviceKind, claim.secondsLeft)
            "not_allowed" -> PreparedChapterClaimResult.NotAllowed
            else -> error("Unknown claim status ${claim.status}")
        }
    } ?: PreparedChapterClaimResult.Unreachable

    override suspend fun release(libraryBookId: String, relativePath: String, deviceId: String): Boolean = reach(
        "release_prepared_chapter_claim",
        buildJsonObject {
            put("p_cloud_book_id", libraryBookId)
            put("p_relative_path", relativePath)
            put("p_device_id", deviceId)
        },
    ) { answer -> json.decodeFromJsonElement<ClaimAnswer>(answer).status == "released" } ?: false

    override suspend fun heldByOthers(libraryBookId: String, deviceId: String): List<PreparedChapterClaim>? = reach(
        "get_prepared_chapter_claims",
        buildJsonObject {
            put("p_cloud_book_id", libraryBookId)
            put("p_device_id", deviceId)
        },
    ) { answer ->
        json.decodeFromJsonElement<List<HeldClaim>>(answer).map { held ->
            PreparedChapterClaim(held.relativePath, held.deviceId, held.deviceKind, held.secondsLeft)
        }
    }

    /** Null when Parrot Cloud cannot be reached: any failure, an unreadable answer, or a slow one. */
    private suspend fun <T> reach(name: String, body: JsonObject, read: (JsonElement) -> T): T? = try {
        withTimeout(timeoutMillis) { read(rpc(name, body)) }
    } catch (slow: kotlinx.coroutines.TimeoutCancellationException) {
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    @Serializable
    private data class ClaimAnswer(
        val status: String,
        @SerialName("device_kind") val deviceKind: String? = null,
        @SerialName("seconds_left") val secondsLeft: Int = 0,
    )

    @Serializable
    private data class HeldClaim(
        @SerialName("relative_path") val relativePath: String,
        @SerialName("device_id") val deviceId: String,
        @SerialName("device_kind") val deviceKind: String? = null,
        @SerialName("seconds_left") val secondsLeft: Int,
    )
}

internal const val CLAIM_CALL_TIMEOUT_MS = 5_000L
