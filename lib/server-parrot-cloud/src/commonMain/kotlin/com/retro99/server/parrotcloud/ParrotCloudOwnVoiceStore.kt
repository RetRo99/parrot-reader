package com.retro99.server.parrotcloud

import com.retro99.base.ownvoice.OwnVoiceCloudStore
import com.retro99.base.ownvoice.OwnVoiceRemoteState
import com.retro99.base.ownvoice.OwnVoiceSetResult
import com.retro99.cloud.implementation.SupabaseClientProvider
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The own-voice recording in Parrot Cloud (migration 20261114130000): the state is the `own_voice_state` row, whose revision
 * the SERVER assigns through `set_own_voice_state` (a compare-and-set that writes one change only once and refuses a state
 * whose sample is not stored), and each sample is an object `users/<id>/<sha256>.wav` in the private `own-voice` bucket,
 * named by its own hash so it never replaces another phone's sample; the bucket's delete policy keeps the sample the state
 * names. The merge rule lives in `syncOwnVoice`; this class only moves the bytes. Every call names the account the sync pass
 * resolved, and refuses to run when the session is not that account any more.
 */
@Single(binds = [OwnVoiceCloudStore::class])
class ParrotCloudOwnVoiceStore(
    @Provided private val clientProvider: SupabaseClientProvider,
) : OwnVoiceCloudStore {

    @Serializable
    private data class StateRow(
        val revision: Long,
        @SerialName("sample_sha256") val sampleSha256: String,
        val deleted: Boolean,
    )

    @Serializable
    private data class SetResponse(val status: String, val revision: Long, val sha256: String = "", val deleted: Boolean = false)

    override suspend fun accountId(): String? {
        if (!clientProvider.isConfigured) return null
        val session = clientProvider.currentSessionState()
        return session.accountId.takeIf { session.status !is SessionStatus.NotAuthenticated }
    }

    override fun knownAccountId(): String? = clientProvider.storedAccountId()

    private suspend fun requireSession(account: String) = check(accountId() == account) { "The Parrot Cloud session is not the account this sync started with" }

    private fun bucket() = clientProvider.client.storage[BUCKET]

    private fun path(account: String, sha256: String) = "users/$account/$sha256.wav"

    override suspend fun readState(account: String): OwnVoiceRemoteState? {
        requireSession(account)
        val row = clientProvider.client.from("own_voice_state")
            .select { filter { eq("user_id", account) } }
            .decodeList<StateRow>()
            .firstOrNull() ?: return null
        return OwnVoiceRemoteState(row.revision, row.sampleSha256, row.deleted)
    }

    override suspend fun readSample(account: String, sha256: String): ByteArray? {
        requireSession(account)
        return try {
            bucket().downloadAuthenticated(path(account, sha256))
        } catch (error: CancellationException) {
            throw error
        } catch (error: RestException) {
            if (error.isMissingObject()) null else throw error
        }
    }

    override suspend fun uploadSample(account: String, sha256: String, wav: ByteArray) {
        requireSession(account)
        // upsert stays false: a name is a hash, so an existing object is the same bytes (or another phone's, never replaced).
        try {
            bucket().upload(path(account, sha256), wav) { upsert = false; contentType = ContentType.parse("audio/wav") }
        } catch (error: RestException) {
            if (!error.isAlreadyThere()) throw error
        }
    }

    override suspend fun setState(account: String, expectedRevision: Long, sha256: String, deleted: Boolean, intent: String): OwnVoiceSetResult {
        requireSession(account)
        val response = clientProvider.client.postgrest
            .rpc(
                "set_own_voice_state",
                buildJsonObject {
                    put("expected_revision", expectedRevision)
                    put("sha256", sha256)
                    put("deleted", deleted)
                    put("intent", intent)
                },
            )
            .decodeAs<SetResponse>()
        val state = OwnVoiceRemoteState(response.revision, response.sha256, response.deleted)
        return when (response.status) {
            "ok" -> OwnVoiceSetResult.Ok(state)
            "applied" -> OwnVoiceSetResult.AlreadyApplied(state)
            "missing" -> OwnVoiceSetResult.MissingSample
            else -> OwnVoiceSetResult.Conflict(state)
        }
    }

    override suspend fun listSamples(account: String): List<String> {
        requireSession(account)
        return bucket().list("users/$account").map { it.name }.filter { it.endsWith(".wav") }.map { it.removeSuffix(".wav") }
    }

    override suspend fun deleteSamples(account: String, sha256s: List<String>) {
        requireSession(account)
        if (sha256s.isNotEmpty()) bucket().delete(sha256s.map { path(account, it) })
    }

    /** Storage answers a missing object with 404, or with 400 and "Object not found". */
    private fun RestException.isMissingObject() = statusCode == 404 || (statusCode == 400 && description?.contains("not found", ignoreCase = true) == true)

    /** The same hash uploaded twice: Storage answers 409 or 400 "already exists"; the bytes are the same, so that is success. */
    private fun RestException.isAlreadyThere() = statusCode == 409 || (statusCode == 400 && description?.contains("already exists", ignoreCase = true) == true)

    private companion object {
        const val BUCKET = "own-voice"
    }
}
