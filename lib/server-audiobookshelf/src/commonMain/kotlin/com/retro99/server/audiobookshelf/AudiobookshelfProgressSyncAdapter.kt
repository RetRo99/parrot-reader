package com.retro99.server.audiobookshelf

import com.retro99.server.api.SyncJson
import co.touchlab.kermit.Logger
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.books.PositionDatabase
import com.retro99.server.api.EbookReadingOrderSource
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.ServerNetworkClientProvider
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.implementation.source.requeuedOutboxEntry
import com.retro99.sync.data.LocalProgressRequeue
import com.retro99.sync.data.ProgressIdentityResolver
import com.retro99.sync.data.ProgressOutboxCodec
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.data.SyncBoundedPass
import com.retro99.sync.data.SyncDestination
import com.retro99.sync.data.SyncOutboxCapability
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.SyncPhase
import com.retro99.sync.domain.SyncPhaseReporter
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The destination's name in the sync issues (a map by label). */
const val AUDIOBOOKSHELF_SYNC_LABEL = "Audiobookshelf"

@Single(binds = [SyncDestination::class])
class AudiobookshelfProgressSyncAdapter(
    @Provided private val syncOutboxPreflight: SyncOutboxPreflight,
    @Provided private val progressSyncEngine: ProgressSyncEngine,
    @Provided private val syncBoundedPass: SyncBoundedPass,
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val networkClientProvider: ServerNetworkClientProvider,
    @Provided private val profileDatabaseSession: ProfileDatabaseSession,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val booksDatabase: BooksDatabase,
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val ebookReadingOrderSource: EbookReadingOrderSource,
) : SyncDestination {
    // An extra source, not the library's sync (QA-BUG-3908): its trouble shows on its own row and never turns Parrot Cloud's card Failed.
    // No issue was ever stored for it (it was not isolated), so a new stable id loses no saved state.
    override val id = "audiobookshelf"
    override val label = AUDIOBOOKSHELF_SYNC_LABEL
    override val isolatesFailures = true

    private val json = SyncJson

    suspend fun execute(request: SyncRequest): SyncResult? = execute(request) { _, _, _ -> }

    override suspend fun execute(
        request: SyncRequest,
        reportPhase: SyncPhaseReporter,
    ): SyncResult? {
        val profileId = userRegistry.getActiveProfileIdOrDefault()
        return profileDatabaseSession.withProfile(profileId) {
            val servers = serverRegistry.getAuthenticatedServers()
                .filter { server -> server.type == ServerType.Audiobookshelf }
            if (servers.isEmpty()) {
                null
            } else {
                servers.map { server ->
                    try {
                        execute(request, networkClientProvider.create(server), reportPhase)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        SyncResult.Failed(
                            exception.message
                                ?: "Audiobookshelf synchronization failed for ${server.id}",
                        )
                    }
                }.fold(SyncResult.Completed(0, 0, 0), ::combineResults)
            }
        }
    }

    suspend fun execute(
        request: SyncRequest,
        networkClient: com.retro99.server.api.ServerNetworkClient,
        reportPhase: SyncPhaseReporter = { _, _, _ -> },
    ): SyncResult.Completed {
        val transport = AudiobookshelfProgressTransport(
            networkClient = networkClient,
            // The ebook location shape Audiobookshelf stored, so a push writes it back.
            storedEbookLocation = { bookUuid ->
                positionDatabase.getPositionByBookUuid(bookUuid)?.ebookLocationRaw
            },
            readingOrderHrefs = ebookReadingOrderSource::readingOrderHrefs,
            // Each file's length cached with the item, to place a pulled book time in its file.
            trackDurationsMs = { remoteBookId ->
                booksDatabase.getBookByServerAndUuid(networkClient.serverId, remoteBookId)
                    ?.audioTrackDurationsMs
            },
        )
        val capability = SyncOutboxCapability(
            unsupportedEntityTypes = setOf(
                // Links sync through Parrot Cloud only; nothing is written to this server.
                SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK,
                SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION,
                SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM,
                SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
                SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS,
                SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
            ) + SyncOutboxEntry.SHELF_ENTITY_TYPES + SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE,
        )
        val codec = ProgressOutboxCodec { entry ->
            val payload = json.decodeFromString<AudiobookshelfPositionOutboxPayload>(entry.payload)
            val position = payload.position
            ProgressMutation(
                mutationId = entry.mutationId,
                entityId = entry.entityId,
                remoteBookId = position.bookUuid,
                libraryBookId = position.libraryBookId,
                kind = ProgressKind.AUDIO,
                snapshot = position.toProgressSnapshot(),
                baseVersion = entry.baseRevision?.toString(),
                observedAt = entry.createdAt,
            )
        }

        // Rule 3: this device's place, kept over the server's, goes out again (every backend).
        val requeue = LocalProgressRequeue { local, _, baseRevision -> local.requeuedOutboxEntry(baseRevision) }

        if (request.reason == SyncTriggerReason.BOOK_OPEN) {
            reportPhase(SyncPhase.PULLING, 0, null)
            val bookIds = (request.scope as? SyncScope.Books)?.bookIds.orEmpty()
            progressSyncEngine.refreshRemoteBookIds(
                remoteBookIds = bookIds,
                accountId = networkClient.serverId,
                transport = transport,
                identityResolver = ProgressIdentityResolver.Default,
                requeueLocal = requeue,
            )
        } else if (request.scope == SyncScope.All && request.urgency == SyncUrgency.ROUTINE) {
            // No change feed: a whole-library sync (start-up, app resume, network back) reads every place in
            // one request, as Parrot Cloud's pull does, so another device's place shows without opening the book.
            reportPhase(SyncPhase.PULLING, 0, null)
            try {
                transport.fetchAllProgress().values
                    .filter { remote -> booksDatabase.getBookByServerAndUuid(networkClient.serverId, remote.remoteBookId) != null }
                    .forEach { remote ->
                        progressSyncEngine.applyRemote(
                            remote = remote,
                            accountId = networkClient.serverId,
                            identityResolver = ProgressIdentityResolver.Default,
                            requeueLocal = requeue,
                        )
                    }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                // Offline or refused: the pass below still sends this device's places and reports its own failure.
                Logger.w(exception) { "Audiobookshelf progress pull failed" }
            }
        }

        return syncBoundedPass.execute(
            destinationId = networkClient.serverId,
            remoteAccountId = networkClient.serverId,
            batchSize = BATCH_SIZE,
            selectEntries = {
                syncOutboxPreflight.selectEligible(
                    remoteAccountId = networkClient.serverId,
                    maxEntries = BATCH_SIZE,
                    capability = capability,
                )
            },
            refreshProgressEntries = { entries ->
                progressSyncEngine.refreshRemote(
                    entries = entries,
                    accountId = networkClient.serverId,
                    transport = transport,
                    codec = codec,
                    identityResolver = ProgressIdentityResolver.Default,
                    requeueLocal = requeue,
                )
            },
            pushProgressEntries = { entries ->
                val summary = progressSyncEngine.push(
                    entries = entries,
                    transport = transport,
                    codec = codec,
                    identityResolver = ProgressIdentityResolver.Default,
                    requeueLocal = requeue,
                )
                summary.acknowledgedCount + summary.conflictCount
            },
            pushLibraryMutationEntries = { _, _ -> 0 },
            fetchAndApply = { cursor, _, _ ->
                com.retro99.sync.data.SyncPullPage(
                    changeCount = 0,
                    nextCursor = cursor,
                    hasMore = false,
                )
            },
            pendingMutationCount = {
                syncOutboxPreflight.pendingCount(
                    remoteAccountId = networkClient.serverId,
                    capability = capability,
                )
            },
            pullEnabled = false,
            reportPhase = reportPhase,
        )
    }

    private companion object {
        const val BATCH_SIZE = 1

        fun combineResults(first: SyncResult, second: SyncResult): SyncResult {
            if (first is SyncResult.Failed) return first
            if (second is SyncResult.Failed) return second
            if (first is SyncResult.Offline || second is SyncResult.Offline) {
                val pendingCount = listOf(first, second)
                    .sumOf { result ->
                        when (result) {
                            is SyncResult.Offline -> result.pendingMutationCount
                            is SyncResult.Completed -> result.pendingMutationCount
                            else -> 0
                        }
                    }
                return SyncResult.Offline(pendingCount)
            }
            if (first is SyncResult.Completed && second is SyncResult.Completed) {
                return SyncResult.Completed(
                    pushedMutationCount = first.pushedMutationCount + second.pushedMutationCount,
                    pulledChangeCount = first.pulledChangeCount + second.pulledChangeCount,
                    pendingMutationCount = first.pendingMutationCount + second.pendingMutationCount,
                )
            }
            return if (first is SyncResult.Completed) first else second
        }
    }
}

@Serializable
private data class AudiobookshelfPositionOutboxPayload(
    val position: com.retro99.server.api.ServerPosition,
)
