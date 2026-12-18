package com.retro99.server.parrotcloud

import com.retro99.server.api.DropboxReadingPositionMutation
import com.retro99.server.api.LocalReadingPositionMutation
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.SyncJson
import com.retro99.server.parrotcloud.prefs.AppPreferenceSync
import com.retro99.server.parrotcloud.prefs.AppPreferenceSyncPolicy
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncPhaseReporter
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressSyncTransport
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.data.ProgressIdentity
import com.retro99.sync.data.ProgressIdentityResolver
import com.retro99.sync.data.ProgressOutboxCodec
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.data.LibraryMutationSyncEngine
import com.retro99.sync.data.LibraryBookSyncApplier
import com.retro99.sync.data.SyncPass
import com.retro99.sync.data.SyncExecutionContext
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.data.SyncOutboxCapability
import com.retro99.sync.data.BookReferences
import com.retro99.sync.data.BookStanding
import com.retro99.sync.data.LIBRARY_BOOK_STILL_NOT_FOUND
import com.retro99.sync.data.PayloadBookReferences
import com.retro99.sync.data.SyncBoundedPass
import com.retro99.sync.data.holdingBookIds
import com.retro99.sync.data.LIBRARY_BOOK_NOT_FOUND
import com.retro99.sync.data.placeLibraryBookId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [SyncPass::class])
class ParrotCloudSyncAdapter(
    @Provided private val syncOutboxPreflight: SyncOutboxPreflight,
    @Provided private val libraryBooksDatabase: LibraryBooksDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
    @Provided private val positionDatabase: com.retro99.database.api.books.PositionDatabase,
    @Provided private val libraryMutationTransport: LibraryMutationSyncTransport,
    @Provided private val progressTransport: ProgressSyncTransport,
    @Provided private val progressSyncEngine: ProgressSyncEngine,
    @Provided private val libraryMutationSyncEngine: LibraryMutationSyncEngine,
    @Provided private val syncBoundedPass: SyncBoundedPass,
    @Provided private val syncPageAdapter: ParrotCloudSyncPageAdapter,
    @Provided private val libraryMutationApplier: ParrotCloudLibraryMutationApplier,
    @Provided private val libraryBookSyncApplier: LibraryBookSyncApplier,
    @Provided private val bookFileChangeApplier: ParrotCloudBookFileChangeApplier,
    @Provided private val contentNoticeChangeApplier: ParrotCloudContentNoticeChangeApplier,
    @Provided private val readingSessionSyncService: ParrotCloudReadingSessionSyncService,
    @Provided private val readingSessionChangeApplier: ParrotCloudReadingSessionChangeApplier,
    private val bookLinkSync: ParrotCloudBookLinkSync,
    private val readerSettingsSync: ParrotCloudReaderSettingsSync,
    private val appPreferenceSync: AppPreferenceSync,
    private val savedItemSync: ParrotCloudSavedItemSync,
    private val prepareActivitySync: ParrotCloudPrepareActivitySync,
    private val shelvesSync: ParrotCloudShelvesSync,
    private val bookOverrideSync: ParrotCloudBookOverrideSync,
    private val penStrokeSync: ParrotCloudPenStrokeSync,
    private val dropboxBookScrubber: DropboxBookScrubber,
    private val dropboxPlaces: DropboxPlaces,
) : SyncPass {
    private val outboxCapability = SyncOutboxCapability.All

    /** Where each kind keeps the library book it names: the outbox row for a reading place, the item or stroke row for the rest. */
    private val bookReferences = object : BookReferences {
        override suspend fun libraryBookOf(entry: SyncOutboxEntry): String? =
            PayloadBookReferences.libraryBookOf(entry)
                ?: savedItemSync.libraryBookOf(entry)
                ?: penStrokeSync.libraryBookOf(entry)

        override suspend fun placeToSend(libraryBookId: String, accountId: String): SyncOutboxEntry? =
            positionDatabase.getPositionByBookUuid(libraryBookId)
                ?.let { local -> requeueLocalProgress.entry(local, accountId, local.remoteRevision) }
                ?.copy(cloudUserId = accountId)

        override suspend fun standingOf(libraryBookId: String): BookStanding {
            val book = libraryBooksDatabase.getLibraryBookById(libraryBookId)
            return when {
                book == null || book.deletedAt != null -> BookStanding.GONE
                book.remoteRevision == null -> BookStanding.NEVER_SENT
                else -> BookStanding.SENT
            }
        }
    }

    private val json = SyncJson

    override suspend fun execute(
        request: SyncRequest,
        context: SyncExecutionContext,
        reportPhase: SyncPhaseReporter,
    ): SyncResult {
        return synchronizeProfile(context, reportPhase)
    }

    private suspend fun synchronizeProfile(
        context: SyncExecutionContext,
        reportPhase: SyncPhaseReporter,
    ): SyncResult {
        val cloudUserId = context.remoteAccountId
        val profile = context.localProfileId
        readerSettingsSync.discardWithheldDefinitions(cloudUserId, appPreferenceSync.withheldDefinitionNames(profile))
        // Backfill-style sweep: enqueue every local reading session recorded
        // since the last sweep before the pass drains the outbox.
        readingSessionSyncService.enqueueNewSessions(cloudUserId)
        // Preserved reading conflicts that are not conflicts: same place on both sides, or this
        // device's own earlier upload. They are settled here, before the pass drains the outbox.
        val preserved = syncOutboxDatabase.getPendingIncludingUnassigned(cloudUserId).filter {
            it.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
                it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED
        }
        progressSyncEngine.reopenSelfConflicts(
            com.retro99.database.api.sync.dropAgreedProgressConflicts(syncOutboxDatabase, positionDatabase, preserved)
                .mapNotNull { it.toCloudReadingPositionEntry() },
            progressCodec,
        )
        // Older preserved rows of kinds the server now settles on a resend (outbox-tail).
        syncOutboxDatabase.reopenPreservedNonProgressConflicts(cloudUserId)
        // Saved items Parrot Cloud has never had (migrated bookmarks) join the same pass.
        savedItemSync.enqueueUnsynced(cloudUserId)
        // So are this phone's recent prepare activity rows that never reached it.
        prepareActivitySync.enqueueUnsynced(cloudUserId)
        // Whose pen ink this phone holds is settled before the pass pulls: pulled strokes belong to this account.
        penStrokeSync.adoptAccount(cloudUserId)
        return syncBoundedPass.execute(
            destinationId = PARROT_CLOUD_SERVER_ID,
            remoteAccountId = cloudUserId,
            batchSize = SYNC_BATCH_SIZE,
            selectEntries = {
                // Pull first so an existing cloud value is not overwritten by
                // a legacy local row that has never had a remote revision.
                readerSettingsSync.enqueueUnsynced(cloudUserId, appPreferenceSync.withheldDefinitionNames(profile))
                // App preferences, per-book choices and pronunciation fixes changed since the last pass.
                appPreferenceSync.reconcile(cloudUserId)
                // Shelves and tags made or changed since the last pass (and all of them the first time).
                shelvesSync.enqueueUnsynced(cloudUserId)
                // Edited book details saved since the last pass (and all of them the first time).
                bookOverrideSync.enqueueUnsynced(cloudUserId)
                // Pen strokes drawn or never uploaded (and all of them the first time).
                penStrokeSync.enqueueUnsynced(cloudUserId)
                syncOutboxPreflight.selectEligible(
                    remoteAccountId = cloudUserId,
                    maxEntries = SYNC_BATCH_SIZE,
                    capability = outboxCapability,
                    bookOf = bookReferences,
                )
            },
            pushProgressEntries = ::pushProgressMutations,
            pushLibraryMutationEntries = { entries, cursor ->
                pushLibraryMutations(cloudUserId, profile, entries, cursor ?: "0")
            },
            fetchAndApply = { cursor, limit, reportApplying ->
                // The page's preference rows are applied together, after its other changes: one reconcile for the page.
                val preferenceRows = mutableListOf<Pair<JsonElement, Long>>()
                val readingOrders = HashMap<String, List<String>?>()
                val liveBookIds = mutableSetOf<String>()
                val page = syncPageAdapter.fetchPage(
                    cursor = cursor ?: "0",
                    limit = limit,
                    reportApplying = reportApplying,
                    onLibraryMutationChange = { change ->
                        val payload = json.decodeFromString<JsonElement>(change.payload)
                        val revision = change.revision
                        if (change.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS && revision != null && payload.isAppPreferenceRow()) {
                            preferenceRows += payload to revision
                        } else {
                            applyRemoteChange(
                                entityType = change.entityType,
                                payload = payload,
                                operation = change.operation,
                                revision = revision,
                                cloudUserId = cloudUserId,
                                readingOrders = readingOrders,
                                liveBookIds = liveBookIds,
                            )
                        }
                    },
                    onProgressChange = { remote ->
                        applyRemoteProgress(remote, cloudUserId, readingOrders)
                    },
                )
                if (preferenceRows.isNotEmpty()) appPreferenceSync.applyRemoteBatch(preferenceRows, cloudUserId)
                syncOutboxPreflight.reviveRefusedChangesForBooks(cloudUserId, liveBookIds, bookReferences)
                page
            },
            pendingMutationCount = {
                syncOutboxPreflight.pendingCount(cloudUserId, outboxCapability)
            },
            reportPhase = reportPhase,
        )
    }

    private suspend fun pushProgressMutations(
        entries: List<SyncOutboxEntry>,
    ): Int = pushParrotCloudProgress(entries, syncOutboxDatabase, libraryBooksDatabase, json) { cloudEntries ->
        val summary = progressSyncEngine.push(
            entries = cloudEntries,
            transport = progressTransport,
            codec = progressCodec,
            identityResolver = parrotProgressIdentityResolver(),
            requeueLocal = requeueLocalProgress,
        )
        summary.acknowledgedCount + summary.conflictCount
    }

    /**
     * For a page that is closing (web): the push this adapter's next pass would send for each
     * book's newest reading place, as one ready request, or null when there is none. It changes
     * nothing in the outbox, so the next pass sends the same mutation ids, and the server answers
     * those from its record of the first delivery. Call inside the engine's pinned context.
     */
    suspend fun closingProgressPush(remoteAccountId: String): ParrotCloudReadyRequest? {
        val mutations = syncOutboxDatabase.getPendingIncludingUnassigned(remoteAccountId)
            .progressReadyToSendAlone()
            .mapNotNull { it.toCloudReadingPositionEntry() }
            .map(progressCodec::decode)
        return (progressTransport as? ParrotCloudProgressTransport)?.readyPush(mutations)
    }

    private val progressCodec = parrotProgressCodec(json)

    private suspend fun SyncOutboxEntry.toCloudReadingPositionEntry(): SyncOutboxEntry? =
        cloudReadingPositionEntry(json, libraryBooksDatabase)

    private suspend fun pushLibraryMutations(
        cloudUserId: String,
        profile: String,
        entries: List<SyncOutboxEntry>,
        cursor: String,
    ): Int {
        if (entries.isEmpty()) return 0
        // Drain more than one batch per pass so a large reading-session
        // backfill does not trickle out at one batch per sync request.
        var pushedCount = 0
        var chunk = entries.filterLibraryMutationChannelEntries()
        val attemptedMutationIds = mutableSetOf<String>()
        var chunkCount = 0
        while (chunk.isNotEmpty() && chunkCount < MAX_LIBRARY_PUSH_CHUNKS) {
            val unattempted = chunk.filter { entry -> entry.mutationId !in attemptedMutationIds }
            // A duplicate response can change book IDs and replace queued link snapshots.
            // Resolve book identities before sending other mutations from this snapshot.
            val batch = unattempted.libraryMutationBatch()
            batch.forEach { entry -> attemptedMutationIds.add(entry.mutationId) }
            // Saved items carry only their id in the outbox; send each item's current row.
            // A Dropbox book's title and author never leave the device, whichever kind names it.
            val fresh = dropboxBookScrubber.scrub(
                penStrokeSync.preparePush(
                    bookOverrideSync.preparePush(
                        shelvesSync.preparePush(
                            prepareActivitySync.preparePush(savedItemSync.preparePush(batch)),
                        ),
                    ),
                ),
            )
            val freshChunk = readerSettingsSync.preparePush(fresh)
            if (freshChunk.isEmpty()) break
            val summary = libraryMutationSyncEngine.push(
                entries = freshChunk,
                transport = libraryMutationTransport,
                cursor = cursor,
                applier = libraryMutationApplier,
                preparePartition = { prepareSourceSettingsForWire(it, profile) },
            )
            pushedCount += summary.acknowledgedCount + summary.conflictCount
            chunkCount++
            if (chunkCount >= MAX_LIBRARY_PUSH_CHUNKS) break
            syncOutboxPreflight.bindUnassignedMutations(cloudUserId)
            chunk = syncOutboxPreflight.selectEligible(
                remoteAccountId = cloudUserId,
                maxEntries = SYNC_BATCH_SIZE,
                capability = outboxCapability,
                bookOf = bookReferences,
            ).filterLibraryMutationChannelEntries()
        }
        return pushedCount
    }

    /** The actual settings RPC follows other awaited RPCs. Nothing may wait after the last ownership check. */
    private suspend fun prepareSourceSettingsForWire(entries: List<SyncOutboxEntry>, profile: String): List<SyncOutboxEntry> {
        var outgoing = entries
        while (outgoing.any { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS }) {
            val ready = readerSettingsSync.preparePush(outgoing, appPreferenceSync.withheldDefinitionNames(profile))
            if (ready.size == outgoing.size) return ready
            // Discarding a queued setting can suspend. Recheck anything that may still be sent.
            outgoing = ready
        }
        return outgoing
    }

    private suspend fun applyRemoteProgress(
        remote: com.retro99.sync.domain.RemoteProgressSnapshot,
        cloudUserId: String,
        readingOrders: MutableMap<String, List<String>?>,
    ) {
        progressSyncEngine.applyRemote(
            remote = dropboxPlaces.onPull(remote, readingOrders),
            accountId = cloudUserId,
            identityResolver = parrotProgressIdentityResolver(),
            requeueLocal = requeueLocalProgress,
        )
    }

    /** Rule 3: this device's place, kept over the cloud's, goes out again. */
    private val requeueLocalProgress = parrotRequeueLocalProgress(json)

    private suspend fun applyRemoteChange(
        entityType: String,
        payload: JsonElement,
        operation: String,
        revision: Long?,
        cloudUserId: String,
        readingOrders: MutableMap<String, List<String>?>,
        liveBookIds: MutableSet<String>,
    ) {
        when (entityType) {
            SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK -> {
                val book = json.decodeFromJsonElement<ParrotCloudBookPayload>(payload)
                val snapshot = book.toSyncLibraryBookSnapshot(revision)
                libraryBookSyncApplier.applyRemote(snapshot)
                if (snapshot.deletedAt == null && snapshot.remoteRevision != null) {
                    liveBookIds += snapshot.libraryBookId.lowercase()
                }
            }

            ENTITY_TYPE_BOOK_FILE -> bookFileChangeApplier.apply(payload)
            ENTITY_TYPE_CONTENT_NOTICE -> contentNoticeChangeApplier.apply(payload, operation, revision)
            SyncOutboxEntry.ENTITY_TYPE_READING_SESSION -> readingSessionChangeApplier.apply(payload, cloudUserId)
            SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK -> bookLinkSync.applyRemoteLink(payload)
            SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION ->
                bookLinkSync.applyRemoteDecision(payload)
            SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM -> savedItemSync.applyRemote(payload, readingOrders)
            SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY -> prepareActivitySync.applyRemote(payload, revision)
            SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS -> revision?.let {
                if (payload.isAppPreferenceRow()) appPreferenceSync.applyRemote(payload, it, cloudUserId)
                else readerSettingsSync.applyRemote(payload, it, cloudUserId)
            }
            in SyncOutboxEntry.SHELF_ENTITY_TYPES -> shelvesSync.applyRemote(entityType, payload, revision, cloudUserId)
            SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE -> bookOverrideSync.applyRemote(payload, revision, cloudUserId)
            SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE -> penStrokeSync.applyRemote(payload, revision)
        }
    }

    private fun JsonElement.isAppPreferenceRow(): Boolean =
        (this as? kotlinx.serialization.json.JsonObject)?.get("setting_key")
            ?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.content
            ?.startsWith(AppPreferenceSyncPolicy.ROW_PREFIX) == true

    private companion object {
        const val SYNC_BATCH_SIZE = 50
        const val MAX_LIBRARY_PUSH_CHUNKS = 5
        const val ENTITY_TYPE_BOOK_FILE = "book_file"
        const val ENTITY_TYPE_CONTENT_NOTICE = "blocked_file_notice"
    }
}

/**
 * Library-mutation channel membership mirrors the split in SyncBoundedPass:
 * everything except reading_position, which must stay on the progress channel
 * because it needs the progress engine's payload conversion, book linking and
 * latest-snapshot collapsing. Feeding progress entries to the library-mutation
 * engine would also poison their mutation ids on the server with responses
 * that the progress channel can never replay past.
 */
internal fun List<SyncOutboxEntry>.filterLibraryMutationChannelEntries(): List<SyncOutboxEntry> {
    return filter { entry -> entry.entityType != SyncOutboxEntry.ENTITY_TYPE_READING_POSITION }
}

internal fun LocalReadingPositionMutation.toParrotCloudReadingPositionPayload(
    libraryBookId: String,
): ParrotCloudReadingPositionPayload {
    return ParrotCloudReadingPositionPayload(
        libraryBookId = libraryBookId,
        position = position.copy(
            bookUuid = bookUuid,
            serverId = PARROT_CLOUD_SERVER_ID,
            libraryBookId = libraryBookId,
        ),
        sourceDevice = sourceDevice?.let { device ->
            ParrotCloudSourceDevice(id = device.id, name = device.name)
        },
    )
}

/**
 * The reading rows a pass would push now, chosen without a pass: each book's newest pending or
 * dispatched one (SyncOutboxPreflight.selectEligible's rule). A place whose book's upsert is still queued and can go
 * (SyncBookDependency.holdingBookIds) is left out: a pass sends the book first, and the server keeps its first answer to a
 * mutation id, so a place sent before its book would be refused for good. So is one the server already refused for a missing
 * book: it needs a new id, which only a pass gives it. A book that is refused for good or keeps failing holds nothing.
 */
internal fun List<SyncOutboxEntry>.progressReadyToSendAlone(): List<SyncOutboxEntry> {
    val holding = holdingBookIds()
    return withIndex()
        .filter { (_, entry) ->
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
                entry.state in setOf(SyncOutboxEntry.STATE_PENDING, SyncOutboxEntry.STATE_DISPATCHED) &&
                entry.lastError != LIBRARY_BOOK_NOT_FOUND &&
                entry.lastError != LIBRARY_BOOK_STILL_NOT_FOUND &&
                entry.placeLibraryBookId()?.lowercase() !in holding
        }
        .groupBy { it.value.entityId }
        .values
        .map { writes -> writes.maxWith(compareBy({ it.value.localGeneration }, { it.index })).value }
}

internal fun parrotProgressCodec(json: Json): ProgressOutboxCodec = ProgressOutboxCodec { entry ->
    entry.dropboxMutationOrNull(json)?.let { dropbox -> return@ProgressOutboxCodec dropbox.toProgressMutation(entry) }
    val payload = json.decodeFromString<ParrotCloudReadingPositionPayload>(entry.payload)
    ProgressMutation(
        mutationId = entry.mutationId,
        entityId = entry.entityId,
        remoteBookId = payload.libraryBookId,
        libraryBookId = payload.libraryBookId,
        kind = ProgressKind.EBOOK,
        snapshot = payload.position.toProgressSyncSnapshot(),
        baseVersion = entry.baseRevision?.toString(),
        observedAt = entry.createdAt,
        sourceDevice = payload.sourceDevice?.let { device ->
            com.retro99.sync.domain.ProgressSourceDevice(
                id = device.id,
                name = device.name,
            )
        },
    )
}

internal fun parrotProgressIdentityResolver() = ProgressIdentityResolver { remote ->
    // Parrot Cloud positions are keyed by the library book id, which is also the
    // local position's book_uuid.
    // A Dropbox book's place has no library book id (its id is the book key).
    val bookId = remote.libraryBookId ?: remote.entityId ?: remote.remoteBookId
    ProgressIdentity(localBookUuid = bookId, libraryBookId = remote.libraryBookId)
}

/** Rule 3: this device's place, kept over the cloud's, goes out again. */
internal fun parrotRequeueLocalProgress(json: Json) = com.retro99.sync.data.LocalProgressRequeue { local, _, baseRevision ->
    if (local.isDropboxPlace()) {
        val place = local.toCloudServerPosition(local.bookUuid).copy(libraryBookId = null)
        return@LocalProgressRequeue SyncOutboxEntry.new(
            entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
            entityId = local.bookUuid,
            operation = SyncOutboxEntry.OPERATION_UPSERT,
            payload = json.encodeToString(
                DropboxReadingPositionMutation(
                    bookKey = local.bookUuid,
                    position = place,
                    sourceDevice = place.sourceDeviceId?.let { SourceDeviceIdentity(id = it, name = place.deviceName) },
                ),
            ),
            baseRevision = baseRevision,
        )
    }
    val position = local.toCloudServerPosition(local.bookUuid).copy(
        serverId = PARROT_CLOUD_SERVER_ID,
        libraryBookId = local.bookUuid,
    )
    SyncOutboxEntry.new(
        entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
        entityId = local.bookUuid,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = json.encodeToString(
            ParrotCloudReadingPositionPayload(local.bookUuid, position, position.toCloudSourceDevice()),
        ),
        baseRevision = baseRevision,
    )
}
