package com.retro99.reader.domain.usecase

import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.reader.domain.fakes.FakePositionDatabase
import com.retro99.reader.domain.fakes.FakeServerRegistry
import com.retro99.reader.domain.fakes.StoredPosition
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.model.toPositionDomainModel
import com.retro99.server.api.DropboxReadingPositionMutation
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.ServerType
import com.retro99.server.api.SyncJson
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Choosing this device's place for a Dropbox book queues it for Parrot Cloud like a library book's:
 * unassigned, and in the Dropbox payload shape (a Dropbox server's id names no sync account).
 */
class ResolveDropboxPositionConflictTest {
    private val database = FakePositionDatabase()
    private val resolver = ResolvePositionConflictUseCase(
        database,
        InstallationDeviceIdentity { SourceDeviceIdentity("this-device", "This phone") },
        PositionChoiceStore(com.retro99.preferences.testing.InMemoryPreferences()),
        FakeServerRegistry("dropbox-device", ServerType.Dropbox),
    )
    private val local = StoredPosition(
        bookUuid = KEY, totalProgression = 0.2, timestamp = 100L,
        observedAt = "2026-10-01T08:00:00Z", localGeneration = 4L, remoteRevision = 2L,
    )
    private val remote = local.copy(
        totalProgression = 0.6, progression = 0.6, timestamp = 200L,
        origin = PositionEntity.ORIGIN_REMOTE, remoteRevision = 9L,
        observedAt = "2026-10-02T08:00:00Z", sourceDeviceId = "tablet", deviceName = "Other tablet",
    )

    private suspend fun conflict(): ReadingProgressResult.Conflict {
        database.upsertPosition(local)
        database.upsertRemotePosition(remote)
        return ReadingProgressResult.Conflict(
            local.toPositionDomainModel("dropbox-device"), remote.toPositionDomainModel("dropbox-device"),
        )
    }

    @Test
    fun `keeping this device's place of a Dropbox book queues it unassigned`() = runTest {
        resolver.useLocal(conflict())

        val row = database.mutations.single()
        assertEquals(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, row.entityType)
        assertEquals(KEY, row.entityId)
        assertNull(row.cloudUserId)
        assertEquals(9L, row.baseRevision)
    }

    @Test
    fun `the queued choice is a Dropbox payload that remembers the place turned down`() = runTest {
        resolver.useLocal(conflict())

        val payload = SyncJson.decodeFromString<DropboxReadingPositionMutation>(database.mutations.single().payload)
        assertEquals(KEY, payload.bookKey)
        assertEquals(0.2, payload.position.totalProgression)
        assertEquals(0.6, assertNotNull(payload.dismissedRemotePosition).totalProgression)
        assertTrue("\"dismissedRemotePosition\"" in database.mutations.single().payload)
    }

    @Test
    fun `taking the other place of a Dropbox book queues nothing`() = runTest {
        resolver.useRemote(conflict())

        assertEquals(emptyList(), database.mutations)
    }

    @Test
    fun `a book of another server with a book key shaped id is not routed as Dropbox`() = runTest {
        val other = ResolvePositionConflictUseCase(
            database,
            InstallationDeviceIdentity { SourceDeviceIdentity("this-device", "This phone") },
            PositionChoiceStore(com.retro99.preferences.testing.InMemoryPreferences()),
            FakeServerRegistry("opds-1", ServerType.Opds),
        )
        database.upsertPosition(local)
        database.upsertRemotePosition(remote)

        other.useLocal(
            ReadingProgressResult.Conflict(local.toPositionDomainModel("opds-1"), remote.toPositionDomainModel("opds-1")),
        )

        val row = database.mutations.single()
        assertEquals("opds-1", row.cloudUserId)
        assertFalse("\"bookKey\"" in row.payload)
    }

    private companion object {
        const val KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    }
}
