package com.retro99.server.kosync

import com.retro99.epub.api.TextQuote
import com.retro99.epub.api.XPointerRung
import com.retro99.sync.domain.ProgressChangePage
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.ProgressSyncTransport
import com.retro99.sync.domain.ProgressTransportCapabilities
import com.retro99.sync.domain.RemoteProgressSnapshot
import kotlin.time.Instant

/** A pull or a probe the server refused or could not answer. The message never holds the key. */
class KosyncTransportException(val error: KosyncError) : IllegalStateException("KOReader sync request failed: $error")

/** A pulled place with what the engine's snapshot cannot carry. */
data class KosyncPulledPosition(
    val remote: RemoteProgressSnapshot,
    /** How far an EPUB pointer was followed; null for a PDF. */
    val rung: XPointerRung?,
    /** KOReader's own layout share: for display ("about 62%"), never for comparing with Parrot's. */
    val kosyncPercentage: Double,
    val quote: TextQuote?,
    val raw: KosyncRemoteProgress,
)

/**
 * Kosync as a progress-only destination. Remote ids are KOReader document ids (partial MD5);
 * [books] says which book on this device each one is, and is how a file path reaches the mapper.
 */
class KosyncProgressTransport(
    private val api: KosyncApi,
    private val auth: KosyncAuth,
    private val books: KosyncBookSource,
    private val mapper: KosyncProgressMapper,
    private val serverId: String,
    private val device: KosyncDevice,
) : ProgressSyncTransport {

    /** True once a push of this pass could not reach the server: the pass is an outage, not a failure. */
    var unreachable = false
        private set

    /** The last reason a push of this pass was refused or could not be made (never holds the key); null when none was. */
    var lastRejection: String? = null
        private set

    override val capabilities = ProgressTransportCapabilities(
        supportsBatching = false,
        maxBatchSize = 1,
        supportsConditionalWrites = false,
        supportsIdempotency = false,
        supportsChangeFeed = false,
        supportsRemoteFetch = true,
    )

    override suspend fun fetchProgress(remoteBookIds: Set<String>): Map<String, RemoteProgressSnapshot> =
        fetchPositions(remoteBookIds).mapValues { (_, pulled) -> pulled.remote }

    /** One GET per document that is a book here. A document with nothing stored, or nothing usable, is left out. */
    suspend fun fetchPositions(remoteBookIds: Set<String>): Map<String, KosyncPulledPosition> {
        val found = mutableMapOf<String, KosyncPulledPosition>()
        for (documentId in remoteBookIds) {
            val book = books.find(documentId) ?: continue
            val remote = when (val result = api.getProgress(auth, documentId)) {
                is KosyncResult.Failure -> throw KosyncTransportException(result.error)
                is KosyncResult.Success -> result.value ?: continue
            }
            // Echo guard: a place this install wrote is not news (KOReader ignores its own the same way).
            if (remote.deviceId == device.id) continue
            val incoming = mapper.toParrot(book, remote)
            val snapshot = incoming.snapshot ?: continue
            val seconds = remote.timestamp
            val iso = seconds?.let { Instant.fromEpochSeconds(it).toString() }
            found[documentId] = KosyncPulledPosition(
                remote = RemoteProgressSnapshot(
                    entityId = book.entityId,
                    remoteBookId = documentId,
                    libraryBookId = book.libraryBookId,
                    kind = ProgressKind.EBOOK,
                    snapshot = snapshot.copy(timestamp = seconds?.let { it * 1000 }, createdAt = iso, updatedAt = iso),
                    version = null,
                    observedAt = iso,
                    // Echo detection: the server's write time plus who wrote it.
                    marker = seconds?.let { time -> listOfNotNull(time.toString(), remote.deviceId).joinToString(":") },
                    // Tagged, so the shared baseline row says which destination wrote it (ProgressDestinationScope.ownsBaseline).
                    sourceDevice = ProgressSourceDevice(KOSYNC_DEVICE_ID_PREFIX + remote.deviceId.orEmpty(), remote.device),
                ),
                rung = incoming.rung,
                kosyncPercentage = incoming.kosyncPercentage,
                quote = incoming.quote,
                raw = remote,
            )
        }
        return found
    }

    override suspend fun fetchChanges(cursor: String?, limit: Int): ProgressChangePage {
        throw UnsupportedOperationException("A kosync server exposes no progress change feed")
    }

    override suspend fun pushProgress(mutations: List<ProgressMutation>): List<ProgressPushResult> =
        mutations.map { mutation ->
            // Each try against a server that does not answer costs its whole timeout: after one, the rest wait for the next pass.
            if (unreachable) rejected(mutation, "KOReader sync: server not reachable", report = false) else push(mutation)
        }

    private suspend fun push(mutation: ProgressMutation): ProgressPushResult {
        if (mutation.kind != ProgressKind.EBOOK) return rejected(mutation, "KOReader sync carries no audiobook places", permanent = true)
        val book = books.find(mutation.remoteBookId)
            ?: return rejected(mutation, "KOReader sync: this is not a book Parrot can match to a KOReader document", permanent = true)
        val out = when (val mapped = mapper.toKosync(book, mutation.snapshot)) {
            is KosyncOutgoing.Unmappable -> return when (mapped.reason) {
                KosyncUnmappable.NoPlace -> rejected(mutation, "KOReader sync: the place has no chapter or page", permanent = true)
                KosyncUnmappable.NotInBook -> rejected(mutation, "KOReader sync: the chapter is not in the book", permanent = true)
                KosyncUnmappable.NoFile -> rejected(mutation, "KOReader sync: the book's file is not on this device", retryAfterMillis = RETRY_AFTER_MILLIS)
                KosyncUnmappable.FileUnreadable -> rejected(mutation, "KOReader sync: the book's file could not be read", retryAfterMillis = RETRY_AFTER_MILLIS)
            }
            is KosyncOutgoing.Ready -> mapped
        }
        val put = KosyncPutProgress(mutation.remoteBookId, out.progress, out.percentage, device.name, device.id)
        return when (val result = api.putProgress(auth, put)) {
            // No version: the engine writes a version into the place's remoteRevision, which is Parrot Cloud's base revision.
            is KosyncResult.Success -> ProgressPushResult.Accepted(mutation.mutationId, version = null)
            is KosyncResult.Failure -> failed(mutation, result.error)
        }
    }

    private fun failed(mutation: ProgressMutation, error: KosyncError): ProgressPushResult = when (error) {
        // The person's to fix: the place stays queued, and goes out after the login is fixed (the adapter releases the wait then).
        KosyncError.Unauthorized -> rejected(mutation, SIGN_IN_AGAIN, retryAfterMillis = AUTH_RETRY_AFTER_MILLIS)
        is KosyncError.InvalidRequest -> rejected(mutation, "KOReader sync: the server refused the request (${error.code ?: 403})", permanent = true)
        KosyncError.UserExists, KosyncError.RegistrationClosed -> rejected(mutation, "KOReader sync: unexpected answer $error", permanent = true)
        is KosyncError.Unreachable -> {
            unreachable = true
            rejected(mutation, "KOReader sync: ${error.describe()}", report = false)
        }
        is KosyncError.ServerError -> rejected(mutation, "KOReader sync: server error ${error.status}")
        is KosyncError.BadServer -> if (error.reason == KosyncBadServer.Redirected) {
            rejected(mutation, "KOReader sync: ${movedText(error.location)}", retryAfterMillis = BAD_SERVER_RETRY_AFTER_MILLIS)
        } else rejected(mutation, "KOReader sync: the address is not a KOReader sync server (${error.status})", retryAfterMillis = BAD_SERVER_RETRY_AFTER_MILLIS)
    }

    private fun rejected(
        mutation: ProgressMutation,
        reason: String,
        permanent: Boolean = false,
        retryAfterMillis: Long? = null,
        report: Boolean = true,
    ): ProgressPushResult.Rejected {
        if (report) lastRejection = reason
        return ProgressPushResult.Rejected(mutation.mutationId, reason, retryAfterMillis, permanent)
    }

    companion object {
        /** Prefix of the source device id on a place pulled from KOReader sync: KOReader's `device_id` follows it. */
        const val KOSYNC_DEVICE_ID_PREFIX = com.retro99.server.api.KOSYNC_SOURCE_DEVICE_PREFIX

        /** What a place waits with while the server refuses the saved login. */
        const val SIGN_IN_AGAIN = "KOReader sync: sign in again, the server refused the saved login"

        /** A refused login is tried again this late, or at once when the login changes. */
        const val AUTH_RETRY_AFTER_MILLIS = 10L * 60 * 1000

        /** How long a mutation waits when the book's file is missing or unreadable. */
        const val RETRY_AFTER_MILLIS = 5L * 60 * 1000

        /** How long a mutation waits when the address does not answer like a kosync server. */
        const val BAD_SERVER_RETRY_AFTER_MILLIS = 15L * 60 * 1000
    }
}
