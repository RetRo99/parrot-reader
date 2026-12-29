package com.retro99.server.storyteller

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.links.LinkedCopyWriteEntity
import com.retro99.database.api.books.SyncedReadingDatabase
import com.retro99.database.api.books.SyncedReadingEntity
import com.retro99.database.api.links.LinkedCopyWritesDatabase
import com.retro99.database.api.sync.SyncCheckpoint
import com.retro99.database.api.sync.SyncCheckpointDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.api.ServerNetworkClientProvider
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.ServerPosition
import com.retro99.server.storyteller.model.StorytellerAudioTrackApiModel
import com.retro99.server.storyteller.model.StorytellerAudiobookManifestApiModel
import com.retro99.server.storyteller.model.StorytellerLocationsApiModel
import com.retro99.server.storyteller.model.StorytellerLocatorApiModel
import com.retro99.server.storyteller.model.StorytellerPositionApiModel
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.data.SyncBoundedPass
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.data.SyncPullEngine
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StorytellerProgressSyncAdapterTest {
    @Test
    fun `a Storyteller failure is its own issue and never the run's`() {
        val adapter = createAdapter(RecordingAdapterOutbox(emptyList()), RecordingAdapterPositions())
        assertTrue(adapter.isolatesFailures)
        assertEquals("storyteller", adapter.id)
        assertEquals("Storyteller", adapter.label)
    }

    @Test
    fun `one sync sends the latest queued reading instead of an obsolete page`() = runTest {
        val old = positionMutation("old-page", "storyteller-1").copy(
            localGeneration = 1L, state = SyncOutboxEntry.STATE_DISPATCHED,
        )
        val payload = json.decodeFromString<OutboxPositionPayload>(old.payload)
        val newest = old.copy(
            mutationId = "current-page", localGeneration = 2L,
            createdAt = "2026-09-22T10:02:00Z",
            payload = json.encodeToString(payload.copy(position = payload.position.copy(timestamp = 200L, totalProgression = 0.75))),
        )
        val outbox = RecordingAdapterOutbox(listOf(old, newest))
        val client = RecordingNetworkClient(getResult = Ok(StorytellerPositionApiModel(timestamp = 9L)))

        createAdapter(outbox, RecordingAdapterPositions()).execute(client)

        assertEquals(200L, (client.postBody as StorytellerPositionApiModel).timestamp)
        assertTrue(outbox.remainingIds.isEmpty(), "Superseded reading must not remain queued to move the server backwards")
    }

    @Test
    fun acceptedPositionFetchesBeforePushAndDeletesOnlyItsMutation() = runTest {
        val mutation = positionMutation(
            mutationId = "storyteller-position",
            serverId = "storyteller-1",
        )
        val bookmark = unsupportedMutation(
            mutationId = "storyteller-bookmark",
            serverId = "storyteller-1",
        )
        val outbox = RecordingAdapterOutbox(listOf(mutation, bookmark))
        val positions = RecordingAdapterPositions()
        val client = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResult = Ok(StorytellerPositionApiModel(timestamp = 9L)),
            postResult = Ok(Unit),
        )

        val result = createAdapter(outbox, positions).execute(client)

        assertEquals(
            SyncResult.Completed(
                pushedMutationCount = 1,
                pulledChangeCount = 0,
                pendingMutationCount = 0,
            ),
            result,
        )
        assertEquals(
            listOf(
                "GET:/api/v2/books/book-1/positions",
                "POST:/api/v2/books/book-1/positions",
            ),
            client.calls,
        )
        assertEquals(listOf(mutation.mutationId), outbox.deletedIds)
        assertEquals(listOf(bookmark.mutationId), outbox.remainingIds)
        assertEquals(1, positions.remotePositions.size)
    }

    @Test
    fun `closing the player sends an audiobook place to a Storyteller book that has no position yet`() = runTest {
        // Given: the player's place (track 3, no href) queued; Storyteller holds no position yet
        val audiobook = positionMutation("audiobook-place", "storyteller-1", audiobook = true)
        val outbox = RecordingAdapterOutbox(listOf(audiobook))
        val client = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResults = mapOf(
                "/api/v2/books/book-1/positions" to Err(AppError.ApiError(code = 404, message = "No position found")),
                "/api/v2/books/book-1/listen/manifest.json" to Ok(
                    StorytellerAudiobookManifestApiModel(
                        readingOrder = (1..6).map { track ->
                            StorytellerAudioTrackApiModel("storyofpocahontas_0${track}_warner.mp3", "audio/mpeg")
                        },
                    ),
                ),
            ),
        )

        // When: the sync the player asks for on close
        val result = createAdapter(outbox, RecordingAdapterPositions()).execute(
            request = SyncRequest(
                reason = SyncTriggerReason.READER_CHECKPOINT,
                scope = SyncScope.Books(setOf("book-1")),
            ),
            networkClient = client,
        )

        // Then
        assertEquals(SyncResult.Completed(1, 0, 0), result)
        assertEquals(
            listOf(
                "GET:/api/v2/books/book-1/positions",
                "GET:/api/v2/books/book-1/listen/manifest.json",
                "POST:/api/v2/books/book-1/positions",
            ),
            client.calls,
        )
        val locator = (client.postBody as StorytellerPositionApiModel).locator!!
        assertEquals("storyofpocahontas_03_warner.mp3", locator.href)
        assertEquals(2, locator.locations!!.chapterIndex)
        assertEquals(40_000L, locator.locations!!.audioTimestampMs)
        assertTrue(outbox.remainingIds.isEmpty())
    }

    @Test
    fun `an ebook place reaches a Storyteller book that has no position yet`() = runTest {
        // Given
        val ebook = positionMutation("ebook-place", "storyteller-1")
        val outbox = RecordingAdapterOutbox(listOf(ebook))
        val client = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResult = Err(AppError.ApiError(code = 404, message = "No position found")),
        )

        // When
        val result = createAdapter(outbox, RecordingAdapterPositions()).execute(client)

        // Then
        assertEquals(SyncResult.Completed(1, 0, 0), result)
        assertEquals(
            listOf("GET:/api/v2/books/book-1/positions", "POST:/api/v2/books/book-1/positions"),
            client.calls,
        )
        assertEquals("chapter.xhtml", (client.postBody as StorytellerPositionApiModel).locator?.href)
        assertTrue(outbox.remainingIds.isEmpty())
    }

    @Test
    fun `opening a book Storyteller holds no position for completes without one`() = runTest {
        // Given
        val positions = RecordingAdapterPositions()
        val client = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResult = Err(AppError.ApiError(code = 404, message = "No position found")),
        )

        // When
        val result = createAdapter(RecordingAdapterOutbox(emptyList()), positions).execute(
            request = SyncRequest(reason = SyncTriggerReason.BOOK_OPEN, scope = SyncScope.Books(setOf("book-1"))),
            networkClient = client,
        )

        // Then
        assertEquals(SyncResult.Completed(0, 0, 0), result)
        assertTrue(positions.localPositions.isEmpty())
    }

    @Test
    fun bookOpenRefreshesOnlyTheSelectedBookBeforeReaderInitialization() = runTest {
        val outbox = RecordingAdapterOutbox(emptyList())
        val positions = RecordingAdapterPositions()
        val client = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResult = Ok(StorytellerPositionApiModel(timestamp = 9L)),
            postResult = Ok(Unit),
        )

        val result = createAdapter(outbox, positions).execute(
            request = SyncRequest(
                reason = SyncTriggerReason.BOOK_OPEN,
                scope = SyncScope.Books(setOf("book-1")),
            ),
            networkClient = client,
        )

        assertEquals(SyncResult.Completed(0, 0, 0), result)
        assertEquals(listOf("GET:/api/v2/books/book-1/positions"), client.calls)
        assertEquals(1, positions.localPositions.size)
    }

    @Test
    fun `keep this - a newer place further ahead than Storyteller's is sent to it at open`() = runTest {
        // docs/position-ask-backward-spec.md rule 3: this device read later and further, so its place goes out again.
        val outbox = RecordingAdapterOutbox(emptyList())
        val positions = RecordingAdapterPositions(listOf(LocalPlace(totalProgression = 0.9, position = 3600)))
        val client = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResult = Ok(
                StorytellerPositionApiModel(
                    locator = StorytellerLocatorApiModel(
                        href = "chapter.xhtml",
                        locations = StorytellerLocationsApiModel(totalProgression = 0.03, position = 120),
                    ),
                    timestamp = 100L,
                    updatedAt = "2026-09-22T10:00:00Z",
                ),
            ),
            postResult = Ok(Unit),
        )

        createAdapter(outbox, positions).execute(
            request = SyncRequest(reason = SyncTriggerReason.BOOK_OPEN, scope = SyncScope.Books(setOf("book-1"))),
            networkClient = client,
        )

        assertTrue("POST:/api/v2/books/book-1/positions" in client.calls, "calls: ${client.calls}")
        val sent = client.postBody as StorytellerPositionApiModel
        assertEquals(0.9, sent.locator?.locations?.totalProgression)
        assertTrue((sent.timestamp ?: 0L) > 100L, "a fresh delivery time, so Storyteller takes it: ${sent.timestamp}")
        assertTrue(outbox.remainingIds.isEmpty(), "nothing left waiting: ${outbox.remainingIds}")
    }

    @Test
    fun rejectedPositionRemainsDurableAndRecordsRetryFailure() = runTest {
        val mutation = positionMutation(
            mutationId = "retry-position",
            serverId = "storyteller-1",
        )
        val outbox = RecordingAdapterOutbox(listOf(mutation))
        val client = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResult = Ok(StorytellerPositionApiModel(timestamp = 9L)),
            postResult = Err(AppError.NetworkError(IllegalStateException("offline"))),
        )

        val result = createAdapter(outbox, RecordingAdapterPositions()).execute(client)

        assertEquals(
            SyncResult.Completed(
                pushedMutationCount = 0,
                pulledChangeCount = 0,
                pendingMutationCount = 1,
            ),
            result,
        )
        assertTrue(outbox.deletedIds.isEmpty())
        assertEquals(listOf(mutation.mutationId), outbox.failureIds)
        assertEquals(listOf(mutation.mutationId), outbox.remainingIds)
    }

    @Test
    fun selectionIsScopedToServerAndLeavesUnsupportedMutationsDurable() = runTest {
        val serverOne = positionMutation("server-one-position", "storyteller-1")
        val serverTwo = positionMutation("server-two-position", "storyteller-2")
        val bookmark = unsupportedMutation("server-one-bookmark", "storyteller-1")
        val outbox = RecordingAdapterOutbox(listOf(serverOne, serverTwo, bookmark))
        val client = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResult = Ok(StorytellerPositionApiModel(timestamp = 9L)),
            postResult = Ok(Unit),
        )

        createAdapter(outbox, RecordingAdapterPositions()).execute(client)

        assertEquals(listOf(serverOne.mutationId), outbox.deletedIds)
        assertEquals(
            listOf(serverTwo.mutationId, bookmark.mutationId),
            outbox.remainingIds,
        )
    }

    @Test
    fun runtimeDestinationPinsProfileAndDiscoversOnlyAuthenticatedStorytellerServers() = runTest {
        val mutation = positionMutation("runtime-position", "storyteller-1")
        val outbox = RecordingAdapterOutbox(listOf(mutation))
        val positions = RecordingAdapterPositions()
        val storytellerClient = RecordingNetworkClient(
            serverId = "storyteller-1",
            getResult = Ok(StorytellerPositionApiModel(timestamp = 9L)),
            postResult = Ok(Unit),
        )
        val nonStoryteller = serverConfig("audiobookshelf-1", ServerType.Audiobookshelf)
        val storyteller = serverConfig("storyteller-1", ServerType.Storyteller)
        val serverRegistry = TestServerRegistry(
            allServers = listOf(storyteller, nonStoryteller),
            authenticatedServers = listOf(storyteller),
        )
        val clientProvider = RecordingNetworkClientProvider(
            clients = mapOf(storyteller.id to storytellerClient),
        )
        val profileSession = RecordingProfileDatabaseSession()

        val result = createAdapter(
            outbox = outbox,
            positions = positions,
            serverRegistry = serverRegistry,
            networkClientProvider = clientProvider,
            profileDatabaseSession = profileSession,
            userRegistry = TestUserRegistry(activeProfileId = "profile-1"),
        ).execute(SyncRequest())

        assertEquals(
            SyncResult.Completed(
                pushedMutationCount = 1,
                pulledChangeCount = 0,
                pendingMutationCount = 0,
            ),
            result,
        )
        assertEquals(listOf("profile-1"), profileSession.profileIds)
        assertEquals(listOf("storyteller-1"), clientProvider.createdServerIds)
        assertEquals(listOf(mutation.mutationId), outbox.deletedIds)
    }

    private fun createAdapter(
        outbox: RecordingAdapterOutbox,
        positions: RecordingAdapterPositions,
        serverRegistry: ServerRegistry = TestServerRegistry(),
        networkClientProvider: ServerNetworkClientProvider = RecordingNetworkClientProvider(),
        profileDatabaseSession: ProfileDatabaseSession = RecordingProfileDatabaseSession(),
        userRegistry: UserRegistry = TestUserRegistry(),
    ): StorytellerProgressSyncAdapter {
        return StorytellerProgressSyncAdapter(
            syncOutboxPreflight = SyncOutboxPreflight(outbox),
            progressSyncEngine = ProgressSyncEngine(outbox, positions, NoLinkedCopyWrites, NoSyncedReading),
            syncBoundedPass = SyncBoundedPass(
                SyncPullEngine(RecordingCheckpointDatabase()),
            ),
            serverRegistry = serverRegistry,
            networkClientProvider = networkClientProvider,
            profileDatabaseSession = profileDatabaseSession,
            userRegistry = userRegistry,
        )
    }

    private fun serverConfig(id: String, type: ServerType) = ServerConfig(
        id = id,
        name = id,
        type = type,
        baseUrl = "https://$id.example",
        addedAt = 0L,
    )

    private fun positionMutation(
        mutationId: String,
        serverId: String,
        audiobook: Boolean = false,
    ): SyncOutboxEntry {
        val ebookPosition = ServerPosition(
            bookUuid = "book-1",
            serverId = serverId,
            libraryBookId = "library-book-1",
            timestamp = 100L,
            createdAt = "2026-09-22T10:00:00Z",
            updatedAt = "2026-09-22T10:01:00Z",
            locatorHref = "chapter.xhtml",
            locatorType = "application/xhtml+xml",
            locatorTitle = "Chapter 1",
            locatorTarget = 7,
            audioTimestampMs = null,
            chapterIndex = 1,
            progression = 0.25,
            totalChapters = 4,
            totalDurationMs = null,
            totalProgression = 0.25,
            position = 7,
        )
        // What the audiobook player saves: track index and offset, no href.
        val position = if (!audiobook) ebookPosition else ebookPosition.copy(
            locatorHref = null, locatorType = null, locatorTitle = null, locatorTarget = null,
            audioTimestampMs = 40_000L, chapterIndex = 2, totalChapters = 6, position = null,
        )
        return SyncOutboxEntry.new(
            cloudUserId = serverId,
            entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
            entityId = position.bookUuid,
            operation = SyncOutboxEntry.OPERATION_UPSERT,
            payload = json.encodeToString(OutboxPositionPayload(position)),
        ).copy(mutationId = mutationId)
    }

    private fun unsupportedMutation(
        mutationId: String,
        serverId: String,
    ): SyncOutboxEntry {
        return SyncOutboxEntry.new(
            cloudUserId = serverId,
            entityType = SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM,
            entityId = "bookmark-1",
            operation = SyncOutboxEntry.OPERATION_UPSERT,
            payload = "{}",
        ).copy(mutationId = mutationId)
    }

    private companion object {
        val json = Json {
            encodeDefaults = true
        }
    }
}

@Serializable
private data class OutboxPositionPayload(
    val position: ServerPosition,
)

private class RecordingAdapterOutbox(
    initialEntries: List<SyncOutboxEntry>,
) : SyncOutboxDatabase {
    private val entries = initialEntries.toMutableList()
    val deletedIds = mutableListOf<String>()
    val failureIds = mutableListOf<String>()
    val remainingIds: List<String>
        get() = entries.map { entry -> entry.mutationId }

    override suspend fun enqueue(entry: SyncOutboxEntry) {
        entries += entry
    }

    override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit

    override suspend fun getPending(cloudUserId: String): List<SyncOutboxEntry> {
        return entries.filter { entry -> entry.cloudUserId == cloudUserId }
    }

    override suspend fun getEligible(
        cloudUserId: String,
        now: String,
    ): List<SyncOutboxEntry> {
        return getPending(cloudUserId)
    }

    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit

    override suspend fun markDispatched(mutationId: String) {
        update(mutationId) { entry ->
            entry.copy(state = SyncOutboxEntry.STATE_DISPATCHED)
        }
    }

    override suspend fun markConflict(mutationId: String, error: String) = Unit

    override suspend fun delete(mutationId: String) {
        deletedIds += mutationId
        entries.removeAll { entry -> entry.mutationId == mutationId }
    }

    override suspend fun deleteByEntityType(entityType: String) = Unit

    override suspend fun recordFailure(
        mutationId: String,
        nextAttemptAt: String,
        error: String,
    ) {
        failureIds += mutationId
        update(mutationId) { entry ->
            entry.copy(
                attemptCount = entry.attemptCount + 1,
                nextAttemptAt = nextAttemptAt,
                lastError = error,
            )
        }
    }

    override suspend fun coalesce(
        entityType: String,
        entityId: String,
        entry: SyncOutboxEntry,
    ) = Unit

    override suspend fun clearAllData() {
        entries.clear()
    }

    private fun update(
        mutationId: String,
        transform: (SyncOutboxEntry) -> SyncOutboxEntry,
    ) {
        val index = entries.indexOfFirst { entry -> entry.mutationId == mutationId }
        if (index >= 0) entries[index] = transform(entries[index])
    }
}

private class RecordingAdapterPositions(initial: List<PositionEntity> = emptyList()) : PositionDatabase {
    val localPositions = initial.toMutableList()
    val remotePositions = mutableListOf<PositionEntity>()

    override suspend fun applyRemotePositionIfClean(
        position: PositionEntity,
        expectedLocalGeneration: Long?,
        remoteAccountId: String,
        progressEntityIds: Set<String>,
    ): Boolean {
        val stored = getPositionByBookUuid(position.bookUuid)
        if (stored?.localGeneration != expectedLocalGeneration) return false
        upsertPosition(object : PositionEntity by position {
            override val localGeneration = (stored?.localGeneration ?: -1L) + 1L
        })
        deleteRemotePosition(position.bookUuid)
        return true
    }

    override suspend fun deleteRemotePositionIfGeneration(bookUuid: String, expectedLocalGeneration: Long, throughRemoteRevision: Long?): Boolean =
        getPositionByBookUuid(bookUuid)?.localGeneration == expectedLocalGeneration

    override suspend fun upsertPosition(position: PositionEntity) {
        localPositions += position
    }

    override suspend fun upsertPositionWithMutation(
        position: PositionEntity,
        mutation: SyncOutboxEntry,
    ) = Unit

    override suspend fun updateRemoteRevision(
        bookUuid: String,
        remoteRevision: Long,
        expectedLocalGeneration: Long?,
    ) = Unit

    override suspend fun upsertRemotePosition(position: PositionEntity) {
        remotePositions += position
    }

    override suspend fun getRemotePositionByBookUuid(bookUuid: String): PositionEntity? = null

    override suspend fun deleteRemotePosition(bookUuid: String) = Unit

    override suspend fun getPositionByBookUuid(bookUuid: String): PositionEntity? =
        localPositions.lastOrNull { position -> position.bookUuid == bookUuid }

    override suspend fun getAllPositions(): List<PositionEntity> = emptyList()

    override suspend fun deletePosition(bookUuid: String) = Unit

    override fun observePositionByBookUuid(bookUuid: String): Flow<PositionEntity?> = emptyFlow()

    override fun observeAllPositions(): Flow<List<PositionEntity>> = emptyFlow()

    override suspend fun clearAllData() = Unit
}

private class RecordingCheckpointDatabase : SyncCheckpointDatabase {
    override suspend fun getCheckpoint(
        destinationId: String,
        remoteAccountId: String,
    ): SyncCheckpoint? = null

    override suspend fun saveCheckpoint(checkpoint: SyncCheckpoint) = Unit

    override suspend fun clearAllData() = Unit
}

private class RecordingProfileDatabaseSession : ProfileDatabaseSession {
    val profileIds = mutableListOf<String>()

    override suspend fun <T> withProfile(
        localProfileId: String,
        operation: suspend () -> T,
    ): T {
        profileIds += localProfileId
        return operation()
    }
}

private class RecordingNetworkClientProvider(
    private val clients: Map<String, ServerNetworkClient> = emptyMap(),
) : ServerNetworkClientProvider {
    val createdServerIds = mutableListOf<String>()

    override fun create(serverConfig: ServerConfig): ServerNetworkClient {
        createdServerIds += serverConfig.id
        return clients[serverConfig.id]
            ?: error("No test client for ${serverConfig.id}")
    }

    override suspend fun createForServerId(serverId: String): ServerNetworkClient? = null
}

private class TestServerRegistry(
    private val allServers: List<ServerConfig> = emptyList(),
    private val authenticatedServers: List<ServerConfig> = emptyList(),
) : ServerRegistry {
    override fun observeAllServers(): Flow<List<ServerConfig>> = emptyFlow()

    override suspend fun getAllServers(): List<ServerConfig> = allServers

    override suspend fun addServer(
        name: String,
        type: ServerType,
        baseUrl: String,
        instanceIds: List<String>,
    ): ServerConfig = error("Server registry is not used by direct adapter tests")

    override suspend fun addServerWithId(
        id: String,
        name: String,
        type: ServerType,
        baseUrl: String,
    ): ServerConfig = error("Server registry is not used by direct adapter tests")

    override suspend fun updateServer(config: ServerConfig) = Unit

    override suspend fun removeServer(serverId: String) = Unit

    override suspend fun getServer(serverId: String): ServerConfig? = null

    override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = emptyFlow()

    override fun observeAuthState(serverId: String): Flow<ServerAuthState> = emptyFlow()

    override suspend fun isAuthenticated(serverId: String): Boolean = false

    override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = emptyFlow()

    override suspend fun getAuthenticatedServers(): List<ServerConfig> = authenticatedServers

    override suspend fun saveCredentials(credentials: ServerCredentials) = Unit

    override suspend fun getCredentials(serverId: String): ServerCredentials? = null

    override suspend fun clearCredentials(serverId: String) = Unit

    override suspend fun clearAllCredentials() = Unit

    override suspend fun deactivateServer(serverId: String) = Unit
}

private class TestUserRegistry(
    private val activeProfileId: String? = null,
) : UserRegistry {
    override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()

    override suspend fun getAllProfiles(): List<UserProfile> = emptyList()

    override suspend fun createProfile(
        id: String?,
        name: String,
        avatarId: Int?,
    ): UserProfile = error("User registry is not used by direct adapter tests")

    override suspend fun updateProfile(profile: UserProfile) = Unit

    override suspend fun deleteProfile(profileId: String) = Unit

    override suspend fun getProfile(profileId: String): UserProfile? = null

    override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()

    override suspend fun getActiveProfile(): UserProfile? = null

    override fun getActiveProfileId(): String? = activeProfileId

    override suspend fun setActiveProfile(profileId: String) = Unit

    override suspend fun clearActiveProfile() = Unit

    override suspend fun hasProfiles(): Boolean = false

    override fun isProfileActive(): Boolean = false
}

private object NoSyncedReading : SyncedReadingDatabase {
    override fun observeAll(): Flow<List<SyncedReadingEntity>> = emptyFlow()
    override suspend fun record(bookUuid: String, progression: Double, atMillis: Long) = Unit
}

private object NoLinkedCopyWrites : LinkedCopyWritesDatabase {
    override suspend fun replace(write: LinkedCopyWriteEntity, deleteWrittenBefore: String) = Unit

    override suspend fun getWrite(targetKey: String, notBefore: String): LinkedCopyWriteEntity? =
        null

    override suspend fun getWriteForBook(
        bookUuid: String,
        notBefore: String,
    ): LinkedCopyWriteEntity? = null

    override suspend fun setMarker(targetKey: String, marker: String) = Unit
}

/** This device's own reading of book-1, saved at noon. */
private data class LocalPlace(
    override val totalProgression: Double?,
    override val position: Int?,
    override val bookUuid: String = "book-1",
    override val timestamp: Long? = 300L,
    override val observedAt: String? = "2026-09-22T12:00:00Z",
    override val localGeneration: Long = 2L,
) : PositionEntity {
    override val libraryBookId: String? = null
    override val createdAt: String? = observedAt
    override val updatedAt: String? = observedAt
    override val locatorHref: String? = "chapter.xhtml"
    override val locatorType: String? = "application/xhtml+xml"
    override val locatorTitle: String? = null
    override val locatorTarget: Int? = null
    override val audioTimestampMs: Long? = null
    override val chapterIndex: Int? = null
    override val progression: Double? = null
    override val totalChapters: Int? = null
    override val totalDurationMs: Long? = null
}
