package com.retro99.server.dropbox

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.ServerType
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.api.toPositionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DropboxReaderRepositoryTest {
    private val local = RecordingLocalSource()
    private val positions = BaselineOnlyPositions()
    private val repository = DropboxReaderRepository("dropbox-device", local, positions)

    @Test
    fun `the factory returns the Dropbox repository for a Dropbox server`() {
        val config = ServerConfig("dropbox-device", "Dropbox", ServerType.Dropbox, "https://api.dropboxapi.com", 0L)

        val created = DropboxReaderRepositoryFactory(local, positions).create(config)

        assertIs<DropboxReaderRepository>(created)
        assertEquals("dropbox-device", created.serverId)
    }

    @Test
    fun `saving with sync queues the place under the book key through the local source`() = runTest {
        repository.saveLocalPositionWithSync(KEY, place().copy(bookUuid = "other", serverId = "x"))

        val saved = local.queued.single()
        assertEquals(KEY, saved.bookUuid)
        assertEquals("dropbox-device", saved.serverId)
        assertEquals(emptyList(), local.plain)
    }

    @Test
    fun `saving a place taken from another device queues nothing`() = runTest {
        repository.saveLocalPosition(place())

        assertEquals(emptyList(), local.queued)
        assertEquals(1, local.plain.size)
    }

    @Test
    fun `the local place carries the Dropbox server id`() = runTest {
        local.stored[KEY] = place().copy(serverId = "")

        assertEquals("dropbox-device", repository.getLocalPosition(KEY).get()?.serverId)
        assertEquals("dropbox-device", repository.getPosition(KEY).get()?.serverId)
    }

    @Test
    fun `the remote place is the stored Parrot Cloud baseline`() = runTest {
        assertNull(repository.getRemotePosition(KEY).get())
        positions.baseline[KEY] = place().copy(totalProgression = 0.8).toPositionEntity(remoteRevision = 7L)

        val remote = repository.getRemotePosition(KEY).get()!!

        assertEquals(0.8, remote.totalProgression)
        assertEquals(7L, remote.remoteRevision)
        assertEquals(KEY, remote.bookUuid)
        assertEquals("dropbox-device", remote.serverId)
    }

    private fun place() = ServerPosition(
        bookUuid = KEY, serverId = "dropbox-device", timestamp = 1L, createdAt = null, updatedAt = null,
        locatorHref = "c.xhtml", locatorType = null, locatorTitle = null, locatorTarget = null,
        audioTimestampMs = null, chapterIndex = null, progression = 0.5, totalChapters = null,
        totalDurationMs = null, totalProgression = 0.5, position = null,
    )

    private companion object {
        const val KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    }
}

private class RecordingLocalSource : ServerPositionLocalSource {
    val stored = mutableMapOf<String, ServerPosition>()
    val queued = mutableListOf<ServerPosition>()
    val plain = mutableListOf<ServerPosition>()

    override suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?> = Ok(stored[bookUuid])
    override suspend fun savePosition(position: ServerPosition): CompletableResult {
        plain += position
        return Ok(Unit)
    }

    override suspend fun savePositionForBookKey(position: ServerPosition): CompletableResult {
        queued += position
        return Ok(Unit)
    }

    override suspend fun savePositionWithSync(position: ServerPosition, remoteAccountId: String): CompletableResult =
        error("Dropbox never queues for an account of its own")

    override suspend fun getAllPositions(): AppResult<List<ServerPosition>> = Ok(stored.values.toList())
    override suspend fun deletePosition(bookUuid: String): CompletableResult = Ok(Unit)
    override fun observePosition(bookUuid: String): Flow<ServerPosition?> = emptyFlow()
    override fun observeAllPositions(): Flow<List<ServerPosition>> = emptyFlow()
}

private class BaselineOnlyPositions : PositionDatabase {
    val baseline = mutableMapOf<String, PositionEntity>()

    override suspend fun getRemotePositionByBookUuid(bookUuid: String): PositionEntity? = baseline[bookUuid]

    override suspend fun upsertPosition(position: PositionEntity) = error("unused")
    override suspend fun upsertPositionWithMutation(position: PositionEntity, mutation: SyncOutboxEntry) = error("unused")
    override suspend fun updateRemoteRevision(bookUuid: String, remoteRevision: Long, expectedLocalGeneration: Long?) = error("unused")
    override suspend fun upsertRemotePosition(position: PositionEntity) = error("unused")
    override suspend fun deleteRemotePosition(bookUuid: String) = error("unused")
    override suspend fun getPositionByBookUuid(bookUuid: String): PositionEntity? = error("unused")
    override suspend fun getAllPositions(): List<PositionEntity> = error("unused")
    override suspend fun deletePosition(bookUuid: String) = error("unused")
    override fun observePositionByBookUuid(bookUuid: String): Flow<PositionEntity?> = emptyFlow()
    override fun observeAllPositions(): Flow<List<PositionEntity>> = emptyFlow()
    override suspend fun clearAllData() = error("unused")
}
