package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.Ok
import com.retro99.database.api.books.ExpectedPositionConflict
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.audiobookshelf.model.AudiobookshelfMediaProgressApiModel
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.data.SyncBoundedPass
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.data.SyncPullEngine
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** docs/position-ask-backward-spec.md rule 3 through the real adapter: "keep this" reaches Audiobookshelf. */
class AudiobookshelfKeepThisTest {

    @Test
    fun `keep this - a newer place further on than Audiobookshelf's is sent to it at open`() = runTest {
        val outbox = Outbox()
        val positions = Positions(Listening(bookTimeMs = 20_000_000L))
        val client = RecordingNetworkClient(
            getResult = Ok(
                AudiobookshelfMediaProgressApiModel(
                    libraryItemId = "book-1",
                    duration = 36_000.0,
                    progress = 19_000.0 / 36_000.0,
                    currentTime = 19_000.0, // 1,000 s behind, read an hour earlier
                    lastUpdate = 1_791_968_400_000L,
                ),
            ),
            patchResult = Ok(Unit),
        )
        val adapter = AudiobookshelfProgressSyncAdapter(
            syncOutboxPreflight = SyncOutboxPreflight(outbox),
            progressSyncEngine = ProgressSyncEngine(outbox, positions, unused(), unused()),
            syncBoundedPass = SyncBoundedPass(SyncPullEngine(unused())),
            serverRegistry = unused(),
            networkClientProvider = unused(),
            profileDatabaseSession = unused(),
            userRegistry = unused(),
            booksDatabase = unused(),
            positionDatabase = positions,
            ebookReadingOrderSource = unused(),
        )

        adapter.execute(
            SyncRequest(reason = SyncTriggerReason.BOOK_OPEN, scope = SyncScope.Books(setOf("book-1"))),
            client,
        )

        assertTrue("PATCH:/api/me/progress/book-1" in client.calls, "calls: ${client.calls}")
        val sent = client.patchBody as AudiobookshelfMediaProgressApiModel
        assertEquals(20_000.0, sent.currentTime)
        assertTrue(outbox.entries.isEmpty(), "nothing left waiting: ${outbox.entries.map { it.mutationId }}")
    }
}

/** Collaborators this path never needs (or only asks for something absent): every call answers null. */
internal inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
    when (method.name) {
        "toString" -> "unused ${T::class.simpleName}"
        "hashCode" -> 0
        "equals" -> false
        else -> null
    }
} as T

/** This device's listening of a ten-hour, single-file audiobook, an hour after Audiobookshelf's. */
internal data class Listening(
    override val bookTimeMs: Long?,
    override val localGeneration: Long = 2L,
) : PositionEntity {
    override val bookUuid = "book-1"
    override val libraryBookId: String? = null
    override val timestamp: Long? = 1_791_972_000_000L
    override val observedAt: String? = "2026-10-14T10:00:00Z"
    override val createdAt: String? = observedAt
    override val updatedAt: String? = observedAt
    override val locatorHref: String? = null
    override val locatorType: String? = null
    override val locatorTitle: String? = null
    override val locatorTarget: Int? = null
    override val audioTimestampMs: Long? = bookTimeMs
    override val chapterIndex: Int? = 0
    override val progression: Double? = null
    override val totalChapters: Int? = 1
    override val totalDurationMs: Long? = 36_000_000L
    override val totalProgression: Double? = bookTimeMs?.let { it / 36_000_000.0 }
    override val position: Int? = null
}

internal class Outbox : SyncOutboxDatabase {
    val entries = mutableListOf<SyncOutboxEntry>()
    override suspend fun enqueue(entry: SyncOutboxEntry) { entries += entry }
    override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
    override suspend fun getPending(cloudUserId: String) = entries.filter { it.cloudUserId == cloudUserId }
    override suspend fun getEligible(cloudUserId: String, now: String) = getPending(cloudUserId)
    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
    override suspend fun markDispatched(mutationId: String) = update(mutationId) { it.copy(state = SyncOutboxEntry.STATE_DISPATCHED) }
    override suspend fun markConflict(mutationId: String, error: String) =
        update(mutationId) { it.copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED) }
    override suspend fun delete(mutationId: String) { entries.removeAll { it.mutationId == mutationId } }
    override suspend fun deleteByEntityType(entityType: String) = Unit
    override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) = Unit
    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = Unit
    override suspend fun clearAllData() = entries.clear()
    private fun update(mutationId: String, change: (SyncOutboxEntry) -> SyncOutboxEntry) {
        entries.replaceAll { if (it.mutationId == mutationId) change(it) else it }
    }
}

internal class Positions(local: PositionEntity) : PositionDatabase {
    private val local = mutableListOf(local)
    var remote: PositionEntity? = null
        private set
    override suspend fun upsertPosition(position: PositionEntity) { local += position }
    override suspend fun upsertPositionWithMutation(position: PositionEntity, mutation: SyncOutboxEntry) = Unit
    override suspend fun resolvePositionConflict(
        position: PositionEntity, mutation: SyncOutboxEntry?, expectedLocalGeneration: Long, destinationId: String?,
        expectedPositions: ExpectedPositionConflict?,
    ) = false
    override suspend fun updateRemoteRevision(bookUuid: String, remoteRevision: Long, expectedLocalGeneration: Long?) = Unit
    override suspend fun upsertRemotePosition(position: PositionEntity) { remote = position }
    override suspend fun getRemotePositionByBookUuid(bookUuid: String) = remote
    override suspend fun deleteRemotePosition(bookUuid: String) { remote = null }
    override suspend fun applyRemotePositionIfClean(
        position: PositionEntity, expectedLocalGeneration: Long?, remoteAccountId: String, progressEntityIds: Set<String>,
    ) = false
    override suspend fun deleteRemotePositionIfGeneration(bookUuid: String, expectedLocalGeneration: Long, throughRemoteRevision: Long?): Boolean {
        remote = null
        return true
    }
    override suspend fun getPositionByBookUuid(bookUuid: String) = local.lastOrNull { it.bookUuid == bookUuid }
    override suspend fun getAllPositions() = local.toList()
    override suspend fun deletePosition(bookUuid: String) = Unit
    override fun observePositionByBookUuid(bookUuid: String): Flow<PositionEntity?> = emptyFlow()
    override fun observeAllPositions(): Flow<List<PositionEntity>> = emptyFlow()
    override suspend fun clearAllData() = Unit
}
