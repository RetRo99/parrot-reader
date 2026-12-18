package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.getOrElse
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.reader.domain.fakes.FakePositionDatabase
import com.retro99.reader.domain.fakes.FakeReaderRepository
import com.retro99.reader.domain.fakes.FakeRepositoryProvider
import com.retro99.reader.domain.fakes.FakeSyncOutboxDatabase
import com.retro99.reader.domain.fakes.StoredPosition
import com.retro99.reader.domain.model.ConflictDecision
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.model.toPositionDomainModel
import com.retro99.reader.domain.model.toServerPosition
import com.retro99.sync.domain.ProgressAccountResolver
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Row shapes from a real phone, with made-up ids. */
class PreservedConflictOpensBookTest {
    private companion object {
        const val NEWER = "2026-10-12T10:00:00Z"
        const val OLDER = "2026-10-12T09:00:00Z"
    }

    private val thisDevice = """{"sourceDevice":{"id":"this-device","name":"Phone"}}"""

    private class Fixture(
        val database: FakePositionDatabase,
        val outbox: FakeSyncOutboxDatabase,
        val progress: GetReadingProgressWithConflictUseCase,
    )

    private suspend fun fixture(
        serverId: String,
        local: StoredPosition,
        remote: StoredPosition,
        accountForServer: String?,
    ): Fixture {
        val database = FakePositionDatabase()
        database.upsertPosition(local)
        database.upsertRemotePosition(remote)
        val repository = FakeReaderRepository(serverId)
        repository.local[local.bookUuid] = local.toPositionDomainModel(serverId).toServerPosition()
        database.mutations.add(
            SyncOutboxEntry(
                "m1", "cloud-account-uuid", SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, local.bookUuid, "upsert",
                thisDevice, remote.remoteRevision!! - 1, "2026-10-11T08:00:00Z", 0, null, "Remote progress conflict",
                state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED,
            ),
        )
        val outbox = FakeSyncOutboxDatabase(database.mutations)
        return Fixture(
            database, outbox,
            GetReadingProgressWithConflictUseCase(
                FakeRepositoryProvider(listOf(repository)), database, outbox, ProgressAccountResolver { accountForServer }, com.retro99.reader.domain.usecase.PositionChoiceStore(com.retro99.preferences.testing.InMemoryPreferences())
            ),
        )
    }

    @Test
    fun `book 1 - same place clears the preserved row without asking`() = runTest {
        val local = StoredPosition("book", totalProgression = 0.75, timestamp = 200L, localGeneration = 4L, libraryBookId = "book")
        val remote = local.copy(
            timestamp = 150L, remoteRevision = 20L, sourceDeviceId = "this-device",
            progression = 0.9, cssSelector = "#other .selector",
        )
        val f = fixture(LOCAL_SERVER_ID, local, remote, accountForServer = null)

        val result = f.progress(LOCAL_SERVER_ID, "book").getOrElse { error("$it") }
        if (result is ReadingProgressResult.Conflict) assertTrue(result.decision != ConflictDecision.Ask, "decision=${result.decision}")
        assertTrue(f.outbox.entries.isEmpty(), "preserved row must be gone: ${f.outbox.entries}")
    }

    @Test
    fun `a real conflict from another device asks for serverId local even when no account resolves`() = runTest {
        // The other device went back later: the rule asks (it no longer asks because of the row).
        val local = StoredPosition("book", totalProgression = 0.09, timestamp = 100L, observedAt = OLDER, localGeneration = 4L, libraryBookId = "book")
        val remote = StoredPosition(
            "book", totalProgression = 0.048, timestamp = 200L, observedAt = NEWER, remoteRevision = 4L, libraryBookId = "book",
            sourceDeviceId = "other-device",
        )
        val f = fixture(LOCAL_SERVER_ID, local, remote, accountForServer = null)

        val result = f.progress(LOCAL_SERVER_ID, "book").getOrElse { error("$it") }
        assertIs<ReadingProgressResult.Conflict>(result)
        assertEquals(ConflictDecision.Ask, result.decision)
        assertEquals(1, f.outbox.entries.size)
    }

    @Test
    fun `a real conflict asks for the cloud serverId when the resolver names another account`() = runTest {
        val local = StoredPosition("book", totalProgression = 0.09, timestamp = 100L, observedAt = OLDER, localGeneration = 4L, libraryBookId = "book")
        val remote = local.copy(totalProgression = 0.048, progression = 0.048, timestamp = 200L, observedAt = NEWER, remoteRevision = 4L, sourceDeviceId = "other-device")
        val f = fixture(PARROT_CLOUD_SERVER_ID, local, remote, accountForServer = "some-other-account")

        val result = f.progress(PARROT_CLOUD_SERVER_ID, "book").getOrElse { error("$it") }
        assertEquals(ConflictDecision.Ask, assertIs<ReadingProgressResult.Conflict>(result).decision)
    }

    @Test
    fun `a self made conflict where local is newer does not ask - sync will resend it`() = runTest {
        val local = StoredPosition("book", totalProgression = 0.09, timestamp = 200L, observedAt = NEWER, localGeneration = 4L, libraryBookId = "book")
        val remote = StoredPosition(
            "book", totalProgression = 0.048, timestamp = 100L, observedAt = OLDER, remoteRevision = 4L, libraryBookId = "book",
            sourceDeviceId = "this-device",
        )
        val f = fixture(LOCAL_SERVER_ID, local, remote, accountForServer = null)

        val result = f.progress(LOCAL_SERVER_ID, "book").getOrElse { error("$it") }
        if (result is ReadingProgressResult.Conflict) assertTrue(result.decision != ConflictDecision.Ask, "decision=${result.decision}")
    }
}
