package com.retro99.server.parrotcloud

import com.retro99.base.nowMillis
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.sync.data.LibraryBookSyncApplier
import com.retro99.sync.data.LibraryMutationSyncEngine
import com.retro99.sync.domain.LibraryBookMerger
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.SyncChange
import com.retro99.sync.domain.SyncChangePage
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParrotCloudPrepareActivitySyncTest {
    private val rows = ActivityRows()
    private val outbox = ActivityOutbox()
    private var selfName = "This phone"
    private val identity = object : InstallationDeviceIdentity {
        override fun getOrCreate() = SourceDeviceIdentity(id = ME, name = null)
        override fun selfReferenceName() = selfName
    }
    private val sync = ParrotCloudPrepareActivitySync(rows, outbox, identity, DropboxBookCheck { false }, NoDropboxCopy)
    private val now = nowMillis()

    @Test
    fun `the transport sends activity to its own call and settings and books to theirs`() = runTest {
        val calls = mutableListOf<Pair<String, List<String>>>()

        pushPartitioned(listOf(request("a", "prepare_activity"), request("s", "reader_settings"), request("b", "library_book"))) { rpc, part ->
            calls += rpc to part.map { it.mutationId }
            part.map { accepted(it.mutationId) }
        }

        assertEquals(
            listOf(
                "push_sync_changes" to listOf("b"),
                "push_reader_settings" to listOf("s"),
                "push_prepare_activity" to listOf("a"),
            ),
            calls,
        )
    }

    @Test
    fun `a failing activity call retries only its own mutations`() = runTest {
        // The live server without the migration: PostgREST answers "function not found".
        val transport = object : LibraryMutationSyncTransport {
            override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?) =
                pushPartitioned(mutations) { rpc, part ->
                    if (rpc == "push_prepare_activity") error("Could not find the function public.push_prepare_activity")
                    part.map { accepted(it.mutationId) }
                }
            override suspend fun pull(cursor: String?, limit: Int) = SyncChangePage(emptyList(), cursor, false)
        }
        val settings = outboxEntry("settings-1", SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, "font_size", "16")
        val activity = outboxEntry("activity-1", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$BOOK", "{}")
        outbox.entries += listOf(settings, activity)

        val summary = LibraryMutationSyncEngine(outbox, NoMerges, { _, _ -> false }).push(
            entries = listOf(settings, activity),
            transport = transport,
            applier = applier(),
            cursor = "0",
        )

        assertEquals(1, summary.acknowledgedCount)
        assertEquals(1, summary.retryCount)
        assertEquals(listOf("activity-1"), outbox.entries.map { it.mutationId })
        assertTrue(outbox.failures.single().second.contains("push_prepare_activity"))
    }

    @Test
    fun `a payload too large is dropped - not retried - and the batch stands`() = runTest {
        assertPermanentlyRejected("payload_too_large")
    }

    @Test
    fun `an invalid activity is dropped - not retried - and the batch stands`() = runTest {
        assertPermanentlyRejected("invalid_activity")
    }

    @Test
    fun `activity for a book not in the cloud is dropped - not retried - and the batch stands`() = runTest {
        assertPermanentlyRejected("cloud_book_not_owned")
    }

    @Test
    fun `an unsupported activity mutation is dropped - not retried - and the batch stands`() = runTest {
        assertPermanentlyRejected("unsupported_mutation")
    }

    @Test
    fun `other entity types keep retrying cloud_book_not_owned and unsupported_mutation`() = runTest {
        listOf("cloud_book_not_owned", "unsupported_mutation").forEach { reason ->
            val results = pushPartitioned(listOf(request("b", "library_book"), request("s", "reader_settings"))) { _, part ->
                part.map { SyncMutationResponse(it.mutationId, "rejected", null, null, reason) }
            }
            assertEquals(listOf("rejected", "rejected"), results.map { it.status }, reason)
        }
    }

    @Test
    fun `a later write for the same book after it is uploaded is still sent`() = runTest {
        rows.upsert(mine(lastActiveAtMs = now))
        var bookInCloud = false
        val sent = mutableListOf<String>()
        val transport = object : LibraryMutationSyncTransport {
            override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?) =
                pushPartitioned(mutations) { _, part ->
                    part.map { mutation ->
                        sent += mutation.mutationId
                        if (bookInCloud) accepted(mutation.mutationId, revision = 9L)
                        else SyncMutationResponse(mutation.mutationId, "rejected", null, null, "cloud_book_not_owned")
                    }
                }
            override suspend fun pull(cursor: String?, limit: Int) = SyncChangePage(emptyList(), cursor, false)
        }
        val engine = LibraryMutationSyncEngine(outbox, NoMerges, { _, _ -> false })

        val first = outboxEntry("first", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$BOOK", "{}")
        outbox.entries += first
        engine.push(entries = sync.preparePush(listOf(first), now), transport = transport, applier = applier(), cursor = "0")
        assertTrue(outbox.entries.isEmpty())
        assertNotNull(rows.get(ME, BOOK, "local"), "the row stays on this phone")
        assertNull(rows.get(ME, BOOK, "local")!!.remoteRevision)

        bookInCloud = true
        val later = outboxEntry("later", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$BOOK", "{}")
        outbox.entries += later
        engine.push(entries = sync.preparePush(listOf(later), now), transport = transport, applier = applier(), cursor = "0")

        assertEquals(listOf("first", "later"), sent)
        assertTrue(outbox.entries.isEmpty())
        assertEquals(9L, rows.get(ME, BOOK, "local")!!.remoteRevision)
    }

    private suspend fun assertPermanentlyRejected(reason: String) {
        val transport = object : LibraryMutationSyncTransport {
            override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?) =
                pushPartitioned(mutations) { rpc, part ->
                    part.map { mutation ->
                        if (mutation.mutationId == "bad") {
                            SyncMutationResponse(mutation.mutationId, "rejected", null, null, reason)
                        } else {
                            accepted(mutation.mutationId)
                        }
                    }
                }
            override suspend fun pull(cursor: String?, limit: Int) = SyncChangePage(emptyList(), cursor, false)
        }
        val settings = outboxEntry("settings-1", SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, "font_size", "16")
        val bad = outboxEntry("bad", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$BOOK", "{}")
        val good = outboxEntry("good", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:other-book", "{}")
        outbox.entries += listOf(settings, bad, good)

        val summary = LibraryMutationSyncEngine(outbox, NoMerges, { _, _ -> false }).push(
            entries = listOf(settings, bad, good),
            transport = transport,
            applier = applier(),
            cursor = "0",
        )

        assertEquals(3, summary.acknowledgedCount)
        assertEquals(0, summary.retryCount)
        assertTrue(outbox.entries.isEmpty())
        assertTrue(outbox.failures.isEmpty())
    }

    @Test
    fun `a queued entry is sent as the row is now - under the same mutation id`() = runTest {
        rows.upsert(mine(lastActiveAtMs = now - 60_000))
        val queued = outboxEntry("activity-1", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$BOOK", "{}")
        val first = sync.preparePush(listOf(queued)).single()
        rows.upsert(mine(lastActiveAtMs = now, chapter = "OEBPS/c4.xhtml"))

        val retried = sync.preparePush(listOf(queued)).single()

        assertEquals("activity-1", first.mutationId)
        assertEquals("activity-1", retried.mutationId)
        val payload = Json.parseToJsonElement(retried.payload).jsonObject
        assertEquals(ME, payload.getValue("device_id").jsonPrimitive.content)
        assertEquals(BOOK, payload.getValue("cloud_book_id").jsonPrimitive.content)
        assertEquals("OEBPS/c4.xhtml", payload.getValue("chapter_href").jsonPrimitive.content)
        assertEquals("phone", payload.getValue("device_kind").jsonPrimitive.content)
        assertEquals(2, payload.getValue("entered").jsonArray.size)
        assertNotNull(payload["last_active_at"])
    }

    @Test
    fun `a Dropbox twin's chapter files leave as their place in the reading order and are sent as references`() = runTest {
        val order = listOf("OEBPS/cover.xhtml", "OEBPS/c3.xhtml")
        val dropboxSync = ParrotCloudPrepareActivitySync(rows, outbox, identity, DropboxBookCheck { it == BOOK }, FakeDropboxCopy(mapOf(BOOK to order)))
        rows.upsert(mine(lastActiveAtMs = now - 60_000).copy(entered = listOf(PrepareActivityEntry("OEBPS/c3.xhtml", now - 1_000))))
        val queued = outboxEntry("activity-1", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$BOOK", "{}")

        val sent = dropboxSync.preparePush(listOf(queued)).single().payload

        assertTrue("c3" !in sent, sent)
        val payload = Json.parseToJsonElement(sent).jsonObject
        assertEquals("ch:1/2", payload.getValue("chapter_href").jsonPrimitive.content)
    }

    @Test
    fun `entries without a row - of another device or older than 14 days are dropped`() = runTest {
        rows.upsert(mine(lastActiveAtMs = now - 15 * DAY).copy(bookId = "old-book"))
        val gone = outboxEntry("m1", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:missing", "{}")
        val old = outboxEntry("m2", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:old-book", "{}")
        val other = outboxEntry("m3", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$OTHER:$BOOK", "{}")
        val unrelated = outboxEntry("m4", SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, "font_size", "16")
        outbox.entries += listOf(gone, old, other, unrelated)

        assertEquals(listOf(unrelated), sync.preparePush(listOf(gone, old, other, unrelated)))
        assertEquals(listOf("m4"), outbox.entries.map { it.mutationId })
    }

    @Test
    fun `a payload stays within 4 KiB`() = runTest {
        val longHref = "OEBPS/" + "x".repeat(200) + ".xhtml"
        rows.upsert(mine(lastActiveAtMs = now).copy(entered = (1..24).map { PrepareActivityEntry("$longHref$it", now - it) }))

        val sent = sync.preparePush(listOf(outboxEntry("m", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$BOOK", "{}"))).single()

        assertTrue(sent.payload.encodeToByteArray().size <= 4096, "${sent.payload.length} bytes")
    }

    @Test
    fun `accepted keeps the revision and a conflict is discarded`() = runTest {
        rows.upsert(mine(lastActiveAtMs = now))
        val entry = outboxEntry("m", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$BOOK", "{}")
        val applier = applier()

        applier.onAccepted(entry, accepted("m", revision = 3L))
        assertEquals(3L, rows.get(ME, BOOK, "local")?.remoteRevision)

        val stored = """{"device_id":"$ME","cloud_book_id":"$BOOK","last_active_at":"2030-01-01T00:00:00Z","chapter_href":"OEBPS/c9.xhtml"}"""
        applier.onConflict(entry, SyncMutationResponse("m", "conflict", revision = 5L, payload = stored, reason = null))
        assertTrue(applier.discardsConflict(entry))
        assertEquals("OEBPS/c3.xhtml", rows.get(ME, BOOK, "local")?.chapterHref, "this device's row is the truth")
        assertEquals(5L, rows.get(ME, BOOK, "local")?.remoteRevision)
    }

    @Test
    fun `a pulled row of another phone is kept only when newer`() = runTest {
        sync.applyRemote(remote(OTHER, "2026-10-15T10:00:00Z", "OEBPS/c5.xhtml"), revision = 2L)
        val stored = rows.get(OTHER, BOOK, "local")!!
        assertEquals("OEBPS/c5.xhtml", stored.chapterHref)
        assertEquals("tablet", stored.deviceKind)
        assertEquals(listOf(PrepareActivityEntry("OEBPS/c5.xhtml", 1_760_522_000_000L)), stored.entered)
        assertEquals(2L, stored.remoteRevision)

        sync.applyRemote(remote(OTHER, "2026-10-15T09:00:00Z", "OEBPS/c2.xhtml"), revision = 3L)
        assertEquals("OEBPS/c5.xhtml", rows.get(OTHER, BOOK, "local")?.chapterHref)

        sync.applyRemote(remote(OTHER, "2026-10-15T11:00:00.123456+00:00", "OEBPS/c6.xhtml"), revision = 4L)
        assertEquals("OEBPS/c6.xhtml", rows.get(OTHER, BOOK, "local")?.chapterHref)
    }

    private fun dropboxPull() = ParrotCloudPrepareActivitySync(
        rows, outbox, identity, DropboxBookCheck { it == BOOK },
        FakeDropboxCopy(mapOf(BOOK to listOf("OEBPS/cover.xhtml", "OEBPS/c3.xhtml", "OEBPS/c4.xhtml"))),
    )

    private fun pulled(chapter: String, vararg entered: String) = Json.parseToJsonElement(
        """{"device_id":"$OTHER","cloud_book_id":"$BOOK","chapter_href":"$chapter","last_active_at":"2026-10-15T10:00:00Z",
            "device_kind":"tablet","entered":[${entered.joinToString(",") { """{"href":"$it","at":"2026-10-15T09:53:20Z"}""" }}]}""",
    )

    @Test
    fun `a pulled chapter reference resolves to this phone's chapter file`() = runTest {
        dropboxPull().applyRemote(pulled("ch:2/3", "ch:1/3", "ch:2/3"), revision = 2L)

        val stored = rows.get(OTHER, BOOK, "local")!!
        assertEquals("OEBPS/c4.xhtml", stored.chapterHref)
        assertEquals(listOf("OEBPS/c3.xhtml", "OEBPS/c4.xhtml"), stored.entered.map { it.chapterHref })
    }

    @Test
    fun `a pulled entered reference this phone cannot place is dropped and the rest of the row stays`() = runTest {
        // ch:1/4 was made against a reading order of 4 files, this phone has 3.
        dropboxPull().applyRemote(pulled("ch:2/3", "ch:1/4", "ch:1/3"), revision = 2L)

        val stored = rows.get(OTHER, BOOK, "local")!!
        assertEquals("OEBPS/c4.xhtml", stored.chapterHref)
        assertEquals(listOf("OEBPS/c3.xhtml"), stored.entered.map { it.chapterHref })
        assertEquals("tablet", stored.deviceKind)
    }

    @Test
    fun `a pulled row whose chapter this phone cannot place is dropped because it cannot exist without a chapter`() = runTest {
        dropboxPull().applyRemote(pulled("ch:1/4", "ch:1/3"), revision = 2L)

        assertNull(rows.get(OTHER, BOOK, "local"))
    }

    @Test
    fun `an old format raw chapter path arrives on a new phone unchanged`() = runTest {
        dropboxPull().applyRemote(pulled("OEBPS/c9.xhtml", "OEBPS/c9.xhtml"), revision = 2L)

        val stored = rows.get(OTHER, BOOK, "local")!!
        assertEquals("OEBPS/c9.xhtml", stored.chapterHref)
        assertEquals(listOf("OEBPS/c9.xhtml"), stored.entered.map { it.chapterHref })
    }

    @Test
    fun `a push pass asks whether a book is Dropbox once for the whole pass`() = runTest {
        var passes = 0
        val counting = object : DropboxBookCheck {
            override suspend fun isDropbox(bookId: String) = false
            override suspend fun forPass(): DropboxBookCheck { passes++; return this }
        }
        val counted = ParrotCloudPrepareActivitySync(rows, outbox, identity, counting, NoDropboxCopy)
        rows.upsert(mine(lastActiveAtMs = now))
        rows.upsert(mine(lastActiveAtMs = now).copy(bookId = "22222222-2222-4222-8222-222222222222"))
        val queued = listOf(BOOK, "22222222-2222-4222-8222-222222222222")
            .map { outboxEntry("m-$it", SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, "$ME:$it", "{}") }

        counted.preparePush(queued)

        assertEquals(1, passes)
    }

    @Test
    fun `a pulled row of this phone is ignored`() = runTest {
        sync.applyRemote(remote(ME, "2030-01-01T00:00:00Z", "OEBPS/c9.xhtml"), revision = 9L)

        assertNull(rows.get(ME, BOOK, "local"))
    }

    @Test
    fun `sign-in sends this phone's library rows of the last 7 days once`() = runTest {
        rows.upsert(mine(lastActiveAtMs = now - DAY))
        rows.upsert(mine(lastActiveAtMs = now - 8 * DAY).copy(bookId = "week-old"))
        rows.upsert(mine(lastActiveAtMs = now - DAY).copy(bookId = "sent", remoteRevision = 4L))
        rows.upsert(mine(lastActiveAtMs = now - DAY).copy(serverId = "abs-1"))
        rows.upsert(mine(lastActiveAtMs = now - DAY).copy(deviceId = OTHER, bookId = "theirs"))

        sync.enqueueUnsynced("user-1")
        sync.enqueueUnsynced("user-1")

        val queued = outbox.entries.single()
        assertEquals(SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, queued.entityType)
        assertEquals("$ME:$BOOK", queued.entityId)
        assertEquals("user-1", queued.cloudUserId)
    }

    @Test
    fun `the web path ignores activity rows and its cursor moves past a page of only them`() = runTest {
        selfName = "This browser"
        val page = SyncChangePage(
            changes = (1..3).map { index ->
                SyncChange("prepare_activity", remote(OTHER, "2026-10-15T10:00:0${index}Z", "OEBPS/c$index.xhtml").toString(), index.toLong())
            },
            nextCursor = "3",
            hasMore = true,
        )
        val pulledFrom = mutableListOf<String?>()
        val adapter = ParrotCloudSyncPageAdapter(
            object : LibraryMutationSyncTransport {
                override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?) = emptyList<SyncMutationResponse>()
                override suspend fun pull(cursor: String?, limit: Int): SyncChangePage {
                    pulledFrom += cursor
                    return if (cursor == "0") page else SyncChangePage(emptyList(), cursor, hasMore = false)
                }
            },
        )

        var cursor = "0"
        var pages = 0
        do {
            val result = adapter.fetchPage(
                cursor = cursor,
                limit = 50,
                reportApplying = {},
                onLibraryMutationChange = { change ->
                    if (change.entityType == SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY) {
                        sync.applyRemote(Json.parseToJsonElement(change.payload), change.revision)
                    }
                },
                onProgressChange = {},
            )
            cursor = result.nextCursor!!
            pages++
        } while (result.hasMore && pages < 10)

        assertEquals(listOf<String?>("0", "3"), pulledFrom)
        assertEquals("3", cursor)
        assertTrue(rows.getAll().isEmpty())
    }

    private fun applier() = ParrotCloudLibraryMutationApplier(
        LibraryBookSyncApplier(ParrotTestLibraryBooksDatabase()),
        ParrotCloudBookLinkSync(ParrotTestBookLinksDatabase()),
        testReaderSettingsSync(),
        testSavedItemSync(),
        sync,
        testShelvesSync(),
        testBookOverrideSync(),
        testPenStrokeSync(),
    )

    private fun mine(lastActiveAtMs: Long, chapter: String = "OEBPS/c3.xhtml") = PrepareActivityEntity(
        deviceId = ME,
        bookId = BOOK,
        serverId = "local",
        chapterHref = chapter,
        lastActiveAtMs = lastActiveAtMs,
        lastListenedAtMs = lastActiveAtMs,
        deviceKind = "phone",
        voiceKind = "neural",
        voiceId = "voice-1",
        modelVersion = "v1",
        rateHundredths = 100,
        pitchHundredths = 100,
        entered = listOf(PrepareActivityEntry("OEBPS/c2.xhtml", lastActiveAtMs - 2), PrepareActivityEntry("OEBPS/c3.xhtml", lastActiveAtMs - 1)),
    )

    private fun remote(device: String, lastActiveAt: String, chapter: String): JsonElement = Json.parseToJsonElement(
        """{"device_id":"$device","cloud_book_id":"$BOOK","chapter_href":"$chapter","last_active_at":"$lastActiveAt",
            "last_listened_at":null,"device_kind":"tablet","entered":[{"href":"$chapter","at":"2025-10-15T09:53:20Z"}]}""",
    )

    private fun request(id: String, type: String) = SyncMutationRequest(id, type, "e-$id", "upsert", "{}", null, "2026-10-15T00:00:00Z")

    private fun accepted(id: String, revision: Long = 1L) = SyncMutationResponse(id, "accepted", revision, null, null)

    private fun outboxEntry(id: String, type: String, entityId: String, payload: String) =
        SyncOutboxEntry.new(type, entityId, SyncOutboxEntry.OPERATION_UPSERT, payload).copy(mutationId = id)

    private companion object {
        const val ME = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        const val OTHER = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        const val BOOK = "11111111-1111-4111-8111-111111111111"
        const val DAY = 24 * 60 * 60_000L
    }
}

internal fun testPrepareActivitySync() = ParrotCloudPrepareActivitySync(
    ActivityRows(),
    ActivityOutbox(),
    object : InstallationDeviceIdentity {
        override fun getOrCreate() = SourceDeviceIdentity(id = "test-device", name = "Test")
        override fun selfReferenceName() = "This phone"
    },
    DropboxBookCheck { false },
    NoDropboxCopy,
)

private object NoMerges : LibraryBookMerger {
    override suspend fun merge(fromId: String, intoId: String) = Unit
}

private class ActivityRows : PrepareActivityDatabase {
    private val rows = mutableMapOf<Triple<String, String, String>, PrepareActivityEntity>()
    private fun PrepareActivityEntity.key() = Triple(deviceId, bookId, serverId)
    override fun observeAll(): Flow<List<PrepareActivityEntity>> = flowOf(rows.values.toList())
    override suspend fun getAll() = rows.values.toList()
    override suspend fun get(deviceId: String, bookId: String, serverId: String) = rows[Triple(deviceId, bookId, serverId)]
    override suspend fun upsert(activity: PrepareActivityEntity) {
        rows[activity.key()] = activity
    }
    override suspend fun upsertIfNewer(activity: PrepareActivityEntity): Boolean {
        val stored = rows[activity.key()]
        if (stored != null && stored.lastActiveAtMs >= activity.lastActiveAtMs) return false
        rows[activity.key()] = activity
        return true
    }
    override suspend fun setRemoteRevision(deviceId: String, bookId: String, serverId: String, revision: Long) {
        val key = Triple(deviceId, bookId, serverId)
        rows[key]?.let { rows[key] = it.copy(remoteRevision = revision) }
    }
    override suspend fun purgeOlderThan(cutoffMs: Long) {
        rows.values.removeAll { it.lastActiveAtMs < cutoffMs }
    }
}

private class ActivityOutbox : SyncOutboxDatabase {
    val entries = mutableListOf<SyncOutboxEntry>()
    val failures = mutableListOf<Pair<String, String>>()
    override suspend fun enqueue(entry: SyncOutboxEntry) {
        entries += entry
    }
    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) {
        entries.removeAll { it.entityType == entityType && it.entityId == entityId && it.cloudUserId == entry.cloudUserId }
        entries += entry
    }
    override suspend fun getPending(cloudUserId: String) = entries.filter { it.cloudUserId == cloudUserId }
    override suspend fun getPendingIncludingUnassigned(cloudUserId: String) =
        entries.filter { it.cloudUserId == cloudUserId || it.cloudUserId == null }
    override suspend fun delete(mutationId: String) {
        entries.removeAll { it.mutationId == mutationId }
    }
    override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) {
        failures += mutationId to error
    }
    override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
    override suspend fun markDispatched(mutationId: String) = Unit
    override suspend fun markConflict(mutationId: String, error: String) = Unit
    override suspend fun deleteByEntityType(entityType: String) = Unit
    override suspend fun clearAllData() = entries.clear()
}
