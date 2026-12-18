@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.sync.data

import com.retro99.database.api.books.ExpectedPositionConflict
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.SyncedReadingDatabase
import com.retro99.database.api.books.SyncedReadingEntity
import com.retro99.database.api.links.LinkedCopyWriteEntity
import com.retro99.database.api.links.LinkedCopyWritesDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.ProgressChangePage
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.ProgressSyncTransport
import com.retro99.sync.domain.ProgressTransportCapabilities
import com.retro99.sync.domain.RemoteProgressSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProgressSyncEngineTest {

    @Test
    fun `preflight coalesces queued reading before the batch limit`() = runTest {
        val old = outboxEntry("old", localGeneration = 1L).copy(state = SyncOutboxEntry.STATE_DISPATCHED)
        val newest = outboxEntry("new", localGeneration = 2L)
        val otherBook = outboxEntry("other", entityId = "book-2")
        val outbox = RecordingOutboxDatabase(listOf(old, newest, otherBook))

        val selected = SyncOutboxPreflight(outbox).selectEligible("account-1", maxEntries = 1)

        assertEquals(listOf(newest), selected)
        assertEquals(listOf("old"), outbox.deletedIds)
        assertEquals(listOf(newest, otherBook), outbox.getPending("account-1"))
    }

    @Test
    fun `preflight does not coalesce a different account or preserved conflict`() = runTest {
        val otherAccount = outboxEntry("other-account", localGeneration = 3L).copy(cloudUserId = "account-2")
        val conflict = outboxEntry("conflict").copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED)
        val newest = outboxEntry("new", localGeneration = 2L)
        val outbox = RecordingOutboxDatabase(listOf(otherAccount, conflict, newest))

        assertEquals(listOf(newest), SyncOutboxPreflight(outbox).selectEligible("account-1", 1))
        assertTrue(outbox.deletedIds.isEmpty())
        assertEquals(listOf(otherAccount), outbox.getPending("account-2"))
    }

    @Test
    fun `zero sized selection does not prune queued reading`() = runTest {
        val outbox = RecordingOutboxDatabase(listOf(outboxEntry("old"), outboxEntry("new", localGeneration = 2L)))

        assertTrue(SyncOutboxPreflight(outbox).selectEligible("account-1", 0).isEmpty())
        assertTrue(outbox.deletedIds.isEmpty())
    }

    @Test
    fun `transport cancellation propagates and leaves the dispatched write recoverable`() = runTest {
        val mutation = outboxEntry("cancelled")
        val outbox = RecordingOutboxDatabase(listOf(mutation))
        val positions = RecordingPositionDatabase()

        assertFailsWith<CancellationException> {
            ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
                listOf(mutation), RecordingTransport(onPush = { throw CancellationException("cancelled") }),
                ProgressOutboxCodec { it.toProgressMutation() },
            )
        }

        assertEquals(listOf("cancelled"), outbox.dispatchedIds)
        assertEquals(listOf(mutation), outbox.getPending("account-1"))
        assertTrue(outbox.deletedIds.isEmpty())
        assertTrue(outbox.failureIds.isEmpty())
        assertTrue(positions.revisionUpdates.isEmpty())
    }

    @Test
    fun `unexpected response IDs cannot acknowledge the requested mutation`() = runTest {
        val mutation = outboxEntry("requested")
        val outbox = RecordingOutboxDatabase(listOf(mutation))
        val positions = RecordingPositionDatabase()

        val summary = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(mutation), RecordingTransport(pushResults = listOf(ProgressPushResult.Accepted("not-requested", "12"))),
            ProgressOutboxCodec { it.toProgressMutation() },
        )

        assertEquals(1, summary.unresolvedCount)
        assertEquals(0, summary.acknowledgedCount)
        assertTrue(outbox.deletedIds.isEmpty())
        assertTrue(positions.revisionUpdates.isEmpty())
    }

    @Test
    fun `out of order mixed responses affect only their matching mutations`() = runTest {
        val accepted = outboxEntry("accepted")
        val rejected = outboxEntry("rejected", entityId = "book-2")
        val omitted = outboxEntry("omitted", entityId = "book-3")
        val outbox = RecordingOutboxDatabase(listOf(accepted, rejected, omitted))

        val summary = ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading()).push(
            listOf(accepted, rejected, omitted), RecordingTransport(pushResults = listOf(
                ProgressPushResult.Rejected("rejected", "offline"),
                ProgressPushResult.Accepted("accepted", "12"),
            )), ProgressOutboxCodec { it.toProgressMutation() },
        )

        assertEquals(ProgressPushSummary(acknowledgedCount = 1, retryCount = 1, unresolvedCount = 1), summary)
        assertEquals(listOf("accepted"), outbox.deletedIds)
        assertEquals(listOf("rejected"), outbox.failureIds)
        assertEquals(listOf("rejected", "omitted"), outbox.getPending("account-1").map { it.mutationId })
    }

    @Test
    fun `a write the destination refuses for good leaves the outbox and keeps the place`() = runTest {
        val refused = outboxEntry("refused", entityId = "book-2")
        val retried = outboxEntry("retried", entityId = "book-3")
        val outbox = RecordingOutboxDatabase(listOf(refused, retried))
        val positions = RecordingPositionDatabase()

        val summary = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(refused, retried), RecordingTransport(pushResults = listOf(
                ProgressPushResult.Rejected("refused", "invalid_position", permanent = true),
                ProgressPushResult.Rejected("retried", "offline"),
            )), ProgressOutboxCodec { it.toProgressMutation() },
        )

        assertEquals(ProgressPushSummary(retryCount = 1, droppedCount = 1), summary)
        assertEquals(listOf("refused"), outbox.deletedIds)
        assertEquals(listOf("retried"), outbox.failureIds)
        assertEquals(listOf("retried"), outbox.getPending("account-1").map { it.mutationId })
        assertTrue(positions.localPositions.isEmpty())
        assertTrue(positions.revisionUpdates.isEmpty())
    }

    @Test
    fun `acknowledging a position rebases a newer queued write before its upload`() = runTest {
        val first = outboxEntry("first", localGeneration = 1L)
        val queued = outboxEntry("queued", localGeneration = 2L)
        val outbox = RecordingOutboxDatabase(listOf(first))
        val positions = RecordingPositionDatabase()
        val firstTransport = RecordingTransport(
            pushResults = listOf(ProgressPushResult.Accepted("first", "4")),
            onPush = { outbox.enqueue(queued) },
        )

        val firstSummary = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(first), firstTransport, selfCodec(timestamp = 5L),
        )
        val queuedAfterAck = outbox.getPending("account-1").single { it.mutationId == "queued" }
        val secondTransport = RecordingTransport(
            pushResults = listOf(ProgressPushResult.Accepted("queued", "5")),
        )
        val secondSummary = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(queuedAfterAck), secondTransport, selfCodec(timestamp = 6L),
        )

        assertEquals(4L, queuedAfterAck.baseRevision, "queued upload must use the acknowledged revision")
        assertEquals(2, firstSummary.acknowledgedCount + secondSummary.acknowledgedCount)
        assertEquals(listOf("first"), firstTransport.pushedMutationIds)
        assertEquals(listOf("queued"), secondTransport.pushedMutationIds)
        assertTrue(outbox.conflictIds.isEmpty())
        assertEquals(listOf("first", "queued"), outbox.deletedIds)
        assertEquals(listOf("queued"), outbox.enqueuedIds, "accepted uploads must not need a new-id self-conflict resend")
    }

    @Test
    fun `acknowledgement rebases only queued progress for the same book and account`() = runTest {
        val first = outboxEntry("first")
        val sameBook = outboxEntry("same-book").copy(state = SyncOutboxEntry.STATE_DISPATCHED)
        val otherBook = outboxEntry("other-book", entityId = "book-2")
        val otherAccount = outboxEntry("other-account").copy(cloudUserId = "account-2")
        val otherEntity = outboxEntry("other-entity").copy(entityType = "reader_settings")
        val outbox = RecordingOutboxDatabase(listOf(first, sameBook, otherBook, otherAccount, otherEntity))

        ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading()).push(
            listOf(first), RecordingTransport(pushResults = listOf(ProgressPushResult.Accepted("first", "4"))),
            selfCodec(timestamp = 5L),
        )

        assertEquals(4L, outbox.entry("same-book").baseRevision)
        assertEquals(3L, outbox.entry("other-book").baseRevision)
        assertEquals(3L, outbox.entry("other-account").baseRevision)
        assertEquals(3L, outbox.entry("other-entity").baseRevision)
    }

    @Test
    fun `acknowledgement does not rebase a preserved progress conflict`() = runTest {
        val first = outboxEntry("first")
        val preserved = outboxEntry("preserved").copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED)
        val outbox = RecordingOutboxDatabase(listOf(first, preserved))

        ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading()).push(
            listOf(first), RecordingTransport(pushResults = listOf(ProgressPushResult.Accepted("first", "4"))),
            selfCodec(timestamp = 5L),
        )

        assertEquals(3L, outbox.entry("preserved").baseRevision)
    }

    @Test
    fun `reading saved after the pending check is not overwritten by a pull`() = runTest {
        val backing = RecordingPositionDatabase()
        val original = storedLinkedCopy(generation = 1L, origin = PositionEntity.ORIGIN_USER)
        val newest = storedLinkedCopy(generation = 2L, origin = PositionEntity.ORIGIN_USER)
        backing.upsertPosition(original)
        val outbox = RecordingOutboxDatabase(emptyList())
        val positions = object : PositionDatabase by backing {
            override suspend fun getPositionByBookUuid(bookUuid: String): PositionEntity? {
                val snapshot = backing.getPositionByBookUuid(bookUuid)
                backing.upsertPosition(newest)
                outbox.enqueue(outboxEntry("new-reading", localGeneration = 2L))
                return snapshot
            }
        }

        val outcome = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).applyRemote(remoteSnapshot(), "account-1")

        assertEquals(newest, backing.localPositions.last())
        assertEquals(ProgressPullOutcome.PreservedLocalProgress, outcome)
        assertEquals(1, backing.remotePositions.size)
    }

    @Test
    fun `acknowledgement cannot delete a conflict created after its generation check`() = runTest {
        val entry = outboxEntry("old", localGeneration = 1L)
        val backing = RecordingPositionDatabase()
        backing.upsertPosition(storedLinkedCopy(generation = 1L))
        val outbox = RecordingOutboxDatabase(listOf(entry))
        suspend fun saveNewReading() {
            backing.upsertPosition(storedLinkedCopy(generation = 2L, origin = PositionEntity.ORIGIN_USER))
            outbox.enqueue(outboxEntry("new", localGeneration = 2L))
            backing.upsertRemotePosition(object : PositionEntity by storedLinkedCopy(
                generation = 0L, origin = PositionEntity.ORIGIN_REMOTE,
            ) {
                override val totalProgression = 0.9
                override val progression = 0.9
                override val timestamp = 99L
            })
        }
        val positions = object : PositionDatabase by backing {
            override suspend fun getPositionByBookUuid(bookUuid: String): PositionEntity? {
                val snapshot = backing.getPositionByBookUuid(bookUuid)
                saveNewReading()
                return snapshot
            }

            override suspend fun deleteRemotePositionIfGeneration(bookUuid: String, expectedLocalGeneration: Long, throughRemoteRevision: Long?): Boolean {
                saveNewReading()
                return backing.deleteRemotePositionIfGeneration(bookUuid, expectedLocalGeneration, throughRemoteRevision)
            }
        }

        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(entry), RecordingTransport(pushResults = listOf(ProgressPushResult.Accepted("old", null))),
            ProgressOutboxCodec { it.toProgressMutation() },
        )

        assertTrue(backing.deletedRemoteBookIds.isEmpty())
        assertEquals(listOf("new"), outbox.getPending("account-1").map { it.mutationId })
    }

    @Test
    fun `a higher revision at the same timestamp and place updates the clean baseline`() = runTest {
        val positions = RecordingPositionDatabase()
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), positions, RecordingWrites(), RecordingSyncedReading())
        engine.applyRemote(remoteSnapshot().copy(version = "9"), "account-1")

        engine.applyRemote(remoteSnapshot().copy(version = "10"), "account-1")

        assertEquals(10L, positions.localPositions.last().remoteRevision)
    }

    @Test
    fun `a lower revision cannot move clean reading backwards`() = runTest {
        val positions = RecordingPositionDatabase()
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), positions, RecordingWrites(), RecordingSyncedReading())
        val newest = remoteSnapshot().copy(version = "10", snapshot = emptySnapshot().copy(timestamp = 200L, totalProgression = 0.8))
        engine.applyRemote(newest, "account-1")

        engine.applyRemote(remoteSnapshot().copy(version = "9", snapshot = emptySnapshot().copy(timestamp = 100L, totalProgression = 0.2)), "account-1")

        assertEquals(10L, positions.localPositions.last().remoteRevision)
        assertEquals(0.8, positions.localPositions.last().totalProgression)
    }

    @Test
    fun `pending reading for another account does not block a clean pull`() = runTest {
        val outbox = RecordingOutboxDatabase(listOf(outboxEntry("other-account").copy(cloudUserId = "account-2")))
        val positions = RecordingPositionDatabase()

        val outcome = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).applyRemote(remoteSnapshot(), "account-1")

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(1, positions.localPositions.size)
        assertTrue(positions.remotePositions.isEmpty())
        assertEquals(1, outbox.getPending("account-2").size)
    }

    @Test
    fun `pending reading for another book does not block a clean pull`() = runTest {
        val outbox = RecordingOutboxDatabase(listOf(outboxEntry("other-book", entityId = "book-2")))
        val positions = RecordingPositionDatabase()

        val outcome = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).applyRemote(remoteSnapshot(), "account-1")

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(1, positions.localPositions.size)
        assertTrue(positions.remotePositions.isEmpty())
    }

    @Test
    fun `a late accepted response to a superseded write leaves the new choice untouched`() = runTest {
        val old = outboxEntry("old")
        val newest = outboxEntry("choice", localGeneration = 2L)
        val outbox = RecordingOutboxDatabase(listOf(old))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy(generation = 2L, origin = PositionEntity.ORIGIN_MANUAL))
        val summary = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(old), RecordingTransport(
                pushResults = listOf(ProgressPushResult.Accepted("old", "11")),
                onPush = { outbox.delete("old"); outbox.enqueue(newest) },
            ), ProgressOutboxCodec { it.toProgressMutation() },
        )

        assertEquals(0, summary.acknowledgedCount)
        assertTrue(positions.revisionUpdates.isEmpty())
        assertTrue(positions.deletedRemoteBookIds.isEmpty())
        assertEquals(listOf(newest), outbox.getPending("account-1"))
    }

    @Test
    fun `a late rejection to a superseded write does not retry it`() = runTest {
        val old = outboxEntry("old")
        val outbox = RecordingOutboxDatabase(listOf(old))
        val summary = ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading()).push(
            listOf(old), RecordingTransport(
                pushResults = listOf(ProgressPushResult.Rejected("old", "offline")),
                onPush = { outbox.delete("old") },
            ), ProgressOutboxCodec { it.toProgressMutation() },
        )

        assertEquals(0, summary.retryCount)
        assertTrue(outbox.failureIds.isEmpty())
    }

    @Test
    fun acceptedMutationUpdatesBaselineAndDeletesOnlyItsOutboxEntry() = runTest {
        val mutation = outboxEntry(
            mutationId = "mutation-1",
            entityId = "book-1",
            localGeneration = 7L,
        )
        val outbox = RecordingOutboxDatabase(listOf(mutation))
        val positions = RecordingPositionDatabase()
        val transport = RecordingTransport(
            pushResults = listOf(
                ProgressPushResult.Accepted(
                    mutationId = mutation.mutationId,
                    version = "42",
                ),
            ),
        )
        val engine = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())

        val summary = engine.push(
            entries = listOf(mutation),
            transport = transport,
            codec = ProgressOutboxCodec { entry -> entry.toProgressMutation() },
        )

        assertEquals(1, summary.acknowledgedCount)
        assertEquals(listOf(mutation.mutationId), outbox.dispatchedIds)
        assertEquals(listOf(mutation.mutationId), outbox.deletedIds)
        assertEquals(RevisionUpdate("book-1", 42L, 7L), positions.revisionUpdates.single())
    }

    @Test
    fun omittedResultRemainsDispatchedAndUnresolved() = runTest {
        val mutation = outboxEntry(mutationId = "mutation-omitted")
        val outbox = RecordingOutboxDatabase(listOf(mutation))
        val engine = ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading())

        val summary = engine.push(
            entries = listOf(mutation),
            transport = RecordingTransport(pushResults = emptyList()),
            codec = ProgressOutboxCodec { entry -> entry.toProgressMutation() },
        )

        assertEquals(1, summary.unresolvedCount)
        assertTrue(outbox.deletedIds.isEmpty())
        assertTrue(outbox.failureIds.isEmpty())
    }

    @Test
    fun `accepting the current choice removes the pre-push conflict baseline`() = runTest {
        val mutation = outboxEntry("choice", localGeneration = 7L)
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy(generation = 7L, origin = PositionEntity.ORIGIN_USER))
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(listOf(mutation)), positions, RecordingWrites(), RecordingSyncedReading())
        engine.push(
            listOf(mutation),
            RecordingTransport(pushResults = listOf(ProgressPushResult.Accepted("choice", null))),
            ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertEquals(listOf("book-1"), positions.deletedRemoteBookIds)
    }

    @Test
    fun `accepting an older generation retains the newer reading conflict baseline`() = runTest {
        val mutation = outboxEntry("old", localGeneration = 7L)
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy(generation = 8L))
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(listOf(mutation)), positions, RecordingWrites(), RecordingSyncedReading())
        engine.push(
            listOf(mutation),
            RecordingTransport(pushResults = listOf(ProgressPushResult.Accepted("old", null))),
            ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertTrue(positions.deletedRemoteBookIds.isEmpty())
    }

    @Test
    fun `a superseded selection is not dispatched or sent`() = runTest {
        val outbox = RecordingOutboxDatabase(emptyList())
        var sent = false
        val summary = ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading()).push(
            listOf(outboxEntry("gone")), RecordingTransport(onPush = { sent = true }),
            ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertEquals(ProgressPushSummary(), summary)
        assertTrue(outbox.dispatchedIds.isEmpty())
        assertTrue(!sent)
    }

    @Test
    fun `clean remote replacement advances generation rather than resetting it`() = runTest {
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy(generation = 8L))
        ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), positions, RecordingWrites(), RecordingSyncedReading())
            .applyRemote(remoteSnapshot(), "account-1")
        assertEquals(9L, positions.localPositions.last().localGeneration)
    }

    @Test
    fun `a clean identical pull also removes a leftover conflict baseline`() = runTest {
        val positions = RecordingPositionDatabase()
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), positions, RecordingWrites(), RecordingSyncedReading())
        engine.applyRemote(remoteSnapshot(), "account-1")
        val savedCount = positions.localPositions.size
        positions.deletedRemoteBookIds.clear()
        engine.applyRemote(remoteSnapshot(), "account-1")
        assertEquals(savedCount, positions.localPositions.size)
        assertEquals(listOf("book-1"), positions.deletedRemoteBookIds)
    }

    @Test
    fun dirtyPullStoresRemoteBaselineWithoutReplacingLocalPosition() = runTest {
        val pending = outboxEntry(
            mutationId = "pending-1",
            entityId = "book-1",
        )
        val outbox = RecordingOutboxDatabase(listOf(pending))
        val positions = RecordingPositionDatabase()
        val engine = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())

        val outcome = engine.applyRemote(
            remote = remoteSnapshot(
                sourceDevice = ProgressSourceDevice("device-a", "Device A"),
            ),
            accountId = "account-1",
        )

        assertEquals(ProgressPullOutcome.PreservedLocalProgress, outcome)
        assertEquals(1, positions.remotePositions.size)
        assertEquals("device-a", positions.remotePositions.single().sourceDeviceId)
        assertEquals("Device A", positions.remotePositions.single().deviceName)
        assertTrue(positions.localPositions.isEmpty())
        assertTrue(positions.deletedRemoteBookIds.isEmpty())
    }

    @Test
    fun `a local choice queued after account binding survives an in flight cloud pull`() = runTest {
        val write = outboxEntry("new-choice").copy(cloudUserId = null)
        val outbox = RecordingOutboxDatabase(listOf(write))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy(generation = 2L, origin = PositionEntity.ORIGIN_MANUAL))
        val outcome = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).applyRemote(remoteSnapshot(), "account-1")
        assertEquals(ProgressPullOutcome.PreservedLocalProgress, outcome)
        assertEquals(PositionEntity.ORIGIN_MANUAL, positions.localPositions.last().origin)
        assertEquals(1, positions.remotePositions.size)
    }

    @Test
    fun cleanPullAppliesRemotePositionAndRemovesStaleBaseline() = runTest {
        val outbox = RecordingOutboxDatabase(emptyList())
        val positions = RecordingPositionDatabase()
        val engine = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())

        val outcome = engine.applyRemote(
            remote = remoteSnapshot(
                sourceDevice = ProgressSourceDevice("device-a", "Device A"),
            ),
            accountId = "account-1",
        )

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals("book-1", positions.localPositions.single().bookUuid)
        assertEquals("device-a", positions.localPositions.single().sourceDeviceId)
        assertEquals("Device A", positions.localPositions.single().deviceName)
        assertEquals(listOf("book-1"), positions.deletedRemoteBookIds)
    }

    @Test
    fun refreshRemoteFetchesSelectedBooksAndPreservesLocalProgress() = runTest {
        val mutation = outboxEntry(mutationId = "pending-refresh")
        val outbox = RecordingOutboxDatabase(listOf(mutation))
        val positions = RecordingPositionDatabase()
        val transport = RecordingTransport(
            fetchResults = mapOf("remote-book-1" to remoteSnapshot()),
        )
        val engine = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())

        val refreshed = engine.refreshRemote(
            entries = listOf(mutation),
            accountId = "account-1",
            transport = transport,
            codec = ProgressOutboxCodec { entry -> entry.toProgressMutation() },
        )

        assertEquals(1, refreshed)
        assertEquals(setOf("remote-book-1"), transport.fetchedBookIds)
        assertEquals(1, positions.remotePositions.size)
        assertTrue(positions.localPositions.isEmpty())
    }

    @Test
    fun refreshRemoteBookIdsAppliesCleanRemoteProgressWithoutAnOutboxMutation() = runTest {
        val outbox = RecordingOutboxDatabase(emptyList())
        val positions = RecordingPositionDatabase()
        val transport = RecordingTransport(
            fetchResults = mapOf("remote-book-1" to remoteSnapshot()),
        )
        val engine = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())

        val refreshed = engine.refreshRemoteBookIds(
            remoteBookIds = setOf("remote-book-1"),
            accountId = "account-1",
            transport = transport,
        )

        assertEquals(1, refreshed)
        assertEquals(setOf("remote-book-1"), transport.fetchedBookIds)
        assertEquals("book-1", positions.localPositions.single().bookUuid)
        assertEquals(listOf("book-1"), positions.deletedRemoteBookIds)
    }

    @Test
    fun `a conflict marks the entry - stores the remote position and schedules no retry`() =
        runTest {
            // Given
            val entry = outboxEntry(mutationId = "storyteller-409")
            val outbox = RecordingOutboxDatabase(listOf(entry))
            val positions = RecordingPositionDatabase()
            val engine = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())
            val transport = RecordingTransport(
                pushResults = listOf(
                    ProgressPushResult.Conflict("storyteller-409", remoteSnapshot()),
                ),
            )

            // When
            val summary = engine.push(
                entries = listOf(entry),
                transport = transport,
                codec = ProgressOutboxCodec { pending -> pending.toProgressMutation() },
            )

            // Then
            assertEquals(1, summary.conflictCount)
            assertEquals(0, summary.retryCount)
            assertEquals(listOf("storyteller-409"), outbox.conflictIds)
            assertTrue(outbox.failureIds.isEmpty())
            assertEquals("book-1", positions.remotePositions.single().bookUuid)
        }

    @Test
    fun `an automatic write that lost a conflict gives way to the server's reading`() =
        runTest {
            // Given: our linked_copy write is pending; the server holds newer reading.
            val entry = outboxEntry(mutationId = "linked-409")
            val outbox = RecordingOutboxDatabase(listOf(entry))
            val positions = RecordingPositionDatabase()
            positions.upsertPosition(storedLinkedCopy())
            val engine = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())

            // When
            engine.push(
                entries = listOf(entry),
                transport = RecordingTransport(
                    pushResults = listOf(
                        ProgressPushResult.Conflict("linked-409", remoteSnapshot()),
                    ),
                ),
                codec = ProgressOutboxCodec { pending -> pending.toProgressMutation() },
            )

            // Then
            val stored = positions.localPositions.last()
            assertEquals(PositionEntity.ORIGIN_REMOTE, stored.origin)
            assertTrue(positions.remotePositions.isEmpty())
            assertEquals(listOf("linked-409"), outbox.deletedIds)
            assertTrue(outbox.conflictIds.isEmpty())
        }

    @Test
    fun `old automatic conflict cannot overwrite newer automatic progress`() = runTest {
        val entry = outboxEntry("old", localGeneration = 1L)
        val outbox = RecordingOutboxDatabase(listOf(entry, outboxEntry("new", localGeneration = 2L)))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy(generation = 2L))
        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(entry), RecordingTransport(listOf(ProgressPushResult.Conflict("old", remoteSnapshot()))),
            ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertEquals(2L, positions.localPositions.last().localGeneration)
        assertEquals(PositionEntity.ORIGIN_LINKED_COPY, positions.localPositions.last().origin)
        assertEquals(1, positions.remotePositions.size)
        assertEquals(listOf("old"), outbox.conflictIds)
        assertTrue(outbox.deletedIds.isEmpty())
    }

    @Test
    fun `old automatic conflict cannot overwrite newer real reading`() = runTest {
        val entry = outboxEntry("old")
        val outbox = RecordingOutboxDatabase(listOf(entry))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy(generation = 2L, origin = PositionEntity.ORIGIN_USER))
        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(entry), RecordingTransport(listOf(ProgressPushResult.Conflict("old", remoteSnapshot()))),
            ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertEquals(PositionEntity.ORIGIN_USER, positions.localPositions.last().origin)
        assertEquals(2L, positions.localPositions.last().localGeneration)
        assertEquals(listOf("old"), outbox.conflictIds)
    }

    @Test
    fun `generation is checked again inside automatic conflict transaction`() = runTest {
        val entry = outboxEntry("old")
        val outbox = RecordingOutboxDatabase(listOf(entry))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy())
        positions.beforeResolution = { positions.upsertPosition(storedLinkedCopy(generation = 2L)) }
        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(entry), RecordingTransport(listOf(ProgressPushResult.Conflict("old", remoteSnapshot()))),
            ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertEquals(2L, positions.localPositions.last().localGeneration)
        assertEquals(1, positions.remotePositions.size)
        assertEquals(listOf("old"), outbox.conflictIds)
        assertTrue(outbox.deletedIds.isEmpty())
    }

    @Test
    fun `newer queued write prevents automatic replacement even if local generation matches`() = runTest {
        val entry = outboxEntry("old")
        val outbox = RecordingOutboxDatabase(listOf(entry, outboxEntry("new", localGeneration = 2L)))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy())
        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(entry), RecordingTransport(listOf(ProgressPushResult.Conflict("old", remoteSnapshot()))),
            ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertEquals(PositionEntity.ORIGIN_LINKED_COPY, positions.localPositions.last().origin)
        assertEquals(listOf("old"), outbox.conflictIds)
    }

    @Test
    fun `late conflict response after a user choice cannot recreate a conflict`() = runTest {
        val entry = outboxEntry("superseded")
        val outbox = RecordingOutboxDatabase(listOf(entry))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(storedLinkedCopy())
        val summary = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(entry), RecordingTransport(
                listOf(ProgressPushResult.Conflict(entry.mutationId, remoteSnapshot())),
                onPush = { outbox.delete(entry.mutationId) },
            ), ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertEquals(0, summary.conflictCount)
        assertTrue(positions.remotePositions.isEmpty())
        assertTrue(outbox.conflictIds.isEmpty())
        assertEquals(PositionEntity.ORIGIN_LINKED_COPY, positions.localPositions.last().origin)
    }

    @Test
    fun `late acceptance after a user choice cannot update its revision`() = runTest {
        val entry = outboxEntry("superseded")
        val outbox = RecordingOutboxDatabase(listOf(entry))
        val positions = RecordingPositionDatabase()
        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).push(
            listOf(entry), RecordingTransport(
                listOf(ProgressPushResult.Accepted(entry.mutationId, "42")),
                onPush = { outbox.delete(entry.mutationId) },
            ), ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertTrue(positions.revisionUpdates.isEmpty())
    }

    @Test
    fun `late rejection after a user choice does not schedule its superseded write`() = runTest {
        val entry = outboxEntry("superseded")
        val outbox = RecordingOutboxDatabase(listOf(entry))
        ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading()).push(
            listOf(entry), RecordingTransport(
                listOf(ProgressPushResult.Rejected(entry.mutationId, "offline")),
                onPush = { outbox.delete(entry.mutationId) },
            ), ProgressOutboxCodec { it.toProgressMutation() },
        )
        assertTrue(outbox.failureIds.isEmpty())
    }

    private fun storedLinkedCopy(generation: Long = 1L, origin: String = PositionEntity.ORIGIN_LINKED_COPY): PositionEntity = object : PositionEntity {
        override val bookUuid = "book-1"
        override val timestamp: Long? = 5L
        override val createdAt: String? = null
        override val updatedAt: String? = null
        override val locatorHref: String? = "c.xhtml"
        override val locatorType: String? = null
        override val locatorTitle: String? = null
        override val locatorTarget: Int? = null
        override val audioTimestampMs: Long? = null
        override val chapterIndex: Int? = null
        override val progression: Double? = 0.2
        override val totalChapters: Int? = null
        override val totalDurationMs: Long? = null
        override val totalProgression: Double? = 0.2
        override val position: Int? = null
        override val origin: String = origin
        override val localGeneration = generation
    }

    @Test
    fun `storyteller - a pull with our write's timestamp is an echo`() = runTest {
        // Given
        val (engine, positions) = engineWithWrite(marker = "1700", totalProgression = 0.4)

        // When
        engine.applyRemote(pull(marker = "1700", totalProgression = 0.4), "account-1")

        // Then
        assertEquals(PositionEntity.ORIGIN_LINKED_COPY, positions.localPositions.last().origin)
    }

    @Test
    fun `storyteller - another timestamp is real reading even at the same progression`() =
        runTest {
            // Given
            val (engine, positions) = engineWithWrite(marker = "1700", totalProgression = 0.4)

            // When
            engine.applyRemote(pull(marker = "1800", totalProgression = 0.4), "account-1")

            // Then
            assertEquals(PositionEntity.ORIGIN_REMOTE, positions.localPositions.last().origin)
        }

    @Test
    fun `parrot - the same revision is an echo - a newer one is real reading`() = runTest {
        // Given
        val (engine, positions) = engineWithWrite(marker = "12", totalProgression = 0.4)

        // When
        engine.applyRemote(pull(marker = "12", version = "12", totalProgression = 0.4), "a")
        val first = positions.localPositions.last().origin
        engine.applyRemote(pull(marker = "13", version = "13", totalProgression = 0.4), "a")

        // Then
        assertEquals(PositionEntity.ORIGIN_LINKED_COPY, first)
        assertEquals(PositionEntity.ORIGIN_REMOTE, positions.localPositions.last().origin)
    }

    @Test
    fun `audiobookshelf - within 1 percent is an echo - 5 percent further is real`() = runTest {
        // Given
        val (engine, positions) = engineWithWrite(marker = null, totalProgression = 0.40)

        // When
        engine.applyRemote(pull(marker = null, timestamp = 1, totalProgression = 0.405), "a")
        val first = positions.localPositions.last().origin
        engine.applyRemote(pull(marker = null, timestamp = 2, totalProgression = 0.45), "a")

        // Then
        assertEquals(PositionEntity.ORIGIN_LINKED_COPY, first)
        assertEquals(PositionEntity.ORIGIN_REMOTE, positions.localPositions.last().origin)
    }

    @Test
    fun `write log rows older than 7 days don't match`() = runTest {
        // Given
        val (engine, positions) = engineWithWrite(
            marker = "1700",
            totalProgression = 0.4,
            writtenAt = "2020-01-01T00:00:00Z",
        )

        // When
        engine.applyRemote(pull(marker = "1700", totalProgression = 0.4), "account-1")

        // Then
        assertEquals(PositionEntity.ORIGIN_REMOTE, positions.localPositions.last().origin)
    }

    @Test
    fun `re-pulling an unchanged snapshot leaves the stored row alone`() = runTest {
        // Given
        val positions = RecordingPositionDatabase()
        val engine = ProgressSyncEngine(
            RecordingOutboxDatabase(emptyList()),
            positions,
            RecordingWrites(),
            RecordingSyncedReading(),
        )
        val snapshot = pull(marker = "1700", timestamp = 1700, totalProgression = 0.4)
        engine.applyRemote(snapshot.copy(observedAt = "2026-10-01T10:00:00Z"), "account-1")
        val stored = positions.localPositions.single()

        // When
        engine.applyRemote(snapshot.copy(observedAt = "2026-10-01T11:00:00Z"), "account-1")

        // Then
        assertEquals(listOf(stored), positions.localPositions)
        assertEquals("2026-10-01T10:00:00Z", positions.localPositions.single().observedAt)
    }

    @Test
    fun `an acknowledged parrot write records its revision as the marker`() = runTest {
        // Given
        val writes = RecordingWrites(listOf(write(marker = null, totalProgression = null)))
        val entry = outboxEntry(mutationId = "m-1")
        val engine = ProgressSyncEngine(
            RecordingOutboxDatabase(listOf(entry)),
            RecordingPositionDatabase(),
            writes,
            RecordingSyncedReading(),
        )

        // When
        engine.push(
            entries = listOf(entry),
            transport = RecordingTransport(
                pushResults = listOf(ProgressPushResult.Accepted("m-1", "21")),
            ),
            codec = ProgressOutboxCodec { pending -> pending.toProgressMutation() },
        )

        // Then
        assertEquals("21", writes.writes.getValue("library:book-1").marker)
    }

    private suspend fun engineWithWrite(
        marker: String?,
        totalProgression: Double,
        writtenAt: String = kotlin.time.Clock.System.now().toString(),
    ): Pair<ProgressSyncEngine, RecordingPositionDatabase> {
        val positions = RecordingPositionDatabase()
        val writes = RecordingWrites(listOf(write(marker, totalProgression, writtenAt)))
        return ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), positions, writes, RecordingSyncedReading()) to
            positions
    }

    private fun write(
        marker: String?,
        totalProgression: Double?,
        writtenAt: String = kotlin.time.Clock.System.now().toString(),
    ) = LinkedCopyWriteEntity(
        targetKey = "library:book-1",
        targetBookUuid = "book-1",
        sourceKey = "storyteller:st",
        sourceObservedAt = "2026-10-01T09:00:00Z",
        writtenAt = writtenAt,
        marker = marker,
        locatorHref = null,
        progression = null,
        totalProgression = totalProgression,
        audioMs = null,
    )

    private fun pull(
        marker: String?,
        totalProgression: Double,
        version: String? = null,
        timestamp: Long? = marker?.toLongOrNull(),
    ) = remoteSnapshot().copy(
        version = version,
        marker = marker,
        snapshot = emptySnapshot().copy(timestamp = timestamp, totalProgression = totalProgression),
    )

    // Synced finishes for the books goal (docs/finished-everywhere-plan.md, item 2).

    private val observedMillis = kotlin.time.Instant.parse("2026-09-22T10:01:00Z").toEpochMilliseconds()

    @Test
    fun `a pulled remote position is recorded at its observation time - again when pulled again`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), RecordingPositionDatabase(), RecordingWrites(), readings)

        engine.applyRemote(pull(marker = "1800", totalProgression = 0.7), "account-1")
        engine.applyRemote(pull(marker = "1800", totalProgression = 0.7), "account-1")

        assertEquals(listOf(Triple("book-1", 0.7, observedMillis), Triple("book-1", 0.7, observedMillis)), readings.records)
    }

    @Test
    fun `an echo of this device's linked copy write is not recorded`() = runTest {
        val readings = RecordingSyncedReading()
        val writes = RecordingWrites(listOf(write(marker = "1700", totalProgression = 0.4)))
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), RecordingPositionDatabase(), writes, readings)

        engine.applyRemote(pull(marker = "1700", totalProgression = 0.4), "account-1")

        assertEquals(emptyList(), readings.records)
    }

    @Test
    fun `a pull held behind pending local reading is still recorded`() = runTest {
        val readings = RecordingSyncedReading()
        val outbox = RecordingOutboxDatabase(listOf(outboxEntry("pending")))
        val engine = ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), readings)

        engine.applyRemote(pull(marker = "1800", totalProgression = 1.0), "account-1")

        assertEquals(listOf(Triple("book-1", 1.0, observedMillis)), readings.records)
    }

    @Test
    fun `a position without a total progression records nothing - a server finish records the end at its time`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), RecordingPositionDatabase(), RecordingWrites(), readings)

        engine.applyRemote(remoteSnapshot(), "account-1")
        assertEquals(emptyList(), readings.records)

        engine.applyRemote(remoteSnapshot().copy(finishedAtMillis = 1_000L), "account-1")
        assertEquals(listOf(Triple("book-1", 1.0, 1_000L)), readings.records)
    }

    // This device's own pushes coming back (fix round 1, item 1): never a synced reading.

    private suspend fun ownReadingEngine(
        readings: RecordingSyncedReading,
        total: Double,
        at: Long = 1800L,
        device: String? = "this-device",
    ): ProgressSyncEngine {
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(entity(total, revision = 20L, device = device, at = at))
        return ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), positions, RecordingWrites(), readings)
    }

    @Test
    fun `parrot cloud - this device's own write pulled back is not recorded`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ownReadingEngine(readings, total = 0.998)

        engine.applyRemote(
            pull(marker = "20", totalProgression = 0.998, version = "20")
                .copy(sourceDevice = ProgressSourceDevice("this-device", "Phone")),
            "account-1",
        )

        assertEquals(emptyList(), readings.records)
    }

    @Test
    fun `parrot cloud - another device's position at the same place is recorded`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ownReadingEngine(readings, total = 0.998)

        engine.applyRemote(
            pull(marker = "21", totalProgression = 0.998, version = "21")
                .copy(sourceDevice = ProgressSourceDevice("other-device", "Tablet")),
            "account-1",
        )

        assertEquals(listOf(Triple("book-1", 0.998, observedMillis)), readings.records)
    }

    @Test
    fun `parrot cloud - another device's finish is recorded over an own row saved before device ids`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ownReadingEngine(readings, total = 0.992, device = null)

        engine.applyRemote(
            pull(marker = "25", totalProgression = 0.999, version = "25")
                .copy(sourceDevice = ProgressSourceDevice("tablet", "Tablet")),
            "account-1",
        )

        assertEquals(listOf(Triple("book-1", 0.999, observedMillis)), readings.records)
    }

    @Test
    fun `storyteller - this device's own write pulled back is not recorded`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ownReadingEngine(readings, total = 0.998, at = 1800L)

        engine.applyRemote(pull(marker = "1800", totalProgression = 0.998), "account-1")

        assertEquals(emptyList(), readings.records)
    }

    @Test
    fun `storyteller - another device's position is recorded`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ownReadingEngine(readings, total = 0.5, at = 1800L)

        engine.applyRemote(pull(marker = "1900", totalProgression = 0.998), "account-1")

        assertEquals(listOf(Triple("book-1", 0.998, observedMillis)), readings.records)
    }

    @Test
    fun `audiobookshelf - this device's own write pulled back is not recorded - its finish neither`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ownReadingEngine(readings, total = 0.998)

        engine.applyRemote(pull(marker = null, totalProgression = 0.998, timestamp = 99_000L).copy(finishedAtMillis = 99_000L), "account-1")

        assertEquals(emptyList(), readings.records)
    }

    @Test
    fun `audiobookshelf - another device's position further on is recorded`() = runTest {
        val readings = RecordingSyncedReading()
        val engine = ownReadingEngine(readings, total = 0.5)

        engine.applyRemote(pull(marker = null, totalProgression = 0.998, timestamp = 99_000L), "account-1")

        assertEquals(listOf(Triple("book-1", 0.998, observedMillis)), readings.records)
    }

    @Test
    fun `a failing record never breaks the pull`() = runTest {
        val positions = RecordingPositionDatabase()
        val failing = object : SyncedReadingDatabase by RecordingSyncedReading() {
            override suspend fun record(bookUuid: String, progression: Double, atMillis: Long) = error("disk full")
        }
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), positions, RecordingWrites(), failing)

        engine.applyRemote(pull(marker = "1800", totalProgression = 0.7), "account-1")

        assertEquals(0.7, positions.localPositions.last().totalProgression)
    }

    @Test
    fun `a pulled position is stored as remote reading with its observation time`() = runTest {
        // Given
        val positions = RecordingPositionDatabase()
        val engine = ProgressSyncEngine(
            RecordingOutboxDatabase(emptyList()),
            positions,
            RecordingWrites(),
            RecordingSyncedReading(),
        )

        // When
        engine.applyRemote(
            remote = remoteSnapshot().copy(observedAt = "1000"),
            accountId = "account-1",
        )

        // Then
        val stored = positions.localPositions.single()
        assertEquals(PositionEntity.ORIGIN_REMOTE, stored.origin)
        assertEquals("1970-01-01T00:00:01Z", stored.observedAt)
    }

    // --- self conflicts: shapes from a phone, ids made up -------------------------------------

    private fun selfCodec(timestamp: Long?, device: String? = "this-device") = ProgressOutboxCodec { entry ->
        entry.toProgressMutation().copy(
            snapshot = emptySnapshot().copy(timestamp = timestamp),
            sourceDevice = device?.let { ProgressSourceDevice(it, "Phone") },
        )
    }

    private fun remoteFrom(device: String?, timestamp: Long, version: String = "9") = remoteSnapshot(
        sourceDevice = device?.let { ProgressSourceDevice(it, "Phone") },
    ).copy(snapshot = emptySnapshot().copy(timestamp = timestamp), version = version)

    @Test
    fun `a rejection against this devices own newer-than-cloud upload is rebased and sent again`() = runTest {
        val entry = outboxEntry("self").copy(baseRevision = 8L)
        val outbox = RecordingOutboxDatabase(listOf(entry))
        val transport = RecordingTransport(
            pushResults = listOf(ProgressPushResult.Conflict("self", remoteFrom("this-device", timestamp = 1L))),
            laterResults = listOf(ProgressPushResult.Accepted("self", "10")),
        )

        val summary = ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading())
            .push(listOf(entry), transport, selfCodec(timestamp = 5L))

        assertTrue(outbox.conflictIds.isEmpty(), "nothing may be preserved: ${outbox.conflictIds}")
        assertEquals(listOf<String?>("8", "9"), transport.pushedBaseVersions)
        assertEquals("self", outbox.deletedIds.first())
        assertEquals(0, summary.conflictCount)
    }

    @Test
    fun `an already sent self-conflict is retried under a new id and accepted`() = runTest {
        val inFlight = outboxEntry("in-flight").copy(state = SyncOutboxEntry.STATE_DISPATCHED)
        val outbox = RecordingOutboxDatabase(listOf(inFlight))
        val transport = RecordingTransport(
            pushResults = listOf(ProgressPushResult.Conflict("in-flight", remoteFrom("this-device", timestamp = 1L))),
            acceptRebase = true,
        )

        val summary = ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading())
            .push(listOf(inFlight), transport, selfCodec(timestamp = 5L))

        assertEquals(1, summary.acknowledgedCount)
        assertEquals(2, transport.pushedMutationIds.size)
        assertEquals("in-flight", transport.pushedMutationIds.first())
        assertTrue(transport.pushedMutationIds.last() != "in-flight")
        assertEquals(transport.pushedMutationIds.last(), outbox.enqueuedIds.single())
        assertTrue(outbox.conflictIds.isEmpty())
    }

    @Test
    fun `a rejection against another device is preserved for a choice`() = runTest {
        val entry = outboxEntry("other")
        val outbox = RecordingOutboxDatabase(listOf(entry))
        val transport = RecordingTransport(
            pushResults = listOf(ProgressPushResult.Conflict("other", remoteFrom("other-device", timestamp = 1L))),
        )

        ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading())
            .push(listOf(entry), transport, selfCodec(timestamp = 5L))

        assertEquals(listOf("other"), outbox.conflictIds)
        assertTrue(outbox.baseRevisions.isEmpty())
    }

    @Test
    fun `a rejection against this devices own upload that is newer than local is still preserved`() = runTest {
        val entry = outboxEntry("older")
        val outbox = RecordingOutboxDatabase(listOf(entry))
        val transport = RecordingTransport(
            pushResults = listOf(ProgressPushResult.Conflict("older", remoteFrom("this-device", timestamp = 9L))),
        )

        ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading())
            .push(listOf(entry), transport, selfCodec(timestamp = 5L))

        assertEquals(listOf("older"), outbox.conflictIds)
    }


    @Test
    fun `a rebased write is sent under a new mutation id because the server replays the old answer`() = runTest {
        val entry = outboxEntry("self").copy(baseRevision = 8L)
        val outbox = RecordingOutboxDatabase(listOf(entry))
        val transport = RecordingTransport(
            pushResults = listOf(ProgressPushResult.Conflict("self", remoteFrom("this-device", timestamp = 1L))),
            laterResults = listOf(ProgressPushResult.Accepted("x", "10")),
        )

        ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading())
            .push(listOf(entry), transport, selfCodec(timestamp = 5L))

        assertEquals("self", transport.pushedMutationIds.first())
        assertTrue(transport.pushedMutationIds.last() != "self", "same id is answered from the server's stored conflict: ${transport.pushedMutationIds}")
        assertEquals(transport.pushedMutationIds.last(), outbox.enqueuedIds.single())
    }

    @Test
    fun `a reopened self conflict is queued under a new mutation id`() = runTest {
        val row = preserved("old")
        val outbox = RecordingOutboxDatabase(listOf(row))
        val positions = RecordingPositionDatabase()
        positions.upsertRemotePosition(entity(0.048, revision = 20L, device = "this-device", at = 1L))

        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).reopenSelfConflicts(listOf(row), selfCodec(timestamp = 5L))

        assertEquals(listOf("old"), outbox.deletedIds)
        val queued = outbox.enqueuedIds.single()
        assertTrue(queued != "old")
    }

    private fun entity(
        total: Double,
        revision: Long?,
        device: String? = null,
        at: Long? = 5L,
        generation: Long = 1L,
        inChapter: Double = total,
    ): PositionEntity = object : PositionEntity {
        override val bookUuid = "book-1"
        override val timestamp: Long? = at
        override val createdAt: String? = null
        override val updatedAt: String? = null
        override val locatorHref: String? = "c.xhtml"
        override val locatorType: String? = null
        override val locatorTitle: String? = null
        override val locatorTarget: Int? = null
        override val audioTimestampMs: Long? = null
        override val chapterIndex: Int? = null
        override val progression: Double? = inChapter
        override val totalChapters: Int? = null
        override val totalDurationMs: Long? = null
        override val totalProgression: Double? = total
        override val position: Int? = null
        override val origin: String = PositionEntity.ORIGIN_USER
        override val localGeneration = generation
        override val remoteRevision: Long? = revision
        override val sourceDeviceId: String? = device
    }

    private fun preserved(id: String, generation: Long = 1L) =
        outboxEntry(id, localGeneration = generation).copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, baseRevision = 19L)

    @Test
    fun `an already preserved self conflict with newer local is rebased onto the cloud revision`() = runTest {
        val row = preserved("old")
        val outbox = RecordingOutboxDatabase(listOf(row))
        val positions = RecordingPositionDatabase()
        positions.upsertRemotePosition(entity(0.048, revision = 20L, device = "this-device", at = 1L))

        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).reopenSelfConflicts(listOf(row), selfCodec(timestamp = 5L))

        assertEquals(listOf("old"), outbox.deletedIds)
        assertEquals(1, outbox.enqueuedIds.size)
    }

    @Test
    fun `an already preserved conflict against another device is left alone`() = runTest {
        val row = preserved("old")
        val outbox = RecordingOutboxDatabase(listOf(row))
        val positions = RecordingPositionDatabase()
        positions.upsertRemotePosition(entity(0.048, revision = 20L, device = "other-device", at = 1L))

        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).reopenSelfConflicts(listOf(row), selfCodec(timestamp = 5L))

        assertTrue(outbox.baseRevisions.isEmpty() && outbox.dispatchedIds.isEmpty() && outbox.deletedIds.isEmpty())
    }

    @Test
    fun `a preserved self conflict with a newer queued write is dropped as superseded`() = runTest {
        val row = preserved("old", generation = 1L)
        val newer = outboxEntry("newer", localGeneration = 2L)
        val outbox = RecordingOutboxDatabase(listOf(row, newer))
        val positions = RecordingPositionDatabase()
        positions.upsertRemotePosition(entity(0.048, revision = 20L, device = "this-device", at = 1L))

        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading()).reopenSelfConflicts(listOf(row), selfCodec(timestamp = 5L))

        assertEquals(listOf("old"), outbox.deletedIds)
    }

    @Test
    fun `a preserved row whose local and cloud positions are the same place is cleared`() = runTest {
        val row = preserved("same")
        val outbox = RecordingOutboxDatabase(listOf(row))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(entity(0.75, revision = 19L, generation = 3L, inChapter = 0.667))
        positions.upsertRemotePosition(entity(0.75, revision = 20L, device = "this-device", inChapter = 0.9))

        val left = com.retro99.database.api.sync.dropAgreedProgressConflicts(outbox, positions, listOf(row))

        assertTrue(left.isEmpty())
        assertEquals(listOf("same"), outbox.deletedIds)
        assertEquals(listOf(RevisionUpdate("book-1", 20L, 3L)), positions.revisionUpdates)
    }

    @Test
    fun `a preserved row at different places is kept by the same-place clearing`() = runTest {
        val row = preserved("diff")
        val outbox = RecordingOutboxDatabase(listOf(row))
        val positions = RecordingPositionDatabase()
        positions.upsertPosition(entity(0.09, revision = 3L))
        positions.upsertRemotePosition(entity(0.048, revision = 4L))

        val left = com.retro99.database.api.sync.dropAgreedProgressConflicts(outbox, positions, listOf(row))

        assertEquals(listOf(row), left)
        assertTrue(outbox.deletedIds.isEmpty())
    }

    // --- a newer local position is never replaced by an older cloud one (sign-in pull) --------

    private val requeued = mutableListOf<Long?>()
    private val requeue = LocalProgressRequeue { _, _, base ->
        requeued += base
        outboxEntry("requeued").copy(baseRevision = base, cloudUserId = null)
    }

    private fun cloud(device: String?, at: Long = 1L, revision: String = "4") =
        remoteFrom(device, at, revision).copy(snapshot = emptySnapshot().copy(timestamp = at, totalProgression = 0.048))

    private fun newerLocal() = entity(0.096, revision = 3L, device = "this-device", at = 9L, generation = 5L)

    @Test
    fun `sign-in pull keeps a newer local position and settles a preserved row of the same account by sending it again`() = runTest {
        // docs/position-ask-backward-spec.md: a pair the rule settles (keep this) leaves nothing waiting.
        val outbox = RecordingOutboxDatabase(listOf(preserved("kept")))
        val positions = RecordingPositionDatabase().apply { upsertPosition(newerLocal()) }

        val outcome = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())
            .applyRemote(cloud("this-device"), "account-1", requeueLocal = requeue)

        assertEquals(ProgressPullOutcome.PreservedLocalProgress, outcome)
        assertEquals(0.096, positions.localPositions.last().totalProgression)
        assertEquals(0.048, positions.remotePositions.last().totalProgression)
        assertEquals(listOf<Long?>(4L), requeued)
        assertEquals(listOf("kept"), outbox.deletedIds)
    }

    @Test
    fun `sign-in pull keeps a newer local position when its outbox rows belong to another account`() = runTest {
        val outbox = RecordingOutboxDatabase(listOf(preserved("kept").copy(cloudUserId = "account-0")))
        val positions = RecordingPositionDatabase().apply { upsertPosition(newerLocal()) }

        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())
            .applyRemote(cloud("this-device"), "account-1", requeueLocal = requeue)

        assertEquals(0.096, positions.localPositions.last().totalProgression)
    }

    @Test
    fun `sign-in pull keeps a newer local position with no outbox row and sends it when the cloud value is from this device`() = runTest {
        val outbox = RecordingOutboxDatabase(emptyList())
        val positions = RecordingPositionDatabase().apply { upsertPosition(newerLocal()) }

        val outcome = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())
            .applyRemote(cloud("this-device"), "account-1", requeueLocal = requeue)

        assertEquals(ProgressPullOutcome.PreservedLocalProgress, outcome)
        assertEquals(0.096, positions.localPositions.last().totalProgression)
        assertEquals(listOf<Long?>(4L), requeued)
        assertEquals(listOf("requeued"), outbox.enqueuedIds)
        assertTrue(outbox.conflictIds.isEmpty(), "same device: sent, not asked")
    }

    @Test
    fun `sign-in pull keeps a newer and further local position and sends it again when the cloud value is from another device`() = runTest {
        val outbox = RecordingOutboxDatabase(emptyList())
        val positions = RecordingPositionDatabase().apply { upsertPosition(newerLocal()) }

        ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())
            .applyRemote(cloud("other-device"), "account-1", requeueLocal = requeue)

        assertEquals(0.096, positions.localPositions.last().totalProgression)
        // Rule 3 (spec change 5): newer and further settles and is sent again, nobody is asked.
        assertEquals(listOf("requeued"), outbox.enqueuedIds)
        assertTrue(outbox.conflictIds.isEmpty(), "${outbox.conflictIds}")
    }

    @Test
    fun `sign-in pull still applies a cloud position when local is older`() = runTest {
        val outbox = RecordingOutboxDatabase(emptyList())
        val positions = RecordingPositionDatabase().apply {
            upsertPosition(entity(0.02, revision = 3L, device = "this-device", at = 1L, generation = 5L))
        }

        val outcome = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())
            .applyRemote(cloud("other-device", at = 9L), "account-1", requeueLocal = requeue)

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(0.048, positions.localPositions.last().totalProgression)
        assertTrue(outbox.enqueuedIds.isEmpty())
    }

    private fun outboxEntry(
        mutationId: String,
        entityId: String = "book-1",
        localGeneration: Long = 1L,
    ) = SyncOutboxEntry(
        mutationId = mutationId,
        cloudUserId = "account-1",
        entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
        entityId = entityId,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = "{}",
        baseRevision = 3L,
        createdAt = "2026-09-22T10:00:00Z",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        localGeneration = localGeneration,
    )

    private fun SyncOutboxEntry.toProgressMutation() = ProgressMutation(
        mutationId = mutationId,
        entityId = entityId,
        remoteBookId = "remote-book-1",
        libraryBookId = "book-1",
        kind = ProgressKind.EBOOK,
        snapshot = emptySnapshot(),
        baseVersion = baseRevision?.toString(),
        observedAt = createdAt,
    )

    private fun remoteSnapshot(
        sourceDevice: ProgressSourceDevice? = null,
    ) = RemoteProgressSnapshot(
        entityId = "book-1",
        remoteBookId = "remote-book-1",
        libraryBookId = "book-1",
        kind = ProgressKind.EBOOK,
        snapshot = emptySnapshot(),
        version = "9",
        observedAt = "2026-09-22T10:01:00Z",
        sourceDevice = sourceDevice,
    )

    private fun emptySnapshot() = ProgressSnapshot(
        timestamp = 1L,
        createdAt = "2026-09-22T10:00:00Z",
        updatedAt = "2026-09-22T10:00:00Z",
        locator = null,
        audioTimestampMs = null,
        chapterIndex = null,
        progression = null,
        totalChapters = null,
        totalDurationMs = null,
        totalProgression = null,
        position = null,
    )
}

internal class RecordingTransport(
    private val pushResults: List<ProgressPushResult> = emptyList(),
    private val fetchResults: Map<String, RemoteProgressSnapshot> = emptyMap(),
    private val onPush: suspend () -> Unit = {},
    private val laterResults: List<ProgressPushResult> = emptyList(),
    private val acceptRebase: Boolean = false,
) : ProgressSyncTransport {
    val pushedBaseVersions = mutableListOf<String?>()
    val pushedMutationIds = mutableListOf<String>()
    private var pushes = 0
    var fetchedBookIds: Set<String> = emptySet()

    override val capabilities = ProgressTransportCapabilities(
        supportsBatching = true,
        maxBatchSize = 50,
        supportsConditionalWrites = true,
        supportsIdempotency = true,
        supportsChangeFeed = true,
        supportsRemoteFetch = true,
    )

    override suspend fun fetchProgress(
        remoteBookIds: Set<String>,
    ): Map<String, RemoteProgressSnapshot> {
        fetchedBookIds = remoteBookIds
        return fetchResults
    }

    override suspend fun fetchChanges(cursor: String?, limit: Int): ProgressChangePage =
        ProgressChangePage(emptyList(), cursor, false)

    override suspend fun pushProgress(
        mutations: List<ProgressMutation>,
    ): List<ProgressPushResult> {
        onPush()
        mutations.forEach { pushedBaseVersions += it.baseVersion; pushedMutationIds += it.mutationId }
        return if (pushes++ == 0) pushResults else if (acceptRebase) {
            listOf(ProgressPushResult.Accepted(mutations.single().mutationId, "10"))
        } else laterResults
    }
}

internal class RecordingOutboxDatabase(
    initialEntries: List<SyncOutboxEntry>,
) : SyncOutboxDatabase {
    private val entries = initialEntries.toMutableList()
    val dispatchedIds = mutableListOf<String>()
    val deletedIds = mutableListOf<String>()
    val failureIds = mutableListOf<String>()

    val enqueuedIds = mutableListOf<String>()

    override suspend fun enqueue(entry: SyncOutboxEntry) {
        enqueuedIds += entry.mutationId
        entries += entry
    }

    override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit

    override suspend fun getPending(cloudUserId: String): List<SyncOutboxEntry> =
        entries.filter { it.cloudUserId == cloudUserId }

    override suspend fun getPendingIncludingUnassigned(cloudUserId: String): List<SyncOutboxEntry> =
        entries.filter { it.cloudUserId == cloudUserId || it.cloudUserId == null }

    override suspend fun rebaseQueuedProgressBaseRevision(
        cloudUserId: String,
        bookUuid: String,
        baseRevision: Long,
    ) {
        entries.indices.forEach { index ->
            val entry = entries[index]
            if (entry.cloudUserId == cloudUserId &&
                entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
                entry.entityId == bookUuid &&
                entry.state in setOf(SyncOutboxEntry.STATE_PENDING, SyncOutboxEntry.STATE_DISPATCHED) &&
                entry.baseRevision?.let { it < baseRevision } != false
            ) {
                entries[index] = entry.copy(baseRevision = baseRevision)
            }
        }
    }

    fun entry(mutationId: String): SyncOutboxEntry = entries.single { it.mutationId == mutationId }

    val baseRevisions = mutableListOf<Pair<String, Long>>()

    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) {
        baseRevisions += mutationId to baseRevision
    }

    override suspend fun markDispatched(mutationId: String) {
        dispatchedIds += mutationId
    }

    val conflictIds = mutableListOf<String>()

    override suspend fun markConflict(mutationId: String, error: String) {
        conflictIds += mutationId
        for (i in entries.indices) {
            val entry = entries[i]
            if (entry.mutationId == mutationId) entries[i] = entry.copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED)
        }
    }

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
    }

    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = Unit

    override suspend fun clearAllData() = Unit
}

internal data class RevisionUpdate(
    val bookUuid: String,
    val revision: Long,
    val expectedGeneration: Long?,
)

internal class RecordingPositionDatabase : PositionDatabase {
    val localPositions = mutableListOf<PositionEntity>()
    val remotePositions = mutableListOf<PositionEntity>()
    val deletedRemoteBookIds = mutableListOf<String>()
    val revisionUpdates = mutableListOf<RevisionUpdate>()
    var beforeResolution: suspend () -> Unit = {}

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

    override suspend fun deleteRemotePositionIfGeneration(bookUuid: String, expectedLocalGeneration: Long, throughRemoteRevision: Long?): Boolean {
        if (getPositionByBookUuid(bookUuid)?.localGeneration != expectedLocalGeneration) return false
        if (throughRemoteRevision != null && remotePositions.lastOrNull { it.bookUuid == bookUuid }?.remoteRevision?.let { it > throughRemoteRevision } == true) return false
        deleteRemotePosition(bookUuid)
        return true
    }

    override suspend fun resolvePositionConflict(
        position: PositionEntity,
        mutation: SyncOutboxEntry?,
        expectedLocalGeneration: Long,
        destinationId: String?,
        expectedPositions: ExpectedPositionConflict?,
    ): Boolean {
        beforeResolution()
        if (getPositionByBookUuid(position.bookUuid)?.localGeneration != expectedLocalGeneration) return false
        upsertPosition(position)
        deleteRemotePosition(position.bookUuid)
        return true
    }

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
    ) {
        revisionUpdates += RevisionUpdate(bookUuid, remoteRevision, expectedLocalGeneration)
        val index = localPositions.indexOfLast { it.bookUuid == bookUuid }
        val stored = localPositions.getOrNull(index) ?: return
        if (expectedLocalGeneration != null && stored.localGeneration != expectedLocalGeneration) return
        localPositions[index] = object : PositionEntity by stored {
            override val remoteRevision = remoteRevision
        }
    }

    override suspend fun upsertRemotePosition(position: PositionEntity) {
        remotePositions += position
    }

    override suspend fun getRemotePositionByBookUuid(bookUuid: String): PositionEntity? =
        remotePositions.lastOrNull { it.bookUuid == bookUuid }

    override suspend fun deleteRemotePosition(bookUuid: String) {
        deletedRemoteBookIds += bookUuid
    }

    override suspend fun getPositionByBookUuid(bookUuid: String): PositionEntity? =
        localPositions.lastOrNull { position -> position.bookUuid == bookUuid }

    override suspend fun getAllPositions(): List<PositionEntity> = localPositions.toList()

    override suspend fun deletePosition(bookUuid: String) = Unit

    override fun observePositionByBookUuid(bookUuid: String): Flow<PositionEntity?> = emptyFlow()

    override fun observeAllPositions(): Flow<List<PositionEntity>> = emptyFlow()

    override suspend fun clearAllData() = Unit
}

internal class RecordingWrites(
    initial: List<LinkedCopyWriteEntity> = emptyList(),
) : LinkedCopyWritesDatabase {
    val writes = initial.associateBy { write -> write.targetKey }.toMutableMap()

    override suspend fun replace(write: LinkedCopyWriteEntity, deleteWrittenBefore: String) {
        writes.values.removeAll { existing -> existing.writtenAt < deleteWrittenBefore }
        writes[write.targetKey] = write
    }

    override suspend fun getWrite(targetKey: String, notBefore: String): LinkedCopyWriteEntity? =
        writes[targetKey]?.takeIf { write -> write.writtenAt >= notBefore }

    override suspend fun getWriteForBook(
        bookUuid: String,
        notBefore: String,
    ): LinkedCopyWriteEntity? = writes.values
        .filter { write -> write.targetBookUuid == bookUuid && write.writtenAt >= notBefore }
        .maxByOrNull { write -> write.writtenAt }

    override suspend fun setMarker(targetKey: String, marker: String) {
        writes[targetKey]?.let { write -> writes[targetKey] = write.copy(marker = marker) }
    }
}

internal class RecordingSyncedReading : SyncedReadingDatabase {
    val records = mutableListOf<Triple<String, Double, Long>>()

    override fun observeAll(): Flow<List<SyncedReadingEntity>> = emptyFlow()

    override suspend fun record(bookUuid: String, progression: Double, atMillis: Long) {
        records += Triple(bookUuid, progression, atMillis)
    }
}
