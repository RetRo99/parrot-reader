package com.retro99.server.parrotcloud

import com.retro99.database.api.shelves.ShelfSyncRow
import com.retro99.database.api.shelves.UserShelfEntity
import com.retro99.database.api.shelves.UserShelvesDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParrotCloudShelvesSyncTest {
    private val shelves = InMemoryShelves()
    private val outbox = ShelfOutbox()
    private val sync = ParrotCloudShelvesSync(shelves, outbox)

    @Test
    fun unsyncedRowsAreQueuedOnceWithTheirPayload() = runTest {
        shelves.put(SHELF)
        sync.enqueueUnsynced(USER, NOW)
        sync.enqueueUnsynced(USER, NOW)

        val entry = outbox.entries.single()
        assertEquals("user_shelf" to "shelf-1", entry.entityType to entry.entityId)
        val payload = Json.parseToJsonElement(entry.payload).jsonObject
        assertEquals(setOf("shelf_id", "name", "position", "created_at", "updated_at", "deleted"), payload.keys)
    }

    @Test
    fun aServerWithoutTheCallTurnsShelfSyncOffQuietlyAndOtherKindsStillGo() = runTest {
        val calls = mutableListOf<String>()
        val push: suspend (String, List<SyncMutationRequest>) -> List<SyncMutationResponse> = { rpc, part ->
            calls += rpc
            if (rpc == PUSH_SHELVES_TAGS_RPC) {
                error("Could not find the function public.push_shelves_tags in the schema cache\nCode: PGRST202")
            }
            part.map { SyncMutationResponse(it.mutationId, "accepted", 7L, null, null) }
        }
        val mutations = listOf(request("m-shelf", "user_shelf"), request("m-book", "library_book"))

        val first = pushWithShelves(mutations, sync, testBookOverrideSync(), testPenStrokeSync(), push).associateBy { it.mutationId }

        assertEquals(SyncMutationResponse("m-book", "accepted", 7L, null, null), first["m-book"])
        // Dropped without a revision: the entry goes, the row stays unsynced, nothing is retried.
        assertEquals(SyncMutationResponse("m-shelf", "accepted", null, null, null), first["m-shelf"])

        calls.clear()
        pushWithShelves(mutations, sync, testBookOverrideSync(), testPenStrokeSync(), push)
        assertEquals(listOf("push_sync_changes"), calls, "no second call while shelf sync is off")

        shelves.put(SHELF)
        sync.enqueueUnsynced(USER)
        assertTrue(outbox.entries.isEmpty(), "nothing is queued while shelf sync is off")
        assertTrue(sync.isAvailable(nowMs = Long.MAX_VALUE), "and it is tried again later")
    }

    @Test
    fun otherFailuresAreRetriedLater() = runTest {
        val responses = sync.push(listOf(request("m-1", "user_shelf"))) { error("timeout") }
        assertEquals("retry_later", responses.single().status)
        assertTrue(sync.isAvailable())
    }

    @Test
    fun aRowTheServerRefusesForGoodIsNotSentAgain() = runTest {
        val responses = sync.push(listOf(request("m-1", "user_shelf"))) { part ->
            part.map { SyncMutationResponse(it.mutationId, "rejected", null, null, "invalid_shelf_item") }
        }
        assertEquals("accepted" to 0L, responses.single().status to responses.single().revision)
    }

    @Test
    fun preparePushSendsTheRowAsItIsNow() = runTest {
        val tag = ShelfSyncRow.Tag("book-1", "Cozy", 10L, 20L)
        val removed = entry(tag, SyncOutboxEntry.OPERATION_DELETE)
        val readded = entry(ShelfSyncRow.ShelfBook("shelf-1", "book-1", 0L, 1L, 1L), SyncOutboxEntry.OPERATION_DELETE)
        val gone = entry(SHELF, SyncOutboxEntry.OPERATION_UPSERT)
        shelves.put(ShelfSyncRow.ShelfBook("shelf-1", "book-1", 3L, 1L, 50L))
        outbox.entries += listOf(removed, readded, gone)

        val prepared = sync.preparePush(listOf(removed, readded, gone))

        assertEquals(listOf(removed, readded.copy(operation = "upsert", payload = prepared[1].payload)), prepared)
        assertTrue(prepared[1].payload.contains("\"position\":3"))
        assertTrue(gone !in outbox.entries, "an upsert whose row is gone is dropped")
    }

    @Test
    fun theLaterEditWinsAndTombstonesDelete() = runTest {
        shelves.put(SHELF.copy(name = "Local", updatedAt = 200L))

        sync.applyRemote("user_shelf", payload("""{"shelf_id":"shelf-1","name":"Older","updated_at":100}"""), 3L, USER)
        assertEquals("Local", (shelves.get(SHELF) as ShelfSyncRow.Shelf).name)

        sync.applyRemote("user_shelf", payload("""{"shelf_id":"shelf-1","name":"Newer","position":2,"updated_at":300}"""), 4L, USER)
        assertEquals("Newer", (shelves.get(SHELF) as ShelfSyncRow.Shelf).name)
        assertEquals(4L, shelves.revisions[SHELF.entityId])

        sync.applyRemote("user_shelf", payload("""{"shelf_id":"shelf-1","updated_at":400,"deleted":true}"""), 5L, USER)
        assertNull(shelves.get(SHELF))
    }

    @Test
    fun aPulledChangeWaitsWhileThisDeviceHasAnEditQueued() = runTest {
        outbox.entries += entry(SHELF, SyncOutboxEntry.OPERATION_DELETE)
        sync.applyRemote("user_shelf", payload("""{"shelf_id":"shelf-1","name":"Remote","updated_at":900}"""), 2L, USER)
        assertNull(shelves.get(SHELF))
    }

    @Test
    fun aConflictTakesTheServerRowOnAnEqualTime() = runTest {
        shelves.put(SHELF.copy(name = "Mine"))
        val sent = entry(SHELF.copy(name = "Mine"), SyncOutboxEntry.OPERATION_UPSERT)
        sync.onConflict(
            sent,
            SyncMutationResponse(
                sent.mutationId, "conflict", 6L,
                """{"shelf_id":"shelf-1","name":"Theirs","position":0,"updated_at":${SHELF.updatedAt},"deleted":false,"remote_revision":6}""",
                "stale_shelf_item",
            ),
        )
        assertEquals("Theirs", (shelves.get(SHELF) as ShelfSyncRow.Shelf).name)
    }

    @Test
    fun acceptedMarksTheRowSyncedUnlessItChangedSince() = runTest {
        shelves.put(SHELF)
        val sent = entry(SHELF, SyncOutboxEntry.OPERATION_UPSERT)
        shelves.put(SHELF.copy(name = "Renamed meanwhile", updatedAt = SHELF.updatedAt + 1))
        sync.onAccepted(sent, SyncMutationResponse(sent.mutationId, "accepted", 2L, null, null))
        assertNull(shelves.revisions[SHELF.entityId])

        val again = entry(shelves.get(SHELF)!!, SyncOutboxEntry.OPERATION_UPSERT)
        sync.onAccepted(again, SyncMutationResponse(again.mutationId, "accepted", 3L, null, null))
        assertEquals(3L, shelves.revisions[SHELF.entityId])
    }

    @Test
    fun payloadsMapBothWays() {
        val rows = listOf(
            SHELF,
            ShelfSyncRow.ShelfBook("shelf-1", "book-1", 4L, 11L, 12L),
            ShelfSyncRow.Tag("book-1", "Cozy", 13L, 14L),
            SMART,
            ShelfSyncRow.SavedItemTag("item-1", "First lines", 15L, 16L),
        )
        rows.forEach { row -> assertEquals(row, row.toPayload().toRow(row.entityType)) }
        assertEquals("book-1:cozy", rows[2].entityId)
        assertNull(ParrotCloudShelfItemPayload(updatedAt = 1L).toRow("user_shelf_book"))
    }

    @Test
    fun smartShelvesAndHighlightTagsGoUpAndComeDown() = runTest {
        shelves.put(SMART)
        sync.enqueueUnsynced(USER, NOW)
        val entry = outbox.entries.single()
        assertEquals("user_smart_shelf" to "smart-1", entry.entityType to entry.entityId)
        // The rules travel as a JSON object, not escaped text.
        assertEquals(1, Json.parseToJsonElement(entry.payload).jsonObject.getValue("rules").jsonObject.getValue("v").toString().toInt())

        sync.applyRemote(
            "user_saved_item_tag",
            payload("""{"saved_item_id":"item-9","tag":"Wit","created_at":3,"updated_at":4,"remote_revision":2}"""),
            2L, USER,
        )
        assertEquals(ShelfSyncRow.SavedItemTag("item-9", "Wit", 3L, 4L), shelves.get(ShelfSyncRow.SavedItemTag("item-9", "wit", 0, 0)))
        sync.applyRemote("user_saved_item_tag", payload("""{"saved_item_id":"item-9","tag":"wit","updated_at":5,"deleted":true}"""), 3L, USER)
        assertNull(shelves.get(ShelfSyncRow.SavedItemTag("item-9", "wit", 0, 0)))
        sync.applyRemote(
            "user_smart_shelf",
            payload("""{"shelf_id":"smart-2","name":"Austen","position":1,"match_all":false,"rules":{"v":1,"rules":[]},"updated_at":7}"""),
            1L, USER,
        )
        assertEquals(false, (shelves.get(SMART.copy(id = "smart-2")) as ShelfSyncRow.SmartShelf).matchAll)
    }

    @Test
    fun aKindThisAppDoesNotKnowIsSkipped() = runTest {
        // An older app: its kinds set lacks the newer ones and the adapter's dispatch has no branch for them.
        assertTrue("user_future_kind" !in SyncOutboxEntry.SHELF_ENTITY_TYPES)
        sync.applyRemote("user_future_kind", payload("""{"shelf_id":"x","name":"n","updated_at":1}"""), 1L, USER)
        assertTrue(shelves.getUnsynced().isEmpty())
        assertNull(ParrotCloudShelfItemPayload(shelfId = "x", updatedAt = 1L).toRow("user_future_kind"))
    }

    @Test
    fun aFullSmartShelfFitsTheServersPayloadLimit() {
        // 200 four-byte characters (the server's name limit) and rules at the app's 1500-byte cap.
        val value = "a".repeat(1500 - """{"v":1,"rules":[{"field":"author","values":[""]}]}""".length)
        val rules = """{"v":1,"rules":[{"field":"author","values":["$value"]}]}"""
        assertEquals(1500, rules.encodeToByteArray().size)
        val row = SMART.copy(name = "😀".repeat(200), rulesJson = rules, createdAt = Long.MAX_VALUE, updatedAt = Long.MAX_VALUE)
        val sent = Json.encodeToString(ParrotCloudShelfItemPayload.serializer(), row.toPayload())
        // jsonb's text adds a space after each ":" and ","; the server allows 3072 bytes.
        val asJsonbText = sent.encodeToByteArray().size + sent.count { it == ':' || it == ',' }
        assertTrue(asJsonbText <= 3072, "payload is $asJsonbText bytes")
    }

    @Test
    fun aMissingFunctionIsToldFromOtherErrors() {
        assertTrue(IllegalStateException("Code: PGRST202").isMissingRpc())
        assertTrue(!IllegalStateException("Code: 57014").isMissingRpc())
    }

    private fun payload(text: String) = Json.parseToJsonElement(text)

    private fun request(id: String, type: String) = SyncMutationRequest(id, type, "e-$id", "upsert", "{}", null, "2026-10-16T00:00:00Z")

    private fun entry(row: ShelfSyncRow, operation: String) = SyncOutboxEntry.new(
        entityType = row.entityType,
        entityId = row.entityId,
        operation = operation,
        payload = Json.encodeToString(ParrotCloudShelfItemPayload.serializer(), row.toPayload()),
        cloudUserId = USER,
    )

    private companion object {
        const val USER = "user-1"
        const val NOW = 1_000L
        val SHELF = ShelfSyncRow.Shelf("shelf-1", "To read", 0L, 5L, 100L)
        val SMART = ShelfSyncRow.SmartShelf(
            "smart-1", "Unread Austen", 0L, true,
            """{"v":1,"rules":[{"field":"author","values":["Jane Austen"]},{"field":"state","values":["not_started"]}]}""",
            5L, 100L,
        )
    }
}

/** Rows by key with Parrot Cloud's revision (null: not synced); applyRemote keeps the DAO's rule. */
internal class InMemoryShelves : UserShelvesDatabase {
    private val rows = linkedMapOf<String, ShelfSyncRow>()
    val revisions = mutableMapOf<String, Long>()

    fun put(row: ShelfSyncRow) {
        rows[row.entityId] = row
        revisions.remove(row.entityId)
    }

    fun get(row: ShelfSyncRow) = rows[row.entityId]

    override suspend fun getUnsynced() = rows.values.filter { it.entityId !in revisions }
    override suspend fun getCurrent(row: ShelfSyncRow) = rows[row.entityId]
    override suspend fun markSynced(sent: ShelfSyncRow, revision: Long) {
        if (rows[sent.entityId]?.updatedAt == sent.updatedAt) revisions[sent.entityId] = revision
    }

    override suspend fun applyRemote(row: ShelfSyncRow, deleted: Boolean, revision: Long): Boolean {
        val local = rows[row.entityId]
        if (local != null && local.updatedAt > row.updatedAt) return false
        if (deleted) rows.remove(row.entityId) else rows[row.entityId] = row
        revisions[row.entityId] = revision
        return true
    }

    override fun observeShelves(): Flow<List<UserShelfEntity>> = emptyFlow()
    override fun observeShelfBooks(): Flow<Map<String, List<String>>> = emptyFlow()
    override fun observeTags(): Flow<Map<String, List<String>>> = emptyFlow()
    override suspend fun createShelf(name: String) = error("not used")
    override suspend fun renameShelf(id: String, name: String) = Unit
    override suspend fun deleteShelf(id: String) = Unit
    override suspend fun reorderShelves(shelfIds: List<String>) = Unit
    override suspend fun addBookToShelf(shelfId: String, bookUuid: String) = Unit
    override suspend fun removeBookFromShelf(shelfId: String, bookUuid: String) = Unit
    override suspend fun removeShelfBooks(shelfId: String, bookUuids: Collection<String>): Map<String, ShelfSyncRow.ShelfBook> =
        error("not used")
    override suspend fun restoreShelfBooks(shelfId: String, removed: Collection<ShelfSyncRow.ShelfBook>) = error("not used")
    override suspend fun reorderShelfBooks(shelfId: String, bookUuids: List<String>) = Unit
    override suspend fun addTag(bookUuid: String, tag: String) = Unit
    override suspend fun removeTag(bookUuid: String, tag: String) = Unit
    override suspend fun applyEdits(edits: List<com.retro99.database.api.shelves.ShelfEdit>) = Unit
    override suspend fun clearAllData() = rows.clear()
}

private class ShelfOutbox : SyncOutboxDatabase {
    val entries = mutableListOf<SyncOutboxEntry>()
    override suspend fun enqueue(entry: SyncOutboxEntry) {
        entries.removeAll { it.entityType == entry.entityType && it.entityId == entry.entityId }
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

internal fun testShelvesSync() = ParrotCloudShelvesSync(InMemoryShelves(), ShelfOutbox())
