package com.retro99.server.parrotcloud

import com.retro99.base.book.DropboxChapterRef
import com.retro99.base.text.chapterHrefKey
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.DropboxReadingPositionMutation
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.SyncJson
import com.retro99.server.api.toPositionEntity
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.RemoteProgressSnapshot
import com.retro99.sync.domain.SyncChange
import com.retro99.sync.domain.SyncChangePage
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reading places of Dropbox books through Parrot Cloud (docs/dropbox-progress-sync-plan.md, Run 2). */
class ParrotCloudDropboxProgressTest {
    private val json = SyncJson
    private val places = DropboxPlaces(StoredPositions(), FakeDropboxCopy(mapOf(KEY to ORDER)), NOT_A_TWIN)

    /** What the transport sends for [mutations]: the push body after [DropboxPlaces.forPush]. */
    private suspend fun sentBody(vararg mutations: ProgressMutation) = progressPushBody(places.forPush(mutations.toList())).toString()

    @Test
    fun `a Dropbox mutation is sent with exactly these keys`() = runTest {
        val body = sentBody(mutation())

        assertEquals(
            Json.parseToJsonElement(
                """{"mutations":[{"mutation_id":"m-1","entity_type":"dropbox_reading_position","entity_id":"$KEY",
                "operation":"upsert","payload":{"book_key":"$KEY","position":{"timestamp":1700000000000,
                "createdAt":"2026-11-03T10:00:00Z","updatedAt":"2026-11-03T10:01:00Z","locatorHref":"$REF",
                "locatorType":"application/xhtml+xml","locatorTarget":null,"cssSelector":null,
                "audioTimestampMs":null,"chapterIndex":null,"progression":0.25,"totalChapters":20,
                "totalDurationMs":null,"totalProgression":0.3,"position":null,"bookTimeMs":null},
                "source_device":{"id":"dev-1","name":"Pixel 9"}},"base_revision":4,
                "created_at":"2026-11-03T10:01:00Z"}],"client_cursor":0}""",
            ),
            Json.parseToJsonElement(body),
        )
    }

    @Test
    fun `a Dropbox request holds no title and no per device id`() = runTest {
        val body = sentBody(mutation())

        listOf("locatorTitle", "Chapter 5", "serverId", "bookUuid", "libraryBookId", "library_book_id", "remoteRevision")
            .forEach { assertFalse(it in body, "$it must not be sent") }
    }

    @Test
    fun `a Dropbox request carries no word of the chapter file name`() = runTest {
        val body = sentBody(mutation())

        listOf("ch05", "OEBPS", ".xhtml", "p12").forEach { assertFalse(it in body, "$it must not be sent") }
        assertEquals("ch:1/3", pushedHref(body), "the chapter is its place in the reading order")
    }

    @Test
    fun `a chapter this phone cannot place goes as the unknown reference and a path never leaves`() = runTest {
        val gone = DropboxPlaces(StoredPositions(), NoDropboxCopy, NOT_A_TWIN)

        assertEquals(DropboxChapterRef.UNKNOWN, pushedHref(progressPushBody(gone.forPush(listOf(mutation()))).toString()))
        // Even a mutation that skipped forPush leaves without its path.
        assertEquals("null", pushedHref(progressPushBody(listOf(mutation())).toString()))
    }

    @Test
    fun `a hashed reference of round 2 goes out as the unknown reference`() = runTest {
        val hashed = "ch:" + "dropbox-chapter:$KEY:OEBPS/ch05.xhtml".encodeUtf8().sha256().hex().take(24)
        val queued = mutation().let { it.copy(snapshot = it.snapshot.copy(locator = it.snapshot.locator!!.copy(href = hashed))) }

        assertEquals(DropboxChapterRef.UNKNOWN, pushedHref(sentBody(queued)))
    }

    @Test
    fun `the book is read once per pass whatever the number of places of it`() = runTest {
        val copy = FakeDropboxCopy(mapOf(KEY to ORDER))
        val counting = DropboxPlaces(StoredPositions(), copy, NOT_A_TWIN)

        counting.forPush(listOf(mutation(), mutation().copy(mutationId = "m-2")))

        assertEquals(1, copy.reads)
    }

    @Test
    fun `one push reads element IDs once for each chapter of each book`() = runTest {
        val (firstChapter, nextChapter) = ORDER.drop(1)
        val secondBook = "b".repeat(KEY.length)
        val copy = FakeDropboxCopy(
            orders = mapOf(KEY to ORDER, secondBook to ORDER),
            elements = mapOf(firstChapter to listOf("p12", "p13")),
        )
        val places = DropboxPlaces(StoredPositions(), copy, NOT_A_TWIN)
        val first = mutation()
        val locator = requireNotNull(first.snapshot.locator)
        val anotherPlace = first.copy(mutationId = "m-2", snapshot = first.snapshot.copy(locator = locator.copy(cssSelector = "#p13")))
        val differentChapter = first.copy(mutationId = "m-3", snapshot = first.snapshot.copy(locator = locator.copy(href = nextChapter)))
        val differentBook = first.copy(mutationId = "m-4", entityId = secondBook, remoteBookId = secondBook)
        val batch = listOf(first, anotherPlace, differentChapter, differentChapter.copy(mutationId = "m-5"), differentBook)

        val sent = places.forPush(batch)

        val chapterReads = listOf(KEY to firstChapter, KEY to nextChapter, secondBook to firstChapter)
        assertEquals(chapterReads, copy.elementReads)
        assertEquals(listOf("el:0-2", "el:1-2", null, null, "el:0-2"), sent.map { it.snapshot.locator?.cssSelector })

        places.forPush(batch)
        assertEquals(chapterReads + chapterReads, copy.elementReads)
    }

    @Test
    fun `a push and the answers to it share one read of the book`() = runTest {
        val copy = FakeDropboxCopy(mapOf(KEY to ORDER))
        val counting = DropboxPlaces(StoredPositions(), copy, NOT_A_TWIN)
        val orders = HashMap<String, List<String>?>()

        counting.forPush(listOf(mutation()), orders)
        counting.onPull(remote("ch:2/3"), orders)

        assertEquals(1, copy.reads)
    }

    @Test
    fun `a structural selector goes and an id or class selector stays home`() = runTest {
        fun withSelector(selector: String) = mutation().let { it.copy(snapshot = it.snapshot.copy(locator = it.snapshot.locator!!.copy(cssSelector = selector))) }

        assertTrue("\"cssSelector\":\"body > :nth-child(3) > p:nth-child(12)\"" in sentBody(withSelector("body > :nth-child(3) > p:nth-child(12)")))
        listOf("#emma-ch5", "p.emma_ch05", "[id=emma]", "#p12").forEach { selector ->
            assertTrue("\"cssSelector\":null" in sentBody(withSelector(selector)), selector)
        }
    }

    @Test
    fun `a library mutation and a place already holding a reference are not read against the book`() = runTest {
        val copy = FakeDropboxCopy(mapOf(KEY to ORDER))
        val counting = DropboxPlaces(StoredPositions(), copy, NOT_A_TWIN)
        val library = mutation().copy(libraryBookId = LIBRARY_BOOK, remoteBookId = LIBRARY_BOOK, entityId = LIBRARY_BOOK)
        val ref = mutation().let { it.copy(snapshot = it.snapshot.copy(locator = it.snapshot.locator!!.copy(href = "ch:4/9", cssSelector = null))) }

        val sent = counting.forPush(listOf(library, ref))

        assertEquals(0, copy.reads)
        assertEquals(library, sent[0])
        assertEquals("ch:4/9", sent[1].snapshot.locator?.href)
    }

    @Test
    fun `a dictionary of chapter names and the public book key do not give back the chapter of a pushed place`() = runTest {
        val href = pushedHref(sentBody(mutation()))
        // The server stores the book key, so whoever reads its database can hash any guess the way a phone would.
        val guesses = listOf("OEBPS/ch01.xhtml", "OEBPS/ch05.xhtml", "OEBPS/chapter5.xhtml", "Text/ch05.xhtml")
        val found = guesses.firstOrNull { guess ->
            "ch:" + "dropbox-chapter:$KEY:${chapterHrefKey(guess)}".encodeUtf8().sha256().hex().take(24) == href
        }

        assertNull(found, "the chapter reference $href was reversed to $found")
    }

    @Test
    fun `a pulled reference this phone could not resolve goes out again unchanged`() = runTest {
        val stored = ServerPosition(
            bookUuid = KEY, serverId = "dropbox-device", timestamp = 5L, createdAt = null, updatedAt = null,
            locatorHref = "ch:3/9", locatorType = null, locatorTitle = null, locatorTarget = null,
            audioTimestampMs = null, chapterIndex = null, progression = 0.5, totalChapters = null,
            totalDurationMs = null, totalProgression = 0.5, position = null,
            sourceDeviceId = "dev-1", deviceName = "Pixel 9",
        ).toPositionEntity(remoteRevision = 2L, localGeneration = 3L)

        val queued = parrotRequeueLocalProgress(json).entry(stored, USER, 2L)!!
        val body = sentBody(parrotProgressCodec(json).decode(queued))

        assertEquals("ch:3/9", pushedHref(body))
    }

    @Test
    fun `the place of a Dropbox book's library twin leaves with no chapter title and no chapter path`() = runTest {
        val twin = mutation().copy(libraryBookId = TWIN, remoteBookId = TWIN, entityId = TWIN)
        val copy = FakeDropboxCopy(mapOf(TWIN to ORDER))

        val body = progressPushBody(DropboxPlaces(StoredPositions(), copy, DropboxBookCheck { it == TWIN }).forPush(listOf(twin))).toString()

        assertTrue("\"entity_type\":\"reading_position\"" in body)
        listOf("Chapter 5", "ch05", "OEBPS", "p12").forEach { assertFalse(it in body, "$it must not be sent, body $body") }
    }

    @Test
    fun `a pulled place of a Dropbox book's library twin is stored with this phone's chapter file`() = runTest {
        val copy = FakeDropboxCopy(mapOf(TWIN to ORDER), titles = mapOf("OEBPS/ch06.xhtml" to "Chapter 6"))
        val pulled = remote("ch:2/3").copy(entityId = TWIN, remoteBookId = TWIN, libraryBookId = TWIN)

        val stored = DropboxPlaces(StoredPositions(), copy, DropboxBookCheck { it == TWIN }).onPull(pulled).snapshot.locator

        assertEquals("OEBPS/ch06.xhtml", stored?.href)
        assertEquals("Chapter 6", stored?.title)
    }

    @Test
    fun `a library mutation is still sent as a reading_position`() {
        val library = mutation().copy(libraryBookId = LIBRARY_BOOK, remoteBookId = LIBRARY_BOOK, entityId = LIBRARY_BOOK)

        val entry = progressPushBody(listOf(library)).toString().let { Json.parseToJsonElement(it) }
            .jsonObject.getValue("mutations").toString()

        assertTrue("\"entity_type\":\"reading_position\"" in entry)
        assertTrue("\"library_book_id\":\"$LIBRARY_BOOK\"" in entry)
    }

    @Test
    fun `a Dropbox row is kept as it is and a bad book key is dropped`() = runTest {
        val row = dropboxRow("m-1")

        assertEquals(row, row.cloudReadingPositionEntry(json, ParrotTestLibraryBooksDatabase()))
        val bad = row.copy(payload = row.payload.replace(KEY, "NOT-A-KEY"))
        assertNull(bad.cloudReadingPositionEntry(json, ParrotTestLibraryBooksDatabase()))
    }

    @Test
    fun `a Dropbox place with no place in it is dropped because the server refuses it for good`() = runTest {
        val empty = dropboxRow("m-1").withPlace { it.copy(locatorHref = "", progression = null, totalProgression = null) }
        val noHref = dropboxRow("m-2").withPlace { it.copy(locatorHref = null, progression = null, totalProgression = null) }

        assertNull(empty.cloudReadingPositionEntry(json, ParrotTestLibraryBooksDatabase()))
        assertNull(noHref.cloudReadingPositionEntry(json, ParrotTestLibraryBooksDatabase()))
    }

    @Test
    fun `a Dropbox place held by a progression alone is kept`() = runTest {
        val listening = dropboxRow("m-1").withPlace { it.copy(locatorHref = null, totalProgression = 0.4, audioTimestampMs = 5L) }

        assertEquals(listening, listening.cloudReadingPositionEntry(json, ParrotTestLibraryBooksDatabase()))
    }

    @Test
    fun `a text key over 1024 characters is left out of the request and the place still goes`() = runTest {
        val long = "x".repeat(1025)
        val body = sentBody(mutation().let { it.copy(snapshot = it.snapshot.copy(locator = it.snapshot.locator!!.copy(cssSelector = long))) })

        assertFalse(long in body)
        assertTrue("\"locatorHref\":\"$REF\"" in body)
        assertTrue("\"cssSelector\":null" in body)
    }

    @Test
    fun `a Dropbox row is pushed and never takes the library book gone path`() = runTest {
        val outbox = MemoryOutbox(dropboxRow("m-1"))
        val preflight = SyncOutboxPreflight(outbox)
        val sent = mutableListOf<String>()

        pushParrotCloudProgress(
            preflight.selectEligible(USER, maxEntries = 50),
            outbox,
            ParrotTestLibraryBooksDatabase(),
            json,
        ) { entries ->
            entries.forEach { sent += it.mutationId }
            // what the server says to a library position of an unknown book
            outbox.rows.indices.forEach { outbox.rows[it] = outbox.rows[it].copy(lastError = "library_book_not_found") }
            entries.size
        }

        assertEquals(listOf("m-1"), sent)
        assertEquals(1, preflight.pendingCount(USER), "the row stays for the engine's retry")
    }

    @Test
    fun `older Dropbox places of a book collapse to the newest`() = runTest {
        val outbox = MemoryOutbox(dropboxRow("old", generation = 1L), dropboxRow("new", generation = 2L))
        val sent = mutableListOf<String>()

        pushParrotCloudProgress(outbox.rows.toList(), outbox, ParrotTestLibraryBooksDatabase(), json) { entries ->
            entries.forEach { sent += it.mutationId }
            entries.size
        }

        assertEquals(listOf("new"), sent)
        assertEquals(listOf("new"), outbox.rows.map { it.mutationId })
    }

    @Test
    fun `the codec reads a Dropbox row as a mutation with no library book id`() {
        val decoded = parrotProgressCodec(json).decode(dropboxRow("m-1", baseRevision = 4L))

        assertEquals(KEY, decoded.remoteBookId)
        assertEquals(KEY, decoded.entityId)
        assertNull(decoded.libraryBookId)
        assertEquals("4", decoded.baseVersion)
        assertEquals("OEBPS/ch05.xhtml", decoded.snapshot.locator?.href)
        assertEquals(ProgressSourceDevice("dev-1", "Pixel 9"), decoded.sourceDevice)
    }

    @Test
    fun `the closing push of a page carries a Dropbox place`() = runTest {
        val rows = listOf(dropboxRow("m-1"))

        val mutations = rows.progressReadyToSendAlone()
            .mapNotNull { it.cloudReadingPositionEntry(json, ParrotTestLibraryBooksDatabase()) }
            .map(parrotProgressCodec(json)::decode)
        val ready = readyProgressPush(mutations, "https://x/rpc/push_sync_changes", "key", "token")

        assertNotNull(ready)
        assertTrue("\"entity_type\":\"dropbox_reading_position\"" in ready.body)
    }

    @Test
    fun `a refused Dropbox write answers with the Dropbox shape`() {
        val remote = conflictRemoteSnapshot(json.parseToJsonElement(PULLED_PAYLOAD), revision = 9L)

        assertNull(remote.libraryBookId)
        assertEquals(KEY, remote.remoteBookId)
        assertEquals(KEY, remote.entityId)
        assertEquals("9", remote.version)
        assertEquals(0.0125, remote.snapshot.totalProgression)
        assertEquals("device-1", remote.sourceDevice?.id)
    }

    @Test
    fun `a refused library write still answers with the library shape`() {
        val payload = """{"library_book_id":"$LIBRARY_BOOK","position":{"bookUuid":"$LIBRARY_BOOK","serverId":"parrot-cloud","timestamp":1,"createdAt":null,"updatedAt":null,"locatorHref":"c.xhtml","locatorType":null,"locatorTitle":null,"locatorTarget":null,"audioTimestampMs":null,"chapterIndex":null,"progression":0.5,"totalChapters":null,"totalDurationMs":null,"totalProgression":0.5,"position":null}}"""

        val remote = conflictRemoteSnapshot(json.parseToJsonElement(payload), revision = 3L)

        assertEquals(LIBRARY_BOOK, remote.libraryBookId)
    }

    @Test
    fun `a rule 3 requeue of a Dropbox place goes out as a Dropbox row`() = runTest {
        val stored = ServerPosition(
            bookUuid = KEY, serverId = "dropbox-device", timestamp = 5L, createdAt = null, updatedAt = null,
            locatorHref = "c.xhtml", locatorType = null, locatorTitle = null, locatorTarget = null,
            audioTimestampMs = null, chapterIndex = null, progression = 0.5, totalChapters = null,
            totalDurationMs = null, totalProgression = 0.5, position = null,
            sourceDeviceId = "dev-1", deviceName = "Pixel 9",
        ).toPositionEntity(remoteRevision = 2L, localGeneration = 3L)

        val queued = parrotRequeueLocalProgress(json).entry(stored, USER, 2L)!!

        val payload = json.decodeFromString<DropboxReadingPositionMutation>(queued.payload)
        assertEquals(KEY, payload.bookKey)
        assertEquals(KEY, queued.entityId)
        assertEquals(2L, queued.baseRevision)
    }

    @Test
    fun `a rule 3 requeue of a library place is still a library row`() = runTest {
        val stored = ServerPosition(
            bookUuid = LIBRARY_BOOK, serverId = "local", libraryBookId = LIBRARY_BOOK, timestamp = 5L,
            createdAt = null, updatedAt = null, locatorHref = "c.xhtml", locatorType = null, locatorTitle = null,
            locatorTarget = null, audioTimestampMs = null, chapterIndex = null, progression = 0.5,
            totalChapters = null, totalDurationMs = null, totalProgression = 0.5, position = null,
        ).toPositionEntity(remoteRevision = 2L, localGeneration = 3L)

        val queued = parrotRequeueLocalProgress(json).entry(stored, USER, 2L)!!

        assertEquals(LIBRARY_BOOK, json.decodeFromString<ParrotCloudReadingPositionPayload>(queued.payload).libraryBookId)
    }

    @Test
    fun `a pulled Dropbox change reaches the engine with no library book id`() = runTest {
        val progress = mutableListOf<RemoteProgressSnapshot>()
        val library = mutableListOf<String>()

        val page = pageAdapter(SyncChange("dropbox_reading_position", PULLED_PAYLOAD, 9L)).fetchPage(
            cursor = "0", limit = 50, reportApplying = {},
            onLibraryMutationChange = { library += it.entityType },
            onProgressChange = { progress += it },
        )

        val remote = progress.single()
        assertEquals(emptyList(), library)
        assertEquals(KEY, remote.entityId)
        assertEquals(KEY, remote.remoteBookId)
        assertNull(remote.libraryBookId)
        assertEquals("9", remote.version)
        assertEquals("OEBPS/ch05.xhtml", remote.snapshot.locator?.href)
        assertNull(remote.snapshot.locator?.title)
        assertEquals("Brave on macOS", remote.sourceDevice?.name)
        assertEquals(1, page.changeCount)
    }

    @Test
    fun `an id selector goes as the element's index and is restored as the id on another phone`() = runTest {
        val ids = listOf("a", "emma-ch5", "p12")
        val withIds = DropboxPlaces(StoredPositions(), FakeDropboxCopy(mapOf(KEY to ORDER), elements = mapOf("OEBPS/ch05.xhtml" to ids)), NOT_A_TWIN)
        val sent = progressPushBody(withIds.forPush(listOf(mutation()))).toString()

        assertTrue("\"cssSelector\":\"el:2-3\"" in sent)
        assertFalse("p12" in sent)
        val payload = Json.parseToJsonElement(sent).jsonObject.getValue("mutations").let { it as kotlinx.serialization.json.JsonArray }
            .single().jsonObject.getValue("payload").toString()
        val remote = Json.decodeFromString<ParrotCloudDropboxPositionPayload>(payload).toRemoteProgressSnapshot(1L)
        assertEquals("#p12", withIds.onPull(remote).snapshot.locator?.cssSelector)
        assertNull(places.onPull(remote).snapshot.locator?.cssSelector)
    }

    @Test
    fun `a place pushed by one phone is restored by another from its own reading order`() = runTest {
        val sent = Json.parseToJsonElement(sentBody(mutation())).jsonObject
            .getValue("mutations").let { it as kotlinx.serialization.json.JsonArray }.single().jsonObject.getValue("payload").toString()
        val progress = mutableListOf<RemoteProgressSnapshot>()

        pageAdapter(SyncChange("dropbox_reading_position", sent, 9L)).fetchPage("0", 50, {}, {}, { progress += it })

        val pulled = progress.single()
        assertEquals(REF, pulled.snapshot.locator?.href)
        assertEquals(0.3, pulled.snapshot.totalProgression)
        assertNull(pulled.snapshot.locator?.cssSelector)
        assertEquals("OEBPS/ch05.xhtml", DropboxChapterRef.resolve(pulled.snapshot.locator!!.href!!, ORDER))
    }

    @Test
    fun `the echo of a phone's own write keeps its stored chapter path and title`() = runTest {
        val stored = storedPlace("/OEBPS/ch05.xhtml#p3")
        val copy = FakeDropboxCopy(mapOf(KEY to ORDER), titles = mapOf("OEBPS/ch05.xhtml" to "Contents title"))

        val echo = DropboxPlaces(StoredPositions(stored), copy, NOT_A_TWIN).onPull(remote(REF)).snapshot.locator

        assertEquals("/OEBPS/ch05.xhtml#p3", echo?.href)
        assertEquals("Chapter 5", echo?.title)
    }

    @Test
    fun `without the book on this phone a pulled reference is kept and a library place is left alone`() = runTest {
        val noCopy = DropboxPlaces(StoredPositions(storedPlace("OEBPS/ch05.xhtml")), NoDropboxCopy, NOT_A_TWIN)

        assertEquals("ch:2/3", noCopy.onPull(remote("ch:2/3")).snapshot.locator?.href)
        assertEquals(REF, places(storedHref = "OEBPS/ch05.xhtml").onPull(remote(REF).copy(libraryBookId = LIBRARY_BOOK)).snapshot.locator?.href)
        assertEquals(DropboxChapterRef.UNKNOWN, places(storedHref = null).onPull(remote(DropboxChapterRef.UNKNOWN)).snapshot.locator?.href)
    }

    @Test
    fun `a refused write's answer is stored with this phone's chapter file too`() = runTest {
        val conflict = com.retro99.sync.domain.ProgressPushResult.Conflict("m-1", remote("ch:2/3"))

        val mapped = places(storedHref = null).onPull(conflict) as com.retro99.sync.domain.ProgressPushResult.Conflict

        assertEquals("OEBPS/ch06.xhtml", mapped.remote.snapshot.locator?.href)
        val accepted = com.retro99.sync.domain.ProgressPushResult.Accepted("m-2", "3")
        assertEquals(accepted, places(storedHref = null).onPull(accepted))
    }

    @Test
    fun `a pulled place in another chapter is stored with this phone's chapter file and its contents title`() = runTest {
        val copy = FakeDropboxCopy(mapOf(KEY to ORDER), titles = mapOf("OEBPS/ch06.xhtml" to "Chapter 6"))

        val pulled = DropboxPlaces(StoredPositions(storedPlace("OEBPS/ch05.xhtml")), copy, NOT_A_TWIN).onPull(remote("ch:2/3"))

        assertEquals("OEBPS/ch06.xhtml", pulled.snapshot.locator?.href)
        assertEquals("Chapter 6", pulled.snapshot.locator?.title)
    }

    @Test
    fun `a new phone that has the book stores a pulled place as its chapter file`() = runTest {
        val pulled = DropboxPlaces(StoredPositions(), FakeDropboxCopy(mapOf(KEY to ORDER)), NOT_A_TWIN).onPull(remote("ch:1/3"))

        assertEquals("OEBPS/ch05.xhtml", pulled.snapshot.locator?.href)
    }

    @Test
    fun `a pulled reference made against a reading order of another size is kept and not resolved`() = runTest {
        // ORDER has 3 files: ch:1/4 came from a copy with 4, so index 1 here may be another chapter.
        val pulled = DropboxPlaces(StoredPositions(), FakeDropboxCopy(mapOf(KEY to ORDER)), NOT_A_TWIN).onPull(remote("ch:1/4"))

        assertEquals("ch:1/4", pulled.snapshot.locator?.href)
    }

    @Test
    fun `an old format place keeps its structural or null selector unchanged on a new phone`() = runTest {
        val copy = FakeDropboxCopy(mapOf(KEY to ORDER), elements = mapOf("OEBPS/ch05.xhtml" to listOf("a", "b")))
        val newPhone = DropboxPlaces(StoredPositions(), copy, NOT_A_TWIN)
        fun withSelector(href: String, selector: String?) = remote(href).let {
            it.copy(snapshot = it.snapshot.copy(locator = it.snapshot.locator?.copy(cssSelector = selector)))
        }

        for (selector in listOf("body > :nth-child(3)", null)) {
            val rawPath = withSelector("OEBPS/ch05.xhtml", selector)
            assertEquals(rawPath, newPhone.onPull(rawPath))
            assertEquals(selector, newPhone.onPull(withSelector(REF, selector)).snapshot.locator?.cssSelector)
        }
    }

    @Test
    fun `a row an older build wrote with the plain chapter path is still read as it is`() = runTest {
        val old = remote("OEBPS/ch05.xhtml")

        assertEquals(old, places(storedHref = "OEBPS/ch06.xhtml").onPull(old))
        assertEquals(old, places(storedHref = null).onPull(old))
    }

    @Test
    fun `an unknown type and a malformed Dropbox change do not stop the page`() = runTest {
        val progress = mutableListOf<RemoteProgressSnapshot>()
        val library = mutableListOf<String>()

        val page = pageAdapter(
            SyncChange("future_entity", "{}", 1L),
            SyncChange("dropbox_reading_position", """{"book_key":"$KEY"}""", 2L),
            SyncChange("dropbox_reading_position", PULLED_PAYLOAD, 3L),
        ).fetchPage(
            cursor = "0", limit = 50, reportApplying = {},
            onLibraryMutationChange = { library += it.entityType },
            onProgressChange = { progress += it },
        )

        assertEquals(listOf("future_entity"), library)
        assertEquals(listOf("3"), progress.map { it.version })
        assertEquals("3", page.nextCursor)
        assertEquals(3, page.changeCount)
    }

    @Test
    fun `a pulled Dropbox place is identified by its book key and no library book`() = runTest {
        val remote = RemoteProgressSnapshot(
            entityId = KEY, remoteBookId = KEY, libraryBookId = null, kind = ProgressKind.EBOOK,
            snapshot = mutation().snapshot, version = "9", observedAt = null,
        )

        val identity = parrotProgressIdentityResolver().resolve(remote)

        assertEquals(KEY, identity.localBookUuid)
        assertNull(identity.libraryBookId)
    }

    @Test
    fun `a pulled library place is still identified by its library book id`() = runTest {
        val remote = RemoteProgressSnapshot(
            entityId = LIBRARY_BOOK, remoteBookId = LIBRARY_BOOK, libraryBookId = LIBRARY_BOOK,
            kind = ProgressKind.EBOOK, snapshot = mutation().snapshot, version = "9", observedAt = null,
        )

        val identity = parrotProgressIdentityResolver().resolve(remote)

        assertEquals(LIBRARY_BOOK, identity.localBookUuid)
        assertEquals(LIBRARY_BOOK, identity.libraryBookId)
    }

    // ---------- fixtures ----------

    private fun storedPlace(href: String) = ServerPosition(
        bookUuid = KEY, serverId = "dropbox-device", timestamp = 1L, createdAt = null, updatedAt = null,
        locatorHref = href, locatorType = null, locatorTitle = "Chapter 5", locatorTarget = null, audioTimestampMs = null,
        chapterIndex = null, progression = 0.1, totalChapters = null, totalDurationMs = null, totalProgression = 0.2, position = null,
    ).toPositionEntity(remoteRevision = 8L, localGeneration = 1L)

    private fun places(storedHref: String?) = DropboxPlaces(
        StoredPositions(*listOfNotNull(storedHref?.let(::storedPlace)).toTypedArray()),
        FakeDropboxCopy(mapOf(KEY to ORDER)),
        NOT_A_TWIN,
    )

    private fun remote(href: String) = RemoteProgressSnapshot(
        entityId = KEY, remoteBookId = KEY, libraryBookId = null, kind = ProgressKind.EBOOK,
        snapshot = mutation().snapshot.copy(locator = ProgressLocator(href, null, null, null, null)), version = "9", observedAt = null,
    )

    private fun pushedHref(body: String): String =
        Json.parseToJsonElement(body).jsonObject.getValue("mutations").let { it as kotlinx.serialization.json.JsonArray }
            .single().jsonObject.getValue("payload").jsonObject.getValue("position").jsonObject.getValue("locatorHref").toString().trim('"')

    private fun mutation() = ProgressMutation(
        mutationId = "m-1",
        entityId = KEY,
        remoteBookId = KEY,
        libraryBookId = null,
        kind = ProgressKind.EBOOK,
        snapshot = ProgressSnapshot(
            timestamp = 1_700_000_000_000L,
            createdAt = "2026-11-03T10:00:00Z",
            updatedAt = "2026-11-03T10:01:00Z",
            locator = ProgressLocator("OEBPS/ch05.xhtml", "application/xhtml+xml", "Chapter 5", null, "#p12"),
            audioTimestampMs = null,
            chapterIndex = null,
            progression = 0.25,
            totalChapters = 20,
            totalDurationMs = null,
            totalProgression = 0.3,
            position = null,
        ),
        baseVersion = "4",
        observedAt = "2026-11-03T10:01:00Z",
        sourceDevice = ProgressSourceDevice("dev-1", "Pixel 9"),
    )

    private fun dropboxRow(mutationId: String, generation: Long = 1L, baseRevision: Long? = null) = SyncOutboxEntry(
        mutationId = mutationId,
        cloudUserId = USER,
        entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
        entityId = KEY,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = json.encodeToString(
            DropboxReadingPositionMutation(
                bookKey = KEY,
                position = ServerPosition(
                    bookUuid = KEY, serverId = "dropbox-device", timestamp = 1L,
                    createdAt = "2026-11-03T10:00:00Z", updatedAt = "2026-11-03T10:01:00Z",
                    locatorHref = "OEBPS/ch05.xhtml", locatorType = "application/xhtml+xml",
                    locatorTitle = "Chapter 5", locatorTarget = null, audioTimestampMs = null,
                    chapterIndex = null, progression = 0.25, totalChapters = 20, totalDurationMs = null,
                    totalProgression = 0.3, position = null,
                ),
                sourceDevice = SourceDeviceIdentity("dev-1", "Pixel 9"),
            ),
        ),
        baseRevision = baseRevision,
        createdAt = "2026-11-03T10:01:00Z",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        localGeneration = generation,
    )

    private fun SyncOutboxEntry.withPlace(change: (ServerPosition) -> ServerPosition): SyncOutboxEntry {
        val payload = json.decodeFromString<DropboxReadingPositionMutation>(payload)
        return copy(payload = json.encodeToString(payload.copy(position = change(payload.position))))
    }

    private fun pageAdapter(vararg changes: SyncChange) = ParrotCloudSyncPageAdapter(
        object : LibraryMutationSyncTransport {
            override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?): List<SyncMutationResponse> =
                emptyList()

            override suspend fun pull(cursor: String?, limit: Int) =
                SyncChangePage(changes.toList(), nextCursor = changes.last().revision.toString(), hasMore = false)
        },
    )

    private class MemoryOutbox(vararg initial: SyncOutboxEntry) : SyncOutboxDatabase {
        val rows = initial.toMutableList()
        override suspend fun enqueue(entry: SyncOutboxEntry) { rows += entry }
        override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
        override suspend fun getPending(cloudUserId: String) = rows.filter { it.cloudUserId == cloudUserId }
        override suspend fun getEligible(cloudUserId: String, now: String) = getPending(cloudUserId)
        override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
        override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
        override suspend fun markDispatched(mutationId: String) = Unit
        override suspend fun markConflict(mutationId: String, error: String) = Unit
        override suspend fun delete(mutationId: String) { rows.removeAll { it.mutationId == mutationId } }
        override suspend fun deleteByEntityType(entityType: String) = Unit
        override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) = Unit
        override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = Unit
        override suspend fun clearAllData() = rows.clear()
    }

    private companion object {
        const val USER = "user-1"
        const val KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val LIBRARY_BOOK = "11111111-1111-4111-8111-111111111111"
        /** A library book made for a Dropbox copy (fp-data-core), whose id is its file's fingerprint. */
        const val TWIN = "22222222-2222-5222-8222-222222222222"
        val NOT_A_TWIN = DropboxBookCheck { false }
        val ORDER = listOf("OEBPS/cover.xhtml", "OEBPS/ch05.xhtml", "OEBPS/ch06.xhtml")
        const val REF = "ch:1/3"

        /** As the server returns it: nulls kept, no bookUuid, serverId, libraryBookId or locatorTitle. */
        const val PULLED_PAYLOAD = """{"book_key":"a1b2c3d4e5f60718293a4b5c6d7e8f90","position":{"timestamp":1792491437997,"createdAt":"2026-10-20T11:17:07.028","updatedAt":"2026-10-20T11:17:17.997","locatorHref":"OEBPS/ch05.xhtml","locatorType":"application/xhtml+xml","locatorTarget":null,"cssSelector":"#p12","progression":0.18,"totalProgression":0.0125,"position":5,"totalChapters":20,"audioTimestampMs":null,"chapterIndex":null,"bookTimeMs":null,"totalDurationMs":null},"source_device":{"id":"device-1","name":"Brave on macOS"}}"""
    }
}
