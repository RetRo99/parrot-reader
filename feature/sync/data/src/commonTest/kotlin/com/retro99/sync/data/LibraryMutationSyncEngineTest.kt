package com.retro99.sync.data

import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.BookIdentityRepair
import com.retro99.sync.domain.LibraryBookMerger
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.SyncChangePage
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryMutationSyncEngineTest {

    @Test
    fun acceptedRejectedAndOmittedResultsKeepDistinctDurableStates() = runTest {
        val accepted = entry("accepted")
        val rejected = entry("rejected")
        val omitted = entry("omitted")
        val outbox = RecordingLibraryMutationOutbox()
        val transport = RecordingLibraryMutationTransport(
            responses = listOf(
                SyncMutationResponse(
                    mutationId = accepted.mutationId,
                    status = "accepted",
                    revision = 12L,
                    payload = null,
                    reason = null,
                ),
                SyncMutationResponse(
                    mutationId = rejected.mutationId,
                    status = "rate_limited",
                    revision = null,
                    payload = null,
                    reason = "try later",
                    retryAfterMillis = 5_000L,
                ),
            ),
        )
        val applier = RecordingLibraryMutationApplier()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), { _, _ -> false })

        val summary = engine.push(
            entries = listOf(accepted, rejected, omitted),
            transport = transport,
            cursor = "opaque-cursor",
            applier = applier,
        )

        assertEquals(1, summary.acknowledgedCount)
        assertEquals(1, summary.retryCount)
        assertEquals(1, summary.unresolvedCount)
        assertEquals(
            listOf(accepted.mutationId, rejected.mutationId, omitted.mutationId),
            outbox.dispatchedIds,
        )
        assertEquals(listOf(accepted.mutationId), outbox.deletedIds)
        assertEquals(listOf(rejected.mutationId), outbox.failureIds)
        assertEquals(listOf(accepted.mutationId), applier.acceptedIds)
        assertEquals(
            listOf(accepted.mutationId, rejected.mutationId, omitted.mutationId),
            transport.receivedMutationIds,
        )
        assertEquals("opaque-cursor", transport.receivedCursor)
    }

    @Test
    fun `a duplicate saves the server book - merges into it and resolves the entry`() = runTest {
        // Given
        val duplicate = entry("duplicate")
        val outbox = RecordingLibraryMutationOutbox()
        val merger = RecordingMerger()
        val transport = RecordingLibraryMutationTransport(
            responses = listOf(
                SyncMutationResponse(
                    mutationId = duplicate.mutationId,
                    status = "duplicate",
                    revision = null,
                    payload = """{"library_book_id":"existing-book"}""",
                    reason = null,
                    existingBookId = "existing-book",
                ),
            ),
        )
        val applier = RecordingLibraryMutationApplier()
        val engine = LibraryMutationSyncEngine(outbox, merger, { _, _ -> false })

        // When
        val summary = engine.push(
            entries = listOf(duplicate),
            transport = transport,
            cursor = null,
            applier = applier,
        )

        // Then
        assertEquals(listOf(duplicate.mutationId), applier.duplicateIds)
        assertEquals(listOf(duplicate.entityId to "existing-book"), merger.merges)
        assertEquals(listOf(duplicate.mutationId), outbox.deletedIds)
        assertEquals(1, summary.acknowledgedCount)
    }

    @Test
    fun `a conflict the applier resolves leaves the outbox instead of being preserved`() =
        runTest {
            // Given
            val resolved = entry("resolved")
            val preserved = entry("preserved")
            val outbox = RecordingLibraryMutationOutbox()
            val transport = RecordingLibraryMutationTransport(
                responses = listOf(resolved, preserved).map { entry ->
                    SyncMutationResponse(
                        mutationId = entry.mutationId,
                        status = "conflict",
                        revision = 3L,
                        payload = "{}",
                        reason = null,
                    )
                },
            )
            val applier = RecordingLibraryMutationApplier(
                discardedConflictIds = setOf(resolved.mutationId),
            )
            val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), { _, _ -> false })

            // When
            val summary = engine.push(
                entries = listOf(resolved, preserved),
                transport = transport,
                cursor = null,
                applier = applier,
            )

            // Then
            assertEquals(listOf(resolved.mutationId), outbox.deletedIds)
            assertEquals(listOf(preserved.mutationId), outbox.conflictIds)
            assertEquals(2, summary.conflictCount)
        }

    @Test
    fun `an id mismatch is repaired once and the old upsert leaves the outbox`() = runTest {
        val rejected = entry("mismatch")
        val outbox = RecordingLibraryMutationOutbox()
        val repair = RecordingRepair(result = true)
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), repair)

        val summary = engine.push(
            entries = listOf(rejected),
            transport = RecordingLibraryMutationTransport(listOf(rejection(rejected, "library_book_id_mismatch"))),
            cursor = null,
            applier = RecordingLibraryMutationApplier(),
        )

        assertEquals(listOf(rejected.entityId to "library_book_id_mismatch"), repair.calls)
        assertEquals(listOf(rejected.mutationId), outbox.deletedIds)
        assertEquals(emptyList(), outbox.failureIds)
        assertEquals(1, summary.retryCount)
    }

    @Test
    fun `a decision Parrot Cloud rejects as invalid leaves the outbox instead of retrying forever`() = runTest {
        val rejected = entry("decision").copy(
            entityType = SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION,
            entityId = "epub:a|library:b",
        )
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), RecordingRepair(result = true))

        engine.push(
            entries = listOf(rejected),
            transport = RecordingLibraryMutationTransport(listOf(rejection(rejected, "invalid_link_decision"))),
            cursor = null,
            applier = RecordingLibraryMutationApplier(),
        )

        assertEquals(listOf(rejected.mutationId), outbox.deletedIds)
        assertEquals(emptyList(), outbox.failureIds)
    }

    @Test
    fun `a mismatch that cannot be repaired keeps the entry and backs off instead of looping`() = runTest {
        val rejected = entry("stuck")
        val outbox = RecordingLibraryMutationOutbox()
        val repair = RecordingRepair(result = false)
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), repair)

        val summary = engine.push(
            entries = listOf(rejected),
            transport = RecordingLibraryMutationTransport(listOf(rejection(rejected, "library_book_id_mismatch"))),
            cursor = null,
            applier = RecordingLibraryMutationApplier(),
        )

        assertEquals(1, repair.calls.size)
        assertEquals(emptyList(), outbox.deletedIds)
        assertEquals(listOf(rejected.mutationId), outbox.failureIds)
        assertEquals(1, summary.retryCount)
    }

    @Test
    fun `a mismatch that stays unrepairable stops retrying after the cap and needs attention`() = runTest {
        val rejected = entry("capped").copy(attemptCount = LibraryMutationSyncEngine.MAX_IDENTITY_REPAIR_ATTEMPTS - 1)
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), RecordingRepair(result = false))

        engine.push(
            entries = listOf(rejected),
            transport = RecordingLibraryMutationTransport(listOf(rejection(rejected, "library_book_id_mismatch"))),
            cursor = null,
            applier = RecordingLibraryMutationApplier(),
        )

        assertEquals(listOf(rejected.mutationId), outbox.conflictIds, "marked as needing attention")
        assertEquals(emptyList(), outbox.failureIds, "no further retry is scheduled")
        assertEquals(emptyList(), outbox.deletedIds, "the book's upsert is kept for the person to see")
    }

    @Test
    fun `an unrepairable mismatch below the cap still backs off`() = runTest {
        val rejected = entry("below-cap").copy(attemptCount = LibraryMutationSyncEngine.MAX_IDENTITY_REPAIR_ATTEMPTS - 2)
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), RecordingRepair(result = false))

        engine.push(
            entries = listOf(rejected),
            transport = RecordingLibraryMutationTransport(listOf(rejection(rejected, "book_identity_required"))),
            cursor = null,
            applier = RecordingLibraryMutationApplier(),
        )

        assertEquals(listOf(rejected.mutationId), outbox.failureIds)
        assertEquals(emptyList(), outbox.conflictIds)
    }

    @Test
    fun `a missing fingerprint is repaired and the entry is replaced`() = runTest {
        val rejected = entry("no-hash")
        val outbox = RecordingLibraryMutationOutbox()
        val repair = RecordingRepair(result = true)
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), repair)

        engine.push(
            entries = listOf(rejected),
            transport = RecordingLibraryMutationTransport(listOf(rejection(rejected, "book_identity_required"))),
            cursor = null,
            applier = RecordingLibraryMutationApplier(),
        )

        assertEquals(listOf(rejected.entityId to "book_identity_required"), repair.calls)
        assertEquals(listOf(rejected.mutationId), outbox.deletedIds)
    }

    @Test
    fun `a repair that throws loses nothing`() = runTest {
        val rejected = entry("throws")
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger()) { _, _ -> error("disk gone") }

        engine.push(
            entries = listOf(rejected),
            transport = RecordingLibraryMutationTransport(listOf(rejection(rejected, "library_book_id_mismatch"))),
            cursor = null,
            applier = RecordingLibraryMutationApplier(),
        )

        assertEquals(emptyList(), outbox.deletedIds)
        assertEquals(listOf(rejected.mutationId), outbox.failureIds)
    }

    @Test
    fun `only a library book upsert is repaired`() = runTest {
        val other = entry("saved").copy(entityType = SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM)
        val outbox = RecordingLibraryMutationOutbox()
        val repair = RecordingRepair(result = true)
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), repair)

        engine.push(
            entries = listOf(other),
            transport = RecordingLibraryMutationTransport(listOf(rejection(other, "library_book_id_mismatch"))),
            cursor = null,
            applier = RecordingLibraryMutationApplier(),
        )

        assertEquals(emptyList(), repair.calls)
        assertEquals(listOf(other.mutationId), outbox.failureIds)
    }

    @Test
    fun `a create that hits a deleted book is sent again on the server revision`() = runTest {
        val create = entry("revive")
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), { _, _ -> false })

        val summary = engine.push(
            entries = listOf(create),
            transport = RecordingLibraryMutationTransport(
                listOf(SyncMutationResponse(create.mutationId, "conflict", revision = 7L, payload = "{}", reason = null)),
            ),
            cursor = null,
            applier = RecordingLibraryMutationApplier(
                discardedConflictIds = setOf(create.mutationId),
                revivalBases = mapOf(create.mutationId to 7L),
            ),
        )

        assertEquals(listOf(create.mutationId to 7L), outbox.rebasedIds)
        assertEquals(emptyList(), outbox.deletedIds)
        assertEquals(listOf(create.mutationId), outbox.failureIds)
        assertEquals(emptyList(), outbox.conflictIds)
        assertEquals(1, summary.retryCount)
    }

    @Test
    fun `a create that hits a live book still settles as before`() = runTest {
        val create = entry("live")
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), { _, _ -> false })

        engine.push(
            entries = listOf(create),
            transport = RecordingLibraryMutationTransport(
                listOf(SyncMutationResponse(create.mutationId, "conflict", revision = 7L, payload = "{}", reason = null)),
            ),
            cursor = null,
            applier = RecordingLibraryMutationApplier(discardedConflictIds = setOf(create.mutationId)),
        )

        assertEquals(emptyList(), outbox.rebasedIds)
        assertEquals(listOf(create.mutationId), outbox.deletedIds)
        assertTrue(outbox.failureIds.isEmpty())
    }

    @Test
    fun `a revival that meets a live book of the same file is parked instead of retried forever`() = runTest {
        // The server answers with the same deleted row and its current revision each time: rebasing on it
        // and sending again would loop for good.
        val revive = entry("taken-revive")
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), { _, _ -> false })

        engine.push(
            entries = listOf(revive),
            transport = RecordingLibraryMutationTransport(
                listOf(SyncMutationResponse(revive.mutationId, "conflict", revision = 7L, payload = "{}", reason = "library_book_hash_taken")),
            ),
            cursor = null,
            applier = RecordingLibraryMutationApplier(
                discardedConflictIds = setOf(revive.mutationId),
                revivalBases = mapOf(revive.mutationId to 7L),
            ),
        )

        assertEquals(emptyList(), outbox.rebasedIds, "no rebase on the deleted row")
        assertEquals(emptyList(), outbox.failureIds, "no retry is scheduled")
        assertEquals(listOf(revive.mutationId), outbox.conflictIds, "the book needs attention")
        assertEquals(emptyList(), outbox.deletedIds, "and its upsert is kept")
    }

    @Test
    fun `a hash taken conflict with no row to apply is parked and not dropped`() = runTest {
        val create = entry("taken-empty")
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), { _, _ -> false })

        engine.push(
            entries = listOf(create),
            transport = RecordingLibraryMutationTransport(
                listOf(SyncMutationResponse(create.mutationId, "conflict", revision = null, payload = null, reason = "library_book_hash_taken")),
            ),
            cursor = null,
            applier = RecordingLibraryMutationApplier(discardedConflictIds = setOf(create.mutationId)),
        )

        assertEquals(listOf(create.mutationId), outbox.conflictIds)
        assertEquals(emptyList(), outbox.deletedIds, "the book is never silently dropped")
    }

    @Test
    fun `a hash taken answer that names the live book is adopted and merged into`() = runTest {
        val create = entry("taken-adopt")
        val outbox = RecordingLibraryMutationOutbox()
        val merger = RecordingMerger()
        val applier = RecordingLibraryMutationApplier()
        val engine = LibraryMutationSyncEngine(outbox, merger, { _, _ -> false })

        engine.push(
            entries = listOf(create),
            transport = RecordingLibraryMutationTransport(
                listOf(
                    SyncMutationResponse(
                        create.mutationId, "duplicate", revision = 4L, payload = """{"library_book_id":"live-book"}""",
                        reason = "library_book_hash_taken", existingBookId = "live-book",
                    ),
                ),
            ),
            cursor = null,
            applier = applier,
        )

        assertEquals(listOf(create.mutationId), applier.duplicateIds)
        assertEquals(listOf(create.entityId to "live-book"), merger.merges)
        assertEquals(listOf(create.mutationId), outbox.deletedIds)
    }

    @Test
    fun `a revival that keeps failing stops after the cap and needs attention`() = runTest {
        val revive = entry("revive-capped").copy(attemptCount = LibraryMutationSyncEngine.MAX_IDENTITY_REPAIR_ATTEMPTS - 1)
        val outbox = RecordingLibraryMutationOutbox()
        val engine = LibraryMutationSyncEngine(outbox, RecordingMerger(), { _, _ -> false })

        engine.push(
            entries = listOf(revive),
            transport = RecordingLibraryMutationTransport(
                listOf(SyncMutationResponse(revive.mutationId, "conflict", revision = 7L, payload = "{}", reason = null)),
            ),
            cursor = null,
            applier = RecordingLibraryMutationApplier(revivalBases = mapOf(revive.mutationId to 7L)),
        )

        assertEquals(listOf(revive.mutationId), outbox.conflictIds)
        assertEquals(emptyList(), outbox.failureIds)
    }

    private fun rejection(entry: SyncOutboxEntry, reason: String) =
        SyncMutationResponse(entry.mutationId, "rejected", revision = null, payload = null, reason = reason)

    private fun entry(id: String) = SyncOutboxEntry(
        mutationId = id,
        cloudUserId = "account",
        entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
        entityId = "library-book-$id",
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = "{}",
        baseRevision = null,
        createdAt = "2026-09-22T12:00:00Z",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
    )
}

private class RecordingLibraryMutationTransport(
    private val responses: List<SyncMutationResponse>,
) : LibraryMutationSyncTransport {
    var receivedCursor: String? = null
    var receivedMutationIds: List<String> = emptyList()

    override suspend fun push(
        mutations: List<com.retro99.sync.domain.SyncMutationRequest>,
        cursor: String?,
    ): List<SyncMutationResponse> {
        receivedCursor = cursor
        receivedMutationIds = mutations.map { mutation -> mutation.mutationId }
        return responses
    }

    override suspend fun pull(cursor: String?, limit: Int): SyncChangePage {
        return SyncChangePage(emptyList(), cursor, false)
    }
}

private class RecordingRepair(private val result: Boolean) : BookIdentityRepair {
    val calls = mutableListOf<Pair<String, String>>()

    override suspend fun repair(libraryBookId: String, reason: String): Boolean {
        calls += libraryBookId to reason
        return result
    }
}

private class RecordingLibraryMutationApplier(
    private val discardedConflictIds: Set<String> = emptySet(),
    private val revivalBases: Map<String, Long> = emptyMap(),
) : LibraryMutationApplier {
    override suspend fun revivalBase(entry: SyncOutboxEntry, response: SyncMutationResponse): Long? =
        revivalBases[entry.mutationId]

    val acceptedIds = mutableListOf<String>()

    override fun discardsConflict(entry: SyncOutboxEntry): Boolean =
        entry.mutationId in discardedConflictIds

    override suspend fun onAccepted(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    ) {
        acceptedIds += entry.mutationId
    }

    override suspend fun onConflict(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    ) = Unit

    val duplicateIds = mutableListOf<String>()

    override suspend fun onDuplicate(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    ) {
        duplicateIds += entry.mutationId
    }
}

private class RecordingMerger : LibraryBookMerger {
    val merges = mutableListOf<Pair<String, String>>()

    override suspend fun merge(fromId: String, intoId: String) {
        merges += fromId to intoId
    }
}

private class RecordingLibraryMutationOutbox : SyncOutboxDatabase {
    val dispatchedIds = mutableListOf<String>()
    val deletedIds = mutableListOf<String>()
    val failureIds = mutableListOf<String>()
    val conflictIds = mutableListOf<String>()

    override suspend fun enqueue(entry: SyncOutboxEntry) = Unit

    override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit

    override suspend fun getPending(cloudUserId: String): List<SyncOutboxEntry> = emptyList()

    val rebasedIds = mutableListOf<Pair<String, Long>>()

    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) {
        rebasedIds += mutationId to baseRevision
    }

    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit

    override suspend fun markDispatched(mutationId: String) {
        dispatchedIds += mutationId
    }

    override suspend fun markConflict(mutationId: String, error: String) {
        conflictIds += mutationId
    }

    override suspend fun delete(mutationId: String) {
        deletedIds += mutationId
    }

    override suspend fun deleteByEntityType(entityType: String) = Unit

    override suspend fun recordFailure(
        mutationId: String,
        nextAttemptAt: String,
        error: String,
    ) {
        failureIds += mutationId
    }

    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = Unit

    override suspend fun clearAllData() = Unit
}
