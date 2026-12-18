package com.retro99.server.kosync

import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.epub.api.XPointerRung
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncTriggerReason
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.flow.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val NOON = "2026-11-12T12:00:00Z"
private const val TEN = "2026-11-12T10:00:00Z"
private const val ELEVEN = "2026-11-12T11:00:00Z"

/** The whole path with the real engine, API and transport: only the databases, the file and the server are fakes. */
class KosyncProgressSyncAdapterTest {

    private fun KosyncInstall.koreaderIsAt(href: String, progression: Double, at: String) {
        converter.toParrotAnswer = placeAnswer(href, progression, XPointerRung.Full)
        server.koreaderPut(BOOK_DOC, "/body/DocFragment[3]/body/p[4]/text().0", 0.5, "kobo-1", "Kobo Clara", secondsAt(at))
    }

    // ---- push on close ------------------------------------------------------------------------------

    @Test
    fun `closing the book sends the place and the row is gone`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)

        val result = phone.close()

        assertEquals(SyncResult.Completed(pushedMutationCount = 1, pulledChangeCount = 0, pendingMutationCount = 0), result)
        val put = phone.server.puts.single()
        assertEquals(BOOK_DOC, put.getValue("document").jsonPrimitive.content)
        assertEquals("/body/DocFragment[2]/body/p[3]/text().0", put.getValue("progress").jsonPrimitive.content)
        assertEquals("parrot-a", put.getValue("device_id").jsonPrimitive.content)
        assertEquals("0.375", put.getValue("percentage").jsonPrimitive.content)
        assertTrue(phone.rows.isEmpty())
    }

    @Test
    fun `going to the background sends the queued place`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)

        phone.sync(SyncTriggerReason.LIFECYCLE, urgency = com.retro99.sync.domain.SyncUrgency.URGENT)

        assertEquals(1, phone.server.puts.size)
    }

    @Test
    fun `page turns while reading send nothing`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)

        phone.sync(SyncTriggerReason.ROUTINE_PROGRESS)
        phone.sync(SyncTriggerReason.LOCAL_CHANGE)

        assertEquals(0, phone.server.puts.size)
        assertEquals(1, phone.rows.size)
    }

    @Test
    fun `the periodic library sync pulls nothing`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.koreaderIsAt("ch3.xhtml", 0.5, ELEVEN)

        phone.sync(SyncTriggerReason.FOREGROUND)
        phone.sync(SyncTriggerReason.STARTUP)
        phone.sync(SyncTriggerReason.CONNECTIVITY)

        assertEquals(0, phone.server.gets.size)
    }

    @Test
    fun `no kosync account means no pass at all`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a", withAccount = false)
        phone.read("ch2.xhtml", 0.5, TEN)

        assertNull(phone.close())
        assertTrue(phone.outbox.rows.isEmpty())
    }

    @Test
    fun `a book whose file is not on this device is dropped from the queue and not sent`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a", located = emptyMap())
        phone.read("ch2.xhtml", 0.5, TEN)

        phone.close()

        assertEquals(0, phone.server.puts.size)
        assertTrue(phone.rows.isEmpty())
    }

    @Test
    fun `a push leaves the Parrot Cloud revision of the place alone`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.positions.local[BOOK_ID] = phone.positions.local.getValue(BOOK_ID).copy(remoteRevision = 7L)

        phone.close()

        assertEquals(7L, phone.positions.local.getValue(BOOK_ID).remoteRevision)
    }

    // ---- offline ---------------------------------------------------------------------------------------

    @Test
    fun `offline the place stays queued and goes out when the server is back`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.server.mode = FakeKosyncServer.Mode.Offline
        phone.read("ch2.xhtml", 0.5, TEN)

        val offline = phone.close()

        assertEquals(SyncResult.Offline(pendingMutationCount = 1), offline, "an unreachable server is reported, not hidden as Completed")
        val queued = phone.rows.single()
        assertEquals(1, queued.attemptCount)
        assertTrue(queued.lastError.orEmpty().contains("not reachable"), queued.lastError)
        assertEquals(0, phone.server.puts.size)

        phone.server.mode = FakeKosyncServer.Mode.Normal
        phone.sync(SyncTriggerReason.CONNECTIVITY)

        assertEquals(1, phone.server.puts.size)
        assertTrue(phone.rows.isEmpty())
    }

    // ---- pull on open: the rules ---------------------------------------------------------------------

    @Test
    fun `a newer place further on is taken without asking and not sent back`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        phone.koreaderIsAt("ch3.xhtml", 0.5, ELEVEN)

        val result = phone.open()

        assertIs<SyncResult.Completed>(result)
        val stored = phone.positions.local.getValue(BOOK_ID)
        assertEquals("ch3.xhtml", stored.locatorHref)
        assertEquals(0.5, stored.progression)
        assertEquals(0.625, stored.totalProgression)
        assertEquals(PositionEntity.ORIGIN_REMOTE, stored.origin)
        assertEquals("kosync:kobo-1", stored.sourceDeviceId)
        assertNull(phone.positions.remote[BOOK_ID])
        assertTrue(phone.outbox.rows.isEmpty(), "A place taken from KOReader must not be queued to go back")
        assertEquals(1, phone.server.puts.size)
    }

    @Test
    fun `a newer place further back is kept for the question and nothing is overwritten`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch3.xhtml", 0.5, TEN)
        phone.close()
        phone.koreaderIsAt("ch1.xhtml", 0.2, ELEVEN)
        val before = phone.positions.local.getValue(BOOK_ID)

        phone.open()

        assertEquals(before, phone.positions.local.getValue(BOOK_ID))
        val offered = phone.positions.remote.getValue(BOOK_ID)
        assertEquals("ch1.xhtml", offered.locatorHref)
        assertEquals("Kobo Clara", offered.deviceName)
        assertEquals(ELEVEN, offered.observedAt, "the server's time is the remote reading time")
    }

    @Test
    fun `the same place on both sides changes nothing`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        phone.koreaderIsAt("ch2.xhtml", 0.505, ELEVEN)
        val before = phone.positions.local.getValue(BOOK_ID)

        phone.open()

        assertEquals(before, phone.positions.local.getValue(BOOK_ID))
        assertNull(phone.positions.remote[BOOK_ID])
        assertTrue(phone.outbox.rows.isEmpty())
    }

    @Test
    fun `unsent reading is not replaced by a place from KOReader`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.server.mode = FakeKosyncServer.Mode.Offline
        phone.read("ch2.xhtml", 0.5, NOON)
        phone.close()
        phone.server.mode = FakeKosyncServer.Mode.Normal
        phone.koreaderIsAt("ch4.xhtml", 0.5, ELEVEN)

        phone.open()

        assertEquals("ch2.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        assertEquals(1, phone.rows.size)
    }

    // ---- pull on open: errors ---------------------------------------------------------------------------

    @Test
    fun `a server that answers 200 with a web page is an error and the place stays`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch3.xhtml", 0.5, TEN)
        phone.close()
        phone.server.mode = FakeKosyncServer.Mode.HtmlWithOk
        val before = phone.positions.local.getValue(BOOK_ID)

        val result = phone.open()

        val failed = assertIs<SyncResult.Failed>(result)
        assertTrue(failed.message.contains("KOReader sync"), failed.message)
        assertEquals(before, phone.positions.local.getValue(BOOK_ID))
        assertNull(phone.positions.remote[BOOK_ID])
    }

    @Test
    fun `a 404 on the progress is an error and never no progress`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch3.xhtml", 0.5, TEN)
        phone.server.mode = FakeKosyncServer.Mode.NotFoundJson

        val result = phone.open()

        assertIs<SyncResult.Failed>(result)
        assertEquals("ch3.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
    }

    @Test
    fun `opening a book while the server is down reports offline`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.server.mode = FakeKosyncServer.Mode.Offline

        assertIs<SyncResult.Offline>(phone.open())
    }

    @Test
    fun `a book KOReader has no place for opens without a question`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        phone.server.docs.clear()

        val result = phone.open()

        assertIs<SyncResult.Completed>(result)
        assertEquals("ch2.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        assertNull(phone.positions.remote[BOOK_ID])
    }

    // ---- echo, two devices, two destinations --------------------------------------------------------------

    @Test
    fun `a place this install pushed is not pulled back even when the local place has moved on`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        // Another destination moved the local place since; our own old push on the server must not undo it.
        phone.read("ch4.xhtml", 0.5, NOON)
        phone.outbox.rows.clear()
        val before = phone.positions.local.getValue(BOOK_ID)

        phone.open()

        assertEquals(before, phone.positions.local.getValue(BOOK_ID))
        assertNull(phone.positions.remote[BOOK_ID])
    }

    @Test
    fun `two devices follow each other and the first is not moved by its own write`() = runTest {
        val server = FakeKosyncServer()
        val phone = KosyncInstall(server, "parrot-a")
        val tablet = KosyncInstall(server, "parrot-b")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        tablet.converter.toParrotAnswer = placeAnswer("ch2.xhtml", 0.5, XPointerRung.Full)

        tablet.open()

        assertEquals("ch2.xhtml", tablet.positions.local.getValue(BOOK_ID).locatorHref)
        assertEquals("kosync:parrot-a", tablet.positions.local.getValue(BOOK_ID).sourceDeviceId)
        assertTrue(tablet.outbox.rows.isEmpty())

        tablet.read("ch4.xhtml", 0.25, NOON)
        tablet.close()
        phone.converter.toParrotAnswer = placeAnswer("ch4.xhtml", 0.25, XPointerRung.Full)
        phone.open()

        assertEquals("ch4.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        assertEquals(2, server.puts.size)
        phone.open()
        tablet.open()
        assertEquals(2, server.puts.size, "Opening again must not write anything back")
    }

    @Test
    fun `with Parrot Cloud also configured a place goes round once and stops`() = runTest {
        val server = FakeKosyncServer()
        val phone = KosyncInstall(server, "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        // Parrot Cloud's own row for the same save, bound to its account.
        val cloudRow = phone.outbox.rows.single().copy(mutationId = "cloud-row", cloudUserId = null)
        phone.outbox.rows.clear()
        phone.outbox.enqueue(cloudRow)
        phone.mirror.positionSaved(BOOK_ID)
        phone.outbox.bindUnassignedMutations("cloud-user")
        phone.positions.local[BOOK_ID] = phone.positions.local.getValue(BOOK_ID).copy(remoteRevision = 12L)

        phone.close()
        phone.open()
        phone.close()
        phone.open()

        assertEquals(1, server.puts.size)
        assertEquals(listOf("cloud-row"), phone.outbox.rows.map { it.mutationId }, "Only Parrot Cloud's own row remains, for its own pass")
        assertEquals(12L, phone.positions.local.getValue(BOOK_ID).remoteRevision)
        assertEquals("ch2.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
    }

    // ---- a queued row that the stored place has moved past ------------------------------------------------

    @Test
    fun `a queued place that a place taken from another device has replaced is not sent`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        // The person chose KOReader's place at the prompt: the stored place moved on, the queued row did not.
        phone.positions.local[BOOK_ID] = phone.positions.local.getValue(BOOK_ID).copy(
            locatorHref = "ch4.xhtml", origin = PositionEntity.ORIGIN_REMOTE, localGeneration = 9L, sourceDeviceId = "kosync:kobo-1",
        )

        phone.close()

        assertEquals(0, phone.server.puts.size)
        assertTrue(phone.rows.isEmpty())
    }

    @Test
    fun `a queued place that the person's own later choice has replaced sends the later place`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.positions.local[BOOK_ID] = phone.positions.local.getValue(BOOK_ID).copy(
            locatorHref = "ch4.xhtml", origin = PositionEntity.ORIGIN_MANUAL, localGeneration = 9L,
        )
        phone.converter.fromParrotAnswer = xpointerAnswer("/body/DocFragment[4]/body/p[1]/text().0")

        phone.close()

        assertEquals("/body/DocFragment[4]/body/p[1]/text().0", phone.server.puts.single().getValue("progress").jsonPrimitive.content)
        assertEquals("ch4.xhtml", phone.converter.fromParrotCalls.single().href)
        assertTrue(phone.rows.isEmpty())
    }

    // ---- review fixes ---------------------------------------------------------------------------------------

    @Test
    fun `a reader with only KOReader sync is moved forward even though the unassigned Parrot Cloud row never goes anywhere`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        // What ServerPositionLocalDataSource.savePosition queues for a local book: a row for Parrot Cloud, unassigned.
        phone.outbox.enqueue(
            SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK_ID, SyncOutboxEntry.OPERATION_UPSERT, "{}", localGeneration = 1L),
        )
        phone.close()
        phone.koreaderIsAt("ch3.xhtml", 0.5, ELEVEN)

        phone.open()

        assertEquals("ch3.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        assertNull(phone.positions.remote[BOOK_ID])
    }

    private fun foreignBaseline(phone: KosyncInstall, href: String) {
        phone.positions.remote[BOOK_ID] = phone.positions.local.getValue(BOOK_ID).copy(
            locatorHref = href, origin = PositionEntity.ORIGIN_REMOTE, sourceDeviceId = "cloud-device", remoteRevision = 9L,
        )
    }

    @Test
    fun `a baseline another destination left is not replaced or deleted by a pull`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        foreignBaseline(phone, "ch4.xhtml")
        val cloudQuestion = phone.positions.remote.getValue(BOOK_ID)
        for (kosync in listOf("ch3.xhtml" to 0.5, "ch1.xhtml" to 0.1, "ch2.xhtml" to 0.5)) {
            phone.koreaderIsAt(kosync.first, kosync.second, ELEVEN)
            phone.open()
            assertEquals(cloudQuestion, phone.positions.remote[BOOK_ID], "kosync answer ${kosync.first}")
        }
        assertEquals("ch2.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
    }

    @Test
    fun `a baseline another destination left survives an accepted push`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        foreignBaseline(phone, "ch4.xhtml")
        val cloudQuestion = phone.positions.remote.getValue(BOOK_ID)

        phone.close()

        assertEquals(1, phone.server.puts.size)
        assertEquals(cloudQuestion, phone.positions.remote[BOOK_ID])
    }

    @Test
    fun `the baseline kosync left itself is still replaced and cleared`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch3.xhtml", 0.5, TEN)
        phone.close()
        phone.koreaderIsAt("ch1.xhtml", 0.2, ELEVEN)
        phone.open()
        assertEquals("ch1.xhtml", phone.positions.remote.getValue(BOOK_ID).locatorHref)

        phone.koreaderIsAt("ch4.xhtml", 0.9, "2026-11-12T11:30:00Z")
        phone.open()

        assertEquals("ch4.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        assertNull(phone.positions.remote[BOOK_ID])
    }

    @Test
    fun `a slow server does not hold the book open and its answer is applied when it arrives`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        phone.koreaderIsAt("ch3.xhtml", 0.5, ELEVEN)
        phone.adapter.openWaitMillis = 50
        phone.server.delayMillis = 300

        val started = kotlin.time.TimeSource.Monotonic.markNow()
        val result = phone.open()

        assertNull(result, "an open that gave up waiting exchanged nothing yet, so it clears no earlier trouble")
        assertTrue(started.elapsedNow().inWholeMilliseconds < 250, "opening waited for the slow server")
        assertEquals("ch2.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        realDelay(900)
        assertEquals("ch3.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
    }

    @Test
    fun `a slow answer that is behind the place is left as the question`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch3.xhtml", 0.5, TEN)
        phone.close()
        phone.koreaderIsAt("ch1.xhtml", 0.2, ELEVEN)
        phone.adapter.openWaitMillis = 50
        phone.server.delayMillis = 300

        phone.open()
        realDelay(900)

        assertEquals("ch3.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        assertEquals("ch1.xhtml", phone.positions.remote.getValue(BOOK_ID).locatorHref)
    }


    // ---- a refused login, a malformed request, an outage: kept or reported, never silent ---------------

    @Test
    fun `a refused login keeps the place queued and reports it`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.server.mode = FakeKosyncServer.Mode.Unauthorized
        phone.read("ch2.xhtml", 0.5, TEN)

        val result = phone.close()

        val failed = assertIs<SyncResult.Failed>(result)
        assertTrue(failed.message.contains("sign in", ignoreCase = true), failed.message)
        assertEquals(1, phone.rows.size, "the place is still waiting")
        assertEquals(0, phone.server.puts.size)
    }

    @Test
    fun `a request the server calls malformed drops the row and reports it`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.server.mode = FakeKosyncServer.Mode.Forbidden
        phone.read("ch2.xhtml", 0.5, TEN)

        val result = phone.close()

        assertIs<SyncResult.Failed>(result)
        assertTrue(phone.rows.isEmpty())
    }

    @Test
    fun `page turns while reading exchange nothing and so report nothing`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)

        assertNull(phone.sync(SyncTriggerReason.ROUTINE_PROGRESS))
    }

    @Test
    fun `a pass with nothing queued exchanges nothing and reports nothing`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")

        assertNull(phone.sync(SyncTriggerReason.MANUAL))
    }

    // ---- open: accounts wait together, late trouble is reported -----------------------------------------

    @Test
    fun `two accounts share one wait when the server hangs`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a", extraAccounts = 1)
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.adapter.openWaitMillis = 500
        phone.server.delayMillis = 3_000

        val started = kotlin.time.TimeSource.Monotonic.markNow()
        phone.open()

        assertTrue(started.elapsedNow().inWholeMilliseconds < 800, "the waits added up: ${started.elapsedNow()}")
    }

    @Test
    fun `a late answer that fails is reported and not swallowed`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.server.mode = FakeKosyncServer.Mode.HtmlWithOk
        phone.adapter.openWaitMillis = 50
        phone.server.delayMillis = 300
        val issues = Seen<String>()
        phone.adapter.onIssue { it?.let(issues::add) }

        phone.open()
        realDelay(900)

        assertEquals(1, issues.list.size, issues.list.toString())
        assertTrue(issues.list.single().contains("not a KOReader sync server"), issues.list.single())
    }

    @Test
    fun `a late answer that fails while applying is reported`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        phone.koreaderIsAt("ch3.xhtml", 0.5, ELEVEN)
        phone.adapter.openWaitMillis = 50
        phone.server.delayMillis = 300
        phone.positions.failApplyWith = IllegalStateException("database is locked")
        val issues = Seen<String>()
        phone.adapter.onIssue { it?.let(issues::add) }

        phone.open()
        realDelay(900)

        assertEquals(1, issues.list.size, issues.list.toString())
        assertTrue(issues.list.single().contains("database is locked"), issues.list.single())
    }


    @Test
    fun `an open that located no book asks nobody and exchanged nothing`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a", located = emptyMap())

        assertNull(phone.open(), "nothing was exchanged, so an earlier outage must not be cleared by it")
        assertEquals(emptyList(), phone.server.gets)
    }

    @Test
    fun `a page turn request reads no credentials`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)

        phone.sync(SyncTriggerReason.ROUTINE_PROGRESS)
        phone.sync(SyncTriggerReason.LOCAL_CHANGE)

        assertEquals(0, phone.registry.credentialReads)
    }

    @Test
    fun `removing the account clears what it reported`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        val seen = Seen<String?>()
        phone.adapter.onIssue { seen.add(it) }

        phone.registry.signOut(SERVER_ID)
        realDelay(400)

        assertTrue(null in seen.list, seen.list.toString())
    }

    @Test
    fun `a sync with no account clears what it reported`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a", withAccount = false)
        val seen = Seen<String?>()
        phone.adapter.onIssue { seen.add(it) }

        assertNull(phone.sync(SyncTriggerReason.MANUAL))

        assertTrue(null in seen.list, seen.list.toString())
    }

    // ---- one row per place --------------------------------------------------------------------------------

    @Test
    fun `a stored place that moved past the queued row replaces it through coalesce and not a second row`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.read("ch2.xhtml", 0.5, TEN)
        // A choice at the open-book prompt stored a newer place of the person's own and queued nothing.
        phone.positions.local[BOOK_ID] = phone.positions.local.getValue(BOOK_ID).copy(localGeneration = 7L, locatorHref = "ch3.xhtml", totalProgression = 0.6)
        phone.outbox.enqueued.clear()

        phone.close()

        assertEquals(emptyList(), phone.outbox.enqueued.map { it.mutationId }, "the replacement is coalesced, not enqueued beside another row")
        assertEquals(1, phone.server.puts.size)
    }

    /**
     * What an issue listener was told. The adapter reports from its own background collector as well as from the sync, on
     * other threads, so a plain list threw ConcurrentModificationException when the failure message was built (QA-BUG-1199).
     */
    private class Seen<T> {
        private val items = kotlinx.coroutines.flow.MutableStateFlow<List<T>>(emptyList())
        val list: List<T> get() = items.value
        fun add(item: T): Boolean { items.update { it + item }; return true }
    }

    private suspend fun realDelay(millis: Long) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(millis) }

    @Test
    fun `an open that gave up waiting says it is still waiting until the answer arrives`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.koreaderIsAt("ch3.xhtml", 0.5, ELEVEN)
        phone.adapter.openWaitMillis = 50
        phone.server.delayMillis = 300

        phone.open()
        assertTrue(phone.issues.openStillWaiting)

        realDelay(900)
        assertEquals(false, phone.issues.openStillWaiting)
    }

    @Test
    fun `a later open answered in time does not clear another open that is still waiting`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.koreaderIsAt("ch3.xhtml", 0.5, ELEVEN)
        phone.adapter.openWaitMillis = 50
        phone.server.delayMillis = 1500
        phone.open()
        assertTrue(phone.issues.openStillWaiting)

        phone.server.delayMillis = 0
        phone.adapter.openWaitMillis = 5000
        phone.open()

        assertTrue(phone.issues.openStillWaiting, "the first open has not been answered yet")
    }

    @Test
    fun `an open that was answered in time is not still waiting`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.koreaderIsAt("ch3.xhtml", 0.5, ELEVEN)

        phone.open()

        assertEquals(false, phone.issues.openStillWaiting)
    }
}
