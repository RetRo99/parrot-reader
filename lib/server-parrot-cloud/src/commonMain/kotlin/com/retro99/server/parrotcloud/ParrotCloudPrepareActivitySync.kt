package com.retro99.server.parrotcloud

import co.touchlab.kermit.Logger
import com.retro99.base.book.DropboxChapterRef
import com.retro99.base.nowMillis
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.enqueueUpsert
import com.retro99.database.api.sync.pendingIds
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.server.api.DropboxLocalCopy
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.prepareDeviceKind
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Instant

/**
 * Parrot Cloud sync of the prepare activity rows (docs/prepare-smart-plan.md, "How the activity
 * record syncs"). The wire contract of `push_prepare_activity` lives here and in
 * [ParrotCloudPrepareActivityPayload]. Each row has one writer, the device in its key: a pulled
 * row of this device is ignored, and a conflict (an older write of this device) is discarded.
 * A browser (no device word) neither sends nor applies rows.
 */
@Single
class ParrotCloudPrepareActivitySync(
    @Provided private val activity: PrepareActivityDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
    @Provided private val identity: InstallationDeviceIdentity,
    private val dropbox: DropboxBookCheck,
    @Provided private val copies: DropboxLocalCopy,
) {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /** At sign-in (each pass, as reader settings): this phone's library rows of 7 days never sent. */
    suspend fun enqueueUnsynced(cloudUserId: String, nowMs: Long = nowMillis()) {
        identity.prepareDeviceKind() ?: return
        val me = identity.getOrCreate().id
        val pending = syncOutboxDatabase.pendingIds(cloudUserId, SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY)
        activity.getAll()
            .filter { row ->
                row.deviceId == me && row.serverId == LOCAL_SERVER_ID && row.remoteRevision == null &&
                    row.lastActiveAtMs >= nowMs - BACKFILL_MS && row.entityId() !in pending
            }
            .forEach { row ->
                syncOutboxDatabase.enqueueUpsert(SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, row.entityId(), "{}", cloudUserId)
            }
    }

    /** Fills activity entries with the row as it is now; drops those with nothing left to send. */
    suspend fun preparePush(entries: List<SyncOutboxEntry>, nowMs: Long = nowMillis()): List<SyncOutboxEntry> {
        val check = dropbox.forPass()
        return entries.mapNotNull { entry ->
            if (entry.entityType != SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY) return@mapNotNull entry
            val me = identity.getOrCreate().id
            val row = activity.get(me, entry.entityId.substringAfter(':'), LOCAL_SERVER_ID)
                ?.takeIf { entry.entityId == it.entityId() && it.lastActiveAtMs >= nowMs - RETENTION_MS }
            if (row == null) {
                syncOutboxDatabase.delete(entry.mutationId)
                return@mapNotNull null
            }
            entry.copy(payload = dropboxSafe(row, check).toPayloadJson())
        }
    }

    suspend fun onAccepted(entry: SyncOutboxEntry, response: SyncMutationResponse) {
        val revision = response.revision ?: return
        activity.setRemoteRevision(entry.entityId.substringBefore(':'), entry.entityId.substringAfter(':'), LOCAL_SERVER_ID, revision)
    }

    /** The server kept a newer write of this device; this device's row stays, the entry is discarded. */
    suspend fun onConflict(entry: SyncOutboxEntry, response: SyncMutationResponse) = onAccepted(entry, response)

    suspend fun applyRemote(payload: JsonElement, revision: Long?) {
        identity.prepareDeviceKind() ?: return
        val remote = runCatching { json.decodeFromJsonElement<ParrotCloudPrepareActivityPayload>(payload) }.getOrNull() ?: return
        if (remote.deviceId == identity.getOrCreate().id) return
        // An unresolvable chapter_href drops the whole row: a row exists only as "this device is at chapter X" (the entity's
        // chapterHref is not null). An unresolvable `entered` ref drops just that entry; the rest of the row stays.
        val resolved = remote.copy(
            chapterHref = remote.chapterHref?.let { fileOf(remote.cloudBookId, it) ?: return },
            entered = remote.entered.mapNotNull { e -> fileOf(remote.cloudBookId, e.href)?.let { e.copy(href = it) } },
        )
        val row = resolved.toEntity(revision) ?: return
        if (activity.upsertIfNewer(row)) activityLog.i { "applied remote row ${row.deviceKind} ${row.bookId}" }
    }

    /** A Dropbox book's (or its twin's) chapter files go as their place in this phone's reading order, never as paths (QA-BUG-0684). */
    private suspend fun dropboxSafe(row: PrepareActivityEntity, dropbox: DropboxBookCheck): PrepareActivityEntity {
        if (!dropbox.isDropbox(row.bookId)) return row
        val order = copies.readingOrder(row.bookId).orEmpty()
        fun ref(href: String) = DropboxChapterRef.of(href, order) ?: DropboxChapterRef.UNKNOWN
        return row.copy(chapterHref = ref(row.chapterHref), entered = row.entered.map { it.copy(chapterHref = ref(it.chapterHref)) })
    }

    /** The chapter file a pulled Dropbox reference stands for on this phone; null when it stands for none. */
    private suspend fun fileOf(bookId: String, href: String): String? =
        if (!DropboxChapterRef.isRef(href)) href else copies.readingOrder(bookId)?.let { DropboxChapterRef.resolve(href, it) }

    private fun PrepareActivityEntity.toPayloadJson(): String {
        var entries = entered
        while (true) {
            val encoded = json.encodeToString(ParrotCloudPrepareActivityPayload.serializer(), toPayload(entries))
            if (encoded.encodeToByteArray().size <= MAX_PAYLOAD_BYTES || entries.isEmpty()) return encoded
            entries = entries.drop(1)
        }
    }

    private fun PrepareActivityEntity.toPayload(entries: List<PrepareActivityEntry>) = ParrotCloudPrepareActivityPayload(
        deviceId = deviceId,
        cloudBookId = bookId,
        chapterHref = chapterHref,
        lastActiveAt = lastActiveAtMs.iso(),
        lastListenedAt = lastListenedAtMs?.iso(),
        deviceKind = deviceKind,
        voiceKind = voiceKind,
        voiceId = voiceId,
        modelVersion = modelVersion,
        rateHundredths = rateHundredths,
        pitchHundredths = pitchHundredths,
        entered = entries.map { ParrotCloudPrepareActivityPayload.Entered(it.chapterHref, it.enteredAtMs.iso()) },
    )

    private fun ParrotCloudPrepareActivityPayload.toEntity(revision: Long?): PrepareActivityEntity? {
        val lastActive = lastActiveAt.epochMs() ?: return null
        return PrepareActivityEntity(
            deviceId = deviceId,
            bookId = cloudBookId,
            serverId = LOCAL_SERVER_ID,
            chapterHref = chapterHref ?: return null,
            lastActiveAtMs = lastActive,
            lastListenedAtMs = lastListenedAt?.epochMs(),
            deviceKind = deviceKind,
            voiceKind = voiceKind,
            voiceId = voiceId,
            modelVersion = modelVersion,
            rateHundredths = rateHundredths,
            pitchHundredths = pitchHundredths,
            entered = entered.mapNotNull { entry -> entry.at.epochMs()?.let { PrepareActivityEntry(entry.href, it) } },
            remoteRevision = revision,
        )
    }

    private fun Long.iso(): String = Instant.fromEpochMilliseconds(this).toString()

    private fun String.epochMs(): Long? = runCatching { Instant.parse(this).toEpochMilliseconds() }.getOrNull()

    private fun PrepareActivityEntity.entityId() = "$deviceId:$bookId"

    private companion object {
        const val DAY_MS = 24 * 60 * 60_000L
        const val BACKFILL_MS = 7 * DAY_MS
        const val RETENTION_MS = 14 * DAY_MS
        const val MAX_PAYLOAD_BYTES = 4096
    }
}

/** The `push_prepare_activity` payload; the server reads device_id, cloud_book_id and last_active_at. */
@Serializable
internal data class ParrotCloudPrepareActivityPayload(
    @SerialName("device_id") val deviceId: String,
    @SerialName("cloud_book_id") val cloudBookId: String,
    @SerialName("chapter_href") val chapterHref: String? = null,
    @SerialName("last_active_at") val lastActiveAt: String,
    @SerialName("last_listened_at") val lastListenedAt: String? = null,
    @SerialName("device_kind") val deviceKind: String? = null,
    @SerialName("voice_kind") val voiceKind: String? = null,
    @SerialName("voice_id") val voiceId: String? = null,
    @SerialName("model_version") val modelVersion: String? = null,
    @SerialName("rate_hundredths") val rateHundredths: Int? = null,
    @SerialName("pitch_hundredths") val pitchHundredths: Int? = null,
    val entered: List<Entered> = emptyList(),
) {
    @Serializable
    data class Entered(val href: String, val at: String)
}

private val activityLog = Logger.withTag("PrepareActivity")

internal const val PUSH_PREPARE_ACTIVITY_RPC = "push_prepare_activity"

/**
 * Sends library mutations, reader settings and prepare activity each to their own call. The
 * activity call is isolated: when it fails (for example a server without the migration), its
 * mutations come back as retry-later and the other calls' results stand. A row the server
 * rejects for good (see [PERMANENT_ACTIVITY_REJECTIONS]) is dropped.
 */
internal suspend fun pushPartitioned(
    mutations: List<SyncMutationRequest>,
    push: suspend (rpc: String, List<SyncMutationRequest>) -> List<SyncMutationResponse>,
): List<SyncMutationResponse> {
    val (activity, others) = mutations.partition { it.entityType == SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY }
    val (readerSettings, libraryMutations) = others.partition { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS }
    return buildList {
        if (libraryMutations.isNotEmpty()) addAll(push("push_sync_changes", libraryMutations))
        if (readerSettings.isNotEmpty()) addAll(push("push_reader_settings", readerSettings))
        if (activity.isNotEmpty()) {
            addAll(
                try {
                    push(PUSH_PREPARE_ACTIVITY_RPC, activity).map { it.acceptedIfRejectedFor(PERMANENT_ACTIVITY_REJECTIONS, revision = null) }
                        .also { activityLog.i { "pushed ${activity.size}" } }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    activity.map { mutation ->
                        SyncMutationResponse(
                            mutationId = mutation.mutationId,
                            status = "retry_later",
                            revision = null,
                            payload = null,
                            reason = "$PUSH_PREPARE_ACTIVITY_RPC failed: ${error.message}",
                        )
                    }
                },
            )
        }
    }
}

/**
 * Reasons the server will give again for the same mutation: it is dropped, never retried, and the
 * row stays local. A book never backed up has no cloud row (cloud_book_not_owned); other phones
 * could not prepare it anyway, and a write after it is uploaded goes through.
 */
private val PERMANENT_ACTIVITY_REJECTIONS =
    setOf("payload_too_large", "invalid_activity", "cloud_book_not_owned", "unsupported_mutation")
