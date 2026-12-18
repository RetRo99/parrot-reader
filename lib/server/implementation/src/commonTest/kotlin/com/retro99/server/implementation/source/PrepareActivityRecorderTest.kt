package com.retro99.server.implementation.source

import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.database.api.tts.TtsDeviceVoiceSentenceCompletion
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.SourceDeviceIdentity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrepareActivityRecorderTest {
    private val rows = InMemoryPrepareActivity()
    private val outbox = CoalescingOutbox()
    private var selfName = "This phone"
    private val identity = object : InstallationDeviceIdentity {
        override fun getOrCreate() = SourceDeviceIdentity(id = DEVICE, name = "Pixel 9")
        override fun selfReferenceName() = selfName
    }
    private val recorder = PrepareActivityRecorder(rows, outbox, identity)

    @Test
    fun `first forward reading makes this device's row and queues it`() = runTest {
        recorder.recordReading(BOOK, "local", "/OEBPS/c2.xhtml#p1", ReadingAdvance.Forward, atMs = T0)

        val row = rows.get(DEVICE, BOOK, "local")!!
        assertEquals("OEBPS/c2.xhtml", row.chapterHref)
        assertEquals(T0, row.lastActiveAtMs)
        assertEquals("phone", row.deviceKind)
        assertNull(row.lastListenedAtMs)
        assertEquals(emptyList(), row.entered)
        val entry = outbox.entries.single()
        assertEquals(SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY, entry.entityType)
        assertEquals("$DEVICE:$BOOK", entry.entityId)
        assertNull(entry.cloudUserId)
    }

    @Test
    fun `one write per chapter entered plus one per fifteen active minutes`() = runTest {
        recorder.recordReading(BOOK, "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0)
        outbox.sent()

        recorder.recordReading(BOOK, "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0 + 60_000)
        recorder.recordReading(BOOK, "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0 + 14 * MINUTE)
        assertEquals(0, outbox.enqueuedCount, "page turns inside 15 minutes")
        assertEquals(T0 + 14 * MINUTE, rows.get(DEVICE, BOOK, "local")!!.lastActiveAtMs)

        recorder.recordReading(BOOK, "local", "c3.xhtml", ReadingAdvance.EnteredChapter, atMs = T0 + 15 * MINUTE)
        assertEquals(1, outbox.enqueuedCount, "chapter entered")
        assertEquals(listOf(PrepareActivityEntry("c3.xhtml", T0 + 15 * MINUTE)), rows.get(DEVICE, BOOK, "local")!!.entered)

        outbox.sent()

        recorder.recordReading(BOOK, "local", "c3.xhtml", ReadingAdvance.Forward, atMs = T0 + 29 * MINUTE)
        assertEquals(0, outbox.enqueuedCount)
        recorder.recordReading(BOOK, "local", "c3.xhtml", ReadingAdvance.Forward, atMs = T0 + 31 * MINUTE)
        assertEquals(1, outbox.enqueuedCount, "fifteen minutes after the last write")
    }

    @Test
    fun `a pending write for the book is replaced - not added to`() = runTest {
        recorder.recordReading(BOOK, "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0)
        recorder.recordReading(BOOK, "local", "c3.xhtml", ReadingAdvance.EnteredChapter, atMs = T0 + MINUTE)
        recorder.recordReading(BOOK, "local", "c4.xhtml", ReadingAdvance.EnteredChapter, atMs = T0 + 2 * MINUTE)

        assertEquals(1, outbox.entries.size)
    }

    @Test
    fun `catalogue books stay on this device`() = runTest {
        recorder.recordReading(BOOK, "abs-1", "c2.xhtml", ReadingAdvance.EnteredChapter, atMs = T0)

        assertEquals("c2.xhtml", rows.get(DEVICE, BOOK, "abs-1")?.chapterHref)
        assertEquals(0, outbox.enqueuedCount)
    }

    @Test
    fun `listening records the voice and when it was heard`() = runTest {
        recorder.recordListening(heard("c2.xhtml", atMs = T0))

        val row = rows.get(DEVICE, BOOK, "local")!!
        assertEquals("c2.xhtml", row.chapterHref)
        assertEquals(T0, row.lastListenedAtMs)
        assertEquals(T0, row.lastActiveAtMs)
        assertEquals("neural", row.voiceKind)
        assertEquals("voice-1", row.voiceId)
        assertEquals("v2", row.modelVersion)
        assertEquals(120, row.rateHundredths)
        assertEquals(90, row.pitchHundredths)
        assertEquals(1, outbox.enqueuedCount)
    }

    @Test
    fun `the first listening of a read book is written at once`() = runTest {
        recorder.recordReading(BOOK, "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0)
        outbox.sent()

        recorder.recordListening(heard("c2.xhtml", atMs = T0 + MINUTE))
        recorder.recordListening(heard("c2.xhtml", atMs = T0 + 2 * MINUTE))

        assertEquals(1, outbox.enqueuedCount)
    }

    @Test
    fun `listening into another file enters it once`() = runTest {
        recorder.recordListening(heard("c2.xhtml", atMs = T0))
        recorder.recordListening(heard("c2.xhtml", atMs = T0 + 1))
        recorder.recordListening(heard("c3.xhtml", atMs = T0 + 2))
        recorder.recordListening(heard("c3.xhtml", atMs = T0 + 3))
        recorder.recordListening(heard("c2.xhtml", atMs = T0 + 4))
        recorder.recordListening(heard("c3.xhtml", atMs = T0 + 5))

        assertEquals(
            listOf(PrepareActivityEntry("c3.xhtml", T0 + 2), PrepareActivityEntry("c2.xhtml", T0 + 4)),
            rows.get(DEVICE, BOOK, "local")!!.entered,
        )
    }

    @Test
    fun `returning to a chapter already entered makes no new entry`() = runTest {
        // Only a new entry lifts a Clear queue hold, so going back and returning must not make one.
        recorder.recordReading(BOOK, "local", "c3.xhtml", ReadingAdvance.EnteredChapter, atMs = T0)
        // Straight back from c2: the step back recorded nothing, so the row still says c3.
        recorder.recordReading(BOOK, "local", "c3.xhtml", ReadingAdvance.EnteredChapter, atMs = T0 + MINUTE)
        // After paging on in c2.
        recorder.recordReading(BOOK, "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0 + 2 * MINUTE)
        recorder.recordReading(BOOK, "local", "c3.xhtml", ReadingAdvance.EnteredChapter, atMs = T0 + 3 * MINUTE)

        assertEquals(listOf(PrepareActivityEntry("c3.xhtml", T0)), rows.get(DEVICE, BOOK, "local")!!.entered)
    }

    @Test
    fun `entries keep the last seven days and at most 24`() = runTest {
        recorder.recordReading(BOOK, "local", "c0.xhtml", ReadingAdvance.EnteredChapter, atMs = T0)
        (1..30).forEach { index ->
            recorder.recordReading(BOOK, "local", "c$index.xhtml", ReadingAdvance.EnteredChapter, atMs = T0 + 8 * DAY + index)
        }

        val entered = rows.get(DEVICE, BOOK, "local")!!.entered
        assertEquals(24, entered.size)
        assertEquals("c7.xhtml", entered.first().chapterHref)
        assertEquals("c30.xhtml", entered.last().chapterHref)
    }

    @Test
    fun `a tablet says so and a browser records nothing`() = runTest {
        selfName = "This tablet"
        recorder.recordReading(BOOK, "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0)
        assertEquals("tablet", rows.get(DEVICE, BOOK, "local")?.deviceKind)

        selfName = "This browser"
        recorder.recordReading("book-2", "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0)
        recorder.recordListening(heard("c2.xhtml", atMs = T0).copy(bookId = "book-2"))
        assertNull(rows.get(DEVICE, "book-2", "local"))
    }

    @Test
    fun `a failing store never reaches the caller`() = runTest {
        rows.failing = true

        recorder.recordReading(BOOK, "local", "c2.xhtml", ReadingAdvance.Forward, atMs = T0)
        recorder.recordListening(heard("c2.xhtml", atMs = T0))

        assertTrue(outbox.entries.isEmpty())
    }

    private fun heard(href: String, atMs: Long) = TtsDeviceVoiceSentenceCompletion(
        bookId = BOOK,
        serverId = "local",
        chapterHref = href,
        completedAtMs = atMs,
        sentenceIndex = 0,
        voiceKind = "neural",
        voiceId = "voice-1",
        modelVersion = "v2",
        rateHundredths = 120,
        pitchHundredths = 90,
        sentenceCount = 10,
        contentFingerprint = "f",
    )

    private companion object {
        const val DEVICE = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        const val BOOK = "book-1"
        const val T0 = 1_800_000_000_000L
        const val MINUTE = 60_000L
        const val DAY = 24 * 60 * MINUTE
    }
}

internal class InMemoryPrepareActivity : PrepareActivityDatabase {
    val rows = mutableMapOf<Triple<String, String, String>, PrepareActivityEntity>()
    var failing = false

    private fun PrepareActivityEntity.key() = Triple(deviceId, bookId, serverId)
    override fun observeAll(): Flow<List<PrepareActivityEntity>> = flowOf(rows.values.toList())
    override suspend fun getAll() = rows.values.toList()
    override suspend fun get(deviceId: String, bookId: String, serverId: String): PrepareActivityEntity? {
        check(!failing) { "database unavailable" }
        return rows[Triple(deviceId, bookId, serverId)]
    }
    override suspend fun upsert(activity: PrepareActivityEntity) {
        check(!failing) { "database unavailable" }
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

/** Keeps pending entries; [coalesce] replaces a pending entry of the same entity. */
internal class CoalescingOutbox : SyncOutboxDatabase {
    val entries = mutableListOf<SyncOutboxEntry>()
    var enqueuedCount = 0

    fun sent() {
        entries.clear()
        enqueuedCount = 0
    }

    override suspend fun enqueue(entry: SyncOutboxEntry) {
        entries += entry
        enqueuedCount++
    }
    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) {
        val replaced = entries.removeAll {
            it.entityType == entityType && it.entityId == entityId && it.cloudUserId == entry.cloudUserId
        }
        entries += entry
        if (!replaced) enqueuedCount++
    }
    override suspend fun getPending(cloudUserId: String) = entries.filter { it.cloudUserId == cloudUserId }
    override suspend fun getPendingIncludingUnassigned(cloudUserId: String) =
        entries.filter { it.cloudUserId == cloudUserId || it.cloudUserId == null }
    override suspend fun delete(mutationId: String) {
        entries.removeAll { it.mutationId == mutationId }
    }
    override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
    override suspend fun markDispatched(mutationId: String) = Unit
    override suspend fun markConflict(mutationId: String, error: String) = Unit
    override suspend fun deleteByEntityType(entityType: String) = Unit
    override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) = Unit
    override suspend fun clearAllData() = entries.clear()
}
