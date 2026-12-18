package com.retro99.server.kosync

import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.epub.api.EpubXPointerConverter
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.LocalReadingPositionMutation
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.SyncJson
import com.retro99.sync.data.LocalProgressRequeue
import com.retro99.sync.data.ProgressIdentityResolver
import com.retro99.sync.data.ProgressOutboxCodec
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.data.SyncBoundedPass
import com.retro99.sync.data.SyncDestination
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.data.SyncPullPage
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.SyncPhase
import com.retro99.sync.domain.SyncPhaseReporter
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import kotlin.time.Clock
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import co.touchlab.kermit.Logger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.retro99.sync.data.ProgressDestinationScope
import com.retro99.database.api.books.PositionEntity
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * KOReader sync as one more destination of the shared progress engine. For each signed-in account:
 * - **open** ([SyncTriggerReason.BOOK_OPEN] for books): the server's place for each book is fetched and handed to
 *   [ProgressSyncEngine.applyRemote], which applies the reading-position rules and leaves a place to ask about as the
 *   remote baseline the open-book prompt reads. Nothing is pulled by any other request.
 * - **close, background and the rest**: the queued places go out, except while reading ([SyncTriggerReason.ROUTINE_PROGRESS],
 *   [SyncTriggerReason.LOCAL_CHANGE] fire on every page). A place the server could not take stays queued and is retried.
 * A failed fetch is an error and changes nothing: "nothing found" is only the server's own empty answer.
 */
@Single(binds = [SyncDestination::class])
class KosyncProgressSyncAdapter(
    @Provided private val syncOutboxPreflight: SyncOutboxPreflight,
    @Provided private val progressSyncEngine: ProgressSyncEngine,
    @Provided private val syncBoundedPass: SyncBoundedPass,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val profileDatabaseSession: ProfileDatabaseSession,
    @Provided private val userRegistry: UserRegistry,
    private val apis: KosyncApiProvider,
    @Provided private val locator: KosyncBookLocator,
    @Provided private val converter: EpubXPointerConverter,
    private val chapterShares: KosyncChapterShares,
    @Provided private val installationDeviceIdentity: InstallationDeviceIdentity,
    private val issues: KosyncIssues,
) : SyncDestination {

    override val id = "kosync"
    override val label = KOSYNC_LABEL

    override val isolatesFailures = true

    /** The clock "last synced" is written with; tests set it. */
    internal var clockMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() }

    /** When each account's last exchange was written, so a close does not rewrite the server list every time. */
    private val lastWritten = mutableMapOf<String, Long>()

    /** How long opening a book waits for KOReader; a slower answer is applied when it arrives. Tests shorten it. */
    internal var openWaitMillis = OPEN_WAIT_MILLIS

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onIssue(listener: (String?) -> Unit) {
        issues.listen(listener)
        // An issue belongs to an account: when the last one is removed, nothing is left to report.
        background.launch {
            serverRegistry.observeAuthenticatedServers()
                .map { servers -> servers.any { it.type == ServerType.Kosync && it.enabled } }
                .distinctUntilChanged()
                .collect { hasAccount -> if (!hasAccount) issues.report(null) }
        }
    }

    /** The saved login a server last refused, per account: when it differs the held places are tried again at once. */
    private val refusedLogin = mutableMapOf<String, Int>()

    /** Null: no account, or nothing was exchanged with the server (so nothing is learned about its health). */
    override suspend fun execute(request: SyncRequest, reportPhase: SyncPhaseReporter): SyncResult? {
        val profileId = userRegistry.getActiveProfileIdOrDefault()
        val servers = serverRegistry.getAuthenticatedServers().filter { it.type == ServerType.Kosync && it.enabled }
        if (servers.isEmpty()) {
            issues.report(null)
            return null
        }
        suspend fun run(server: ServerConfig): SyncResult? = try {
            if (request.reason == SyncTriggerReason.BOOK_OPEN) {
                open(server, request, reportPhase, profileId)
            } else {
                profileDatabaseSession.withProfile(profileId) { executeFor(server, request, reportPhase) }
            }.also { if (it is SyncResult.Completed) markExchanged(server) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            SyncResult.Failed(error.message ?: "KOReader sync failed for ${server.name}")
        }
        // Opening a book waits for every account at once: one wait in all, not one per account.
        val results = if (request.reason == SyncTriggerReason.BOOK_OPEN) {
            coroutineScope { servers.map { server -> async { run(server) } }.awaitAll() }
        } else {
            servers.map { server -> run(server) }
        }
        return results.filterNotNull().reduceOrNull(::combine)
    }

    /** The server took or gave a place: "Last synced" on the settings screen and the book page. At most once a minute per account. */
    private suspend fun markExchanged(server: ServerConfig) {
        val now = clockMillis()
        val last = lastWritten[server.id]
        if (last != null && now - last < LAST_WRITE_GAP_MILLIS) return
        lastWritten[server.id] = now
        try {
            // Read again: the person may have switched auto sync since this run began.
            serverRegistry.getServer(server.id)?.let { serverRegistry.updateServer(it.copy(lastConnectedAt = now)) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.withTag("KosyncSync").w(error) { "Could not write the last exchange of ${server.name}" }
        }
    }

    private class Session(val transport: KosyncProgressTransport, val books: PassBooks, val requeue: LocalProgressRequeue, val login: Int)

    private suspend fun session(server: ServerConfig): Session? {
        val credentials = serverRegistry.getCredentials(server.id) ?: return null
        val identity = installationDeviceIdentity.getOrCreate()
        val books = PassBooks()
        val transport = KosyncProgressTransport(
            api = apis.create(server.baseUrl),
            auth = KosyncAuth(credentials.username, credentials.accessToken),
            books = books,
            mapper = KosyncProgressMapper(converter, chapterShares),
            serverId = server.id,
            device = KosyncDevice(name = identity.name?.let { "Parrot ($it)" } ?: "Parrot", id = identity.id),
        )
        val requeue = LocalProgressRequeue { local, accountId, _ ->
            local.takeIf { it.isOwnEbookPlace() }?.toKosyncOutboxEntry(accountId)
        }
        return Session(transport, books, requeue, "${credentials.username}:${credentials.accessToken}".hashCode())
    }

    /**
     * Pull on open, waiting at most [openWaitMillis] for the server. A slower answer does not hold the book: it opens at the
     * place it has, and the fetch carries on in the background and goes through the same rules when it arrives (moved if
     * the place is clean, otherwise left as the question the next open asks).
     */
    private suspend fun open(server: ServerConfig, request: SyncRequest, reportPhase: SyncPhaseReporter, profileId: String): SyncResult? {
        val session = session(server) ?: return SyncResult.NotAuthenticated
        reportPhase(SyncPhase.PULLING, 0, null)
        val bookIds = (request.scope as? SyncScope.Books)?.bookIds.orEmpty()
        // The fetch holds no lock (a slow server must not hold the profile); only applying the answer pins the profile.
        val pull = background.async {
            try {
                val located = bookIds.mapNotNull { locator.locate(it) }
                located.forEach { session.books.byDocument[it.documentId] = it.book }
                val fetched = session.transport.fetchProgress(located.map { it.documentId }.toSet())
                profileDatabaseSession.withProfile(profileId) {
                    fetched.values.forEach { remote ->
                        progressSyncEngine.applyRemote(
                            remote = remote,
                            accountId = server.id,
                            identityResolver = ProgressIdentityResolver.Default,
                            requeueLocal = session.requeue,
                            destination = SCOPE,
                        )
                    }
                }
                Pulled.Done(fetched.size, asked = located.size)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Pulled.Trouble(error)
            }
        }
        // Real time on a real dispatcher: the wait is a promise to the person, not a unit of the caller's clock.
        val outcome = withContext(Dispatchers.Default) { withTimeoutOrNull(openWaitMillis) { pull.await() } }
        if (outcome == null) {
            // Gave up waiting: nothing is learned yet. When the answer does come, trouble in it is reported, never dropped.
            issues.waitBegan()
            background.launch {
                val late = try { pull.await() } finally { issues.waitEnded() }
                (late as? Pulled.Trouble)?.let { reportLate(it.error, server) }
            }
            return null
        }
        return when (outcome) {
            // No book here has a KOReader document: nobody was asked, so nothing was learned about the server.
            is Pulled.Done -> if (outcome.asked == 0) null else SyncResult.Completed(0, outcome.fetched, 0)
            is Pulled.Trouble -> if (outcome.error is KosyncTransportException) failure(outcome.error, server)
            else SyncResult.Failed(outcome.error.message ?: "KOReader sync failed for ${server.name}")
        }
    }

    private sealed interface Pulled {
        data class Done(val fetched: Int, val asked: Int) : Pulled
        data class Trouble(val error: Exception) : Pulled
    }

    private fun reportLate(error: Exception, server: ServerConfig) {
        val message = "KOReader sync: " + ((error as? KosyncTransportException)?.error?.describe() ?: error.message ?: "failed for ${server.name}")
        issues.report(message)
        Logger.withTag("KosyncSync").w(error) { "A late KOReader answer for ${server.name} failed: $message" }
    }

    private suspend fun executeFor(server: ServerConfig, request: SyncRequest, reportPhase: SyncPhaseReporter): SyncResult? {
        // A page turn asks nothing of the account: not even its login is read.
        if (request.reason in WHILE_READING) return null
        val session = session(server) ?: return SyncResult.NotAuthenticated
        return try {
            push(server, session, reportPhase)
        } catch (error: KosyncTransportException) {
            failure(error, server)
        }
    }

    private suspend fun failure(error: KosyncTransportException, server: ServerConfig): SyncResult =
        if (error.error is KosyncError.Unreachable) SyncResult.Offline(pending(server)) else SyncResult.Failed("KOReader sync: ${error.error.describe()}")

    /**
     * Sends the queue. The answer says what the server showed: [SyncResult.Offline] when it could not be reached,
     * [SyncResult.Failed] when it refused a place, [SyncResult.Completed] when it took one, and null when nothing was exchanged
     * (no place was due), because that says nothing about the server.
     */
    private suspend fun push(server: ServerConfig, session: Session, reportPhase: SyncPhaseReporter): SyncResult? {
        val transport = session.transport
        val books = session.books
        val requeue = session.requeue
        // Places held for a refused login go out again at once when the login is not the one that was refused.
        if (refusedLogin[server.id] != session.login) releaseHeldPlaces(server)
        val documentOf = mutableMapOf<String, String>()
        val codec = ProgressOutboxCodec { entry ->
            val mutation = SyncJson.decodeFromString<LocalReadingPositionMutation>(entry.payload)
            ProgressMutation(
                mutationId = entry.mutationId,
                entityId = entry.entityId,
                remoteBookId = documentOf.getValue(entry.entityId),
                libraryBookId = null,
                kind = ProgressKind.EBOOK,
                snapshot = mutation.position.toSnapshot(),
                baseVersion = null,
                observedAt = entry.createdAt,
                sourceDevice = mutation.sourceDevice?.let { ProgressSourceDevice(it.id, it.name) },
            )
        }
        val completed = syncBoundedPass.execute(
            destinationId = server.id,
            remoteAccountId = server.id,
            batchSize = BATCH_SIZE,
            selectEntries = {
                syncOutboxPreflight.selectEligible(server.id, BATCH_SIZE).mapNotNull { queued ->
                    val entry = current(queued, server) ?: return@mapNotNull null
                    val located = locator.locate(entry.entityId)
                    if (located == null) {
                        // No EPUB or PDF file here: it can never be sent. The next page turn queues a new row.
                        syncOutboxDatabase.delete(entry.mutationId)
                        null
                    } else {
                        books.byDocument[located.documentId] = located.book
                        documentOf[entry.entityId] = located.documentId
                        entry
                    }
                }
            },
            pushProgressEntries = { entries ->
                val summary = progressSyncEngine.push(entries, transport, codec, ProgressIdentityResolver.Default, requeueLocal = requeue, destination = SCOPE)
                summary.acknowledgedCount + summary.conflictCount
            },
            pushLibraryMutationEntries = { _, _ -> 0 },
            fetchAndApply = { cursor, _, _ -> SyncPullPage(changeCount = 0, nextCursor = cursor, hasMore = false) },
            pendingMutationCount = { pending(server) },
            pullEnabled = false,
            reportPhase = reportPhase,
        )
        val refusal = transport.lastRejection
        if (refusal == KosyncProgressTransport.SIGN_IN_AGAIN) refusedLogin[server.id] = session.login
        else if (completed.pushedMutationCount > 0) refusedLogin.remove(server.id)
        return when {
            transport.unreachable -> SyncResult.Offline(completed.pendingMutationCount)
            refusal != null -> SyncResult.Failed(refusal)
            completed.pushedMutationCount > 0 -> completed
            else -> null
        }
    }

    private suspend fun releaseHeldPlaces(server: ServerConfig) {
        val now = Clock.System.now().toString()
        syncOutboxDatabase.getPending(server.id)
            .filter { it.lastError == KosyncProgressTransport.SIGN_IN_AGAIN }
            .forEach { syncOutboxDatabase.recordFailure(it.mutationId, now, KosyncProgressTransport.SIGN_IN_AGAIN) }
    }

    /**
     * The row to send for [queued], or null. A place stored since the row was queued by something that queues nothing here
     * (a choice at the open-book prompt, a place taken from another device) has moved past it: the row is dropped, and
     * replaced by the stored place when that is the person's own, so a stale place never overwrites a chosen one.
     */
    private suspend fun current(queued: SyncOutboxEntry, server: ServerConfig): SyncOutboxEntry? {
        val stored = positionDatabase.getPositionByBookUuid(queued.entityId) ?: return queued
        if (stored.localGeneration <= queued.localGeneration) return queued
        syncOutboxDatabase.delete(queued.mutationId)
        if (!stored.isOwnEbookPlace()) return null
        // Coalesced: a row the mirror queued for this place meanwhile is replaced, never sent beside it.
        return stored.toKosyncOutboxEntry(server.id).keepingHoldOf(listOf(queued)).also { syncOutboxDatabase.coalesce(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, queued.entityId, it) }
    }

    private suspend fun pending(server: ServerConfig): Int = syncOutboxPreflight.pendingCount(server.id)

    private class PassBooks : KosyncBookSource {
        val byDocument = mutableMapOf<String, KosyncBook>()
        override suspend fun find(documentId: String): KosyncBook? = byDocument[documentId]
    }

    private companion object {
        /** One GET or PUT per book, so a handful: the books read since the last pass. */
        const val BATCH_SIZE = 8

        const val OPEN_WAIT_MILLIS = 3_000L

        const val LAST_WRITE_GAP_MILLIS = 60_000L

        /**
         * KOReader sync sends only its own queue (the unassigned rows are Parrot Cloud's, bound at its next sync, and for a
         * KOReader-only reader never sent), and it owns only the baselines it wrote.
         */
        val SCOPE = ProgressDestinationScope(
            countsUnassignedRows = false,
            ownsBaseline = { baseline: PositionEntity -> baseline.sourceDeviceId?.startsWith(KosyncProgressTransport.KOSYNC_DEVICE_ID_PREFIX) == true },
        )

        /** Fired on every page turn: the place goes out when the book is closed or the app goes to the background. */
        val WHILE_READING = setOf(SyncTriggerReason.ROUTINE_PROGRESS, SyncTriggerReason.LOCAL_CHANGE)

        fun combine(first: SyncResult, second: SyncResult): SyncResult = when {
            first is SyncResult.Failed -> first
            second is SyncResult.Failed -> second
            first is SyncResult.Offline || second is SyncResult.Offline -> SyncResult.Offline(pendingOf(first) + pendingOf(second))
            first is SyncResult.Completed && second is SyncResult.Completed -> SyncResult.Completed(
                first.pushedMutationCount + second.pushedMutationCount,
                first.pulledChangeCount + second.pulledChangeCount,
                first.pendingMutationCount + second.pendingMutationCount,
            )
            else -> first
        }

        fun pendingOf(result: SyncResult): Int = when (result) {
            is SyncResult.Offline -> result.pendingMutationCount
            is SyncResult.Completed -> result.pendingMutationCount
            else -> 0
        }
    }
}

private fun ServerPosition.toSnapshot() = ProgressSnapshot(
    timestamp = timestamp,
    createdAt = createdAt,
    updatedAt = updatedAt,
    locator = ProgressLocator(locatorHref, locatorType, locatorTitle, locatorTarget, cssSelector),
    audioTimestampMs = null,
    chapterIndex = chapterIndex,
    progression = progression,
    totalChapters = totalChapters,
    totalDurationMs = null,
    totalProgression = totalProgression,
    position = position,
)

/** What the person is told: no key, no address. */
internal fun KosyncError.describe(): String = when (this) {
    KosyncError.Unauthorized -> "sign in again, the server refused the saved login"
    is KosyncError.Unreachable -> if (isCertificate) "server certificate not trusted" else "server not reachable${status?.let { " (error $it)" }.orEmpty()}"
    is KosyncError.ServerError -> "server error $status"
    is KosyncError.InvalidRequest -> "the server refused the request (${code ?: 403})"
    is KosyncError.BadServer -> if (reason == KosyncBadServer.Redirected) movedText(location) else "the address is not a KOReader sync server ($status)"
    KosyncError.UserExists, KosyncError.RegistrationClosed -> "unexpected answer from the server"
}
