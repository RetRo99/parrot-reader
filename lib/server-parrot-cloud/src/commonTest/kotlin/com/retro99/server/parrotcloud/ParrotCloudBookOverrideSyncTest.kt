package com.retro99.server.parrotcloud

import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.BookOverrideSyncRow
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.api.overrides.CoverChange
import com.retro99.database.api.overrides.OverrideCover
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParrotCloudBookOverrideSyncTest {
    private val cloud = FakeOverrideCloud()
    private val a = Device(cloud)
    private val b = Device(cloud)

    @Test
    fun anEditOnOneDeviceReachesTheOtherWithItsCover() = runTest {
        val cover = OverrideCover(byteArrayOf(1, 2, 3), "image/png")
        a.db.save(BookOverrideEntity(KEY, title = "Mine", authors = "", seriesName = "S", seriesNumber = "2"), cover, at = 100)

        a.sync()
        b.sync()

        val row = b.db.getCurrent(KEY)!!
        assertEquals(BookOverrideEntity(KEY, "Mine", "", "S", "2", null, hasCover = true, updatedAt = 100), row.override)
        assertContentEquals(byteArrayOf(1, 2, 3), row.cover?.bytes)
        assertEquals("image/png", row.cover?.mediaType)
        assertTrue(a.db.getUnsynced().isEmpty(), "A's row is marked synced")
        assertTrue(b.db.getUnsynced().isEmpty(), "B does not send A's edit back")
    }

    @Test
    fun aResetOnOneDeviceRemovesTheEditOnTheOther() = runTest {
        a.db.save(BookOverrideEntity(KEY, title = "Mine"), null, at = 100)
        a.sync()
        b.sync()

        b.db.deleteOverride(KEY, at = 200)
        b.sync()
        a.sync()

        assertNull(a.db.getCurrent(KEY))
        assertEquals(true, cloud.rows[KEY]?.second, "Parrot Cloud keeps a tombstone")
    }

    @Test
    fun theLaterEditWinsWhenBothDevicesEditedOffline() = runTest {
        a.db.save(BookOverrideEntity(KEY, title = "From A"), null, at = 100)
        b.db.save(BookOverrideEntity(KEY, title = "From B"), null, at = 200)

        a.sync()
        b.sync()
        a.sync()

        assertEquals("From B", a.db.getCurrent(KEY)?.override?.title)
        assertEquals("From B", b.db.getCurrent(KEY)?.override?.title)

        // An older edit pushed later gets the stored row back.
        a.db.save(BookOverrideEntity(KEY, title = "Older"), null, at = 150)
        a.sync()
        assertEquals("From B", a.db.getCurrent(KEY)?.override?.title)
    }

    @Test
    fun aDeviceKeyAndATooLargeCoverStayOnTheDevice() = runTest {
        a.db.save(BookOverrideEntity("device:opds-1:b1", title = "Local"), null, at = 100)
        a.db.save(BookOverrideEntity(KEY, title = "Big"), OverrideCover(ByteArray(COVER_SYNC_MAX_BYTES + 1), "image/jpeg"), at = 100)
        a.sync()
        b.sync()

        assertEquals(setOf(KEY), cloud.rows.keys)
        val row = b.db.getCurrent(KEY)!!
        assertEquals("Big", row.override.title)
        assertNull(row.cover, "the other device shows the book's own cover")
        assertEquals(COVER_SYNC_MAX_BYTES + 1, a.db.getCurrent(KEY)?.cover?.bytes?.size, "A keeps its cover")
    }

    @Test
    fun aServerWithoutTheCallTurnsEditSyncOffQuietly() = runTest {
        val sync = testBookOverrideSync()
        val responses = sync.push(listOf(SyncMutationRequest("m-1", "book_override", KEY, "upsert", "{}", null, "x"))) {
            error("Could not find the function public.push_book_overrides in the schema cache\nCode: PGRST202")
        }
        assertEquals(SyncMutationResponse("m-1", "accepted", null, null, null), responses.single())
        assertFalse(sync.isAvailable())
    }

    @Test
    fun eachEditGoesInItsOwnCallAndRefusalsSettleOrRetry() = runTest {
        val sync = testBookOverrideSync()
        val calls = mutableListOf<List<String>>()
        val requests = listOf("m-1", "m-2", "m-3").map { id -> SyncMutationRequest(id, "book_override", KEY, "upsert", "{}", null, "x") }
        val responses = sync.push(requests) { part ->
            calls += part.map { it.mutationId }
            when (val id = part.single().mutationId) {
                "m-1" -> listOf(SyncMutationResponse(id, "rejected", null, null, "invalid_book_override"))
                "m-2" -> error("timeout")
                else -> listOf(SyncMutationResponse(id, "rejected", null, null, "not_permanent"))
            }
        }
        assertEquals(listOf(listOf("m-1"), listOf("m-2"), listOf("m-3")), calls)
        assertEquals(SyncMutationResponse("m-1", "accepted", 0L, null, "invalid_book_override"), responses[0])
        assertEquals(SyncMutationResponse("m-2", "retry_later", null, null, "push_book_overrides failed: timeout"), responses[1])
        assertEquals(SyncMutationResponse("m-3", "rejected", null, null, "not_permanent"), responses[2])
        assertTrue(sync.isAvailable())
    }

    @Test
    fun theWireShapeNamesEveryField() {
        val row = BookOverrideSyncRow(BookOverrideEntity(KEY, title = "T", updatedAt = 5), OverrideCover(byteArrayOf(9), "image/webp"))
        val payload = Json.parseToJsonElement(
            Json.encodeToString(ParrotCloudBookOverridePayload.serializer(), row.toPayload()),
        ).jsonObject
        assertEquals(setOf("copy_key", "title", "cover", "cover_type", "updated_at"), payload.keys.filter { payload[it].toString() != "null" }.toSet())
        assertEquals(row.override.copy(hasCover = true), row.toPayload().toRow()?.override)
        assertNull(ParrotCloudBookOverridePayload(copyKey = "device:x:y").toRow())
    }

    /** One device: its own database, outbox and sync, all talking to [cloud]. */
    private class Device(private val cloud: FakeOverrideCloud) {
        val db = InMemoryOverrides()
        private val outbox = InMemoryOutbox(db)
        private val sync = ParrotCloudBookOverrideSync(db, outbox)
        private var cursor = 0

        init {
            db.outbox = outbox
        }

        /** The pass, as ParrotCloudSyncAdapter runs it: queue, push, settle, pull. */
        suspend fun sync() {
            sync.enqueueUnsynced(USER)
            val entries = sync.preparePush(outbox.entries.toList())
            val requests = entries.map { SyncMutationRequest(it.mutationId, it.entityType, it.entityId, it.operation, it.payload, null, it.createdAt) }
            val responses = sync.push(requests) { part -> part.map(cloud::push) }.associateBy { it.mutationId }
            entries.forEach { entry ->
                val response = responses.getValue(entry.mutationId)
                when (response.status) {
                    "accepted" -> sync.onAccepted(entry, response)
                    "conflict" -> sync.onConflict(response)
                }
                outbox.delete(entry.mutationId)
            }
            cloud.changes.drop(cursor).forEach { (revision, payload) -> sync.applyRemote(payload, revision, USER) }
            cursor = cloud.changes.size
        }
    }

    private companion object {
        const val USER = "user-1"
        const val KEY = "library:book-1"
    }
}

/** push_book_overrides' rule: the later updated_at wins; an equal or older one gets the stored row. */
private class FakeOverrideCloud {
    val rows = mutableMapOf<String, Pair<Long, Boolean>>() // key -> updated_at, deleted
    private val payloads = mutableMapOf<String, String>()
    val changes = mutableListOf<Pair<Long, JsonElement>>()
    private var revision = 0L

    fun push(request: SyncMutationRequest): SyncMutationResponse {
        val sent = Json.decodeFromString(ParrotCloudBookOverridePayload.serializer(), request.payload)
            .copy(deleted = request.operation == "delete")
        val stored = rows[sent.copyKey]
        if (stored != null && stored.first >= sent.updatedAt) {
            return SyncMutationResponse(request.mutationId, "conflict", revision, payloads[sent.copyKey], "stale_book_override")
        }
        revision++
        val payload = Json.encodeToString(ParrotCloudBookOverridePayload.serializer(), sent.copy(remoteRevision = revision))
        rows[sent.copyKey] = sent.updatedAt to sent.deleted
        payloads[sent.copyKey] = payload
        changes += revision to Json.parseToJsonElement(payload)
        return SyncMutationResponse(request.mutationId, "accepted", revision, payload, null)
    }
}

/** Keeps the DAO's rules (BookOverridesSqlDelightDao): a save is unsent, a delete queues its own entry. */
internal class InMemoryOverrides : BookOverridesDatabase {
    private val rows = MutableStateFlow<Map<String, Pair<BookOverrideSyncRow, Long?>>>(emptyMap())
    var outbox: SyncOutboxDatabase? = null

    suspend fun save(override: BookOverrideEntity, cover: OverrideCover?, at: Long) {
        rows.value += override.key to (BookOverrideSyncRow(override.copy(hasCover = cover != null, updatedAt = at), cover) to null)
    }

    suspend fun deleteOverride(key: String, at: Long) {
        rows.value -= key
        outbox?.enqueue(
            SyncOutboxEntry.new("book_override", key, "delete", """{"copy_key":"$key","updated_at":$at}"""),
        )
    }

    override fun observeOverrides(): Flow<List<BookOverrideEntity>> = rows.map { it.values.map { (row, _) -> row.override } }
    override suspend fun getCover(key: String) = rows.value[key]?.first?.cover
    override suspend fun saveOverride(override: BookOverrideEntity, cover: CoverChange) = error("not used")
    override suspend fun deleteOverride(key: String) = deleteOverride(key, 0)
    override suspend fun getUnsynced() = rows.value.values.filter { it.second == null }.map { it.first }
    override suspend fun getCurrent(key: String) = rows.value[key]?.first
    override suspend fun markSynced(sent: BookOverrideSyncRow, revision: Long) {
        val (row, _) = rows.value[sent.key] ?: return
        if (row.updatedAt == sent.updatedAt) rows.value += sent.key to (row to revision)
    }

    override suspend fun applyRemote(row: BookOverrideSyncRow, deleted: Boolean, revision: Long): Boolean {
        val local = rows.value[row.key]
        if (local != null && local.first.updatedAt > row.updatedAt) return false
        if (local?.second != null && revision <= local.second!!) return false
        if (deleted) {
            if (local == null) return false
            rows.value -= row.key
        } else {
            rows.value += row.key to (row to revision)
        }
        return true
    }

    override suspend fun clearAllData() {
        rows.value = emptyMap()
    }
}

private class InMemoryOutbox(private val db: InMemoryOverrides) : SyncOutboxDatabase {
    val entries = mutableListOf<SyncOutboxEntry>()
    override suspend fun enqueue(entry: SyncOutboxEntry) {
        entries += entry
    }
    override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
    override suspend fun getPending(cloudUserId: String) = entries.toList()
    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
    override suspend fun markDispatched(mutationId: String) = Unit
    override suspend fun markConflict(mutationId: String, error: String) = Unit
    override suspend fun delete(mutationId: String) {
        entries.removeAll { it.mutationId == mutationId }
    }
    override suspend fun deleteByEntityType(entityType: String) = Unit
    override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) = Unit
    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = Unit
    override suspend fun clearAllData() = entries.clear()
}

internal fun testBookOverrideSync(): ParrotCloudBookOverrideSync {
    val db = InMemoryOverrides()
    return ParrotCloudBookOverrideSync(db, InMemoryOutbox(db))
}
