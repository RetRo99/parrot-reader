package com.retro99.server.parrotcloud

import com.retro99.database.api.pen.PEN_STROKE_CAP_REFUSED
import com.retro99.database.api.pen.PenStrokeEntity
import com.retro99.database.api.pen.PenStrokeOutbox
import com.retro99.database.api.pen.PenStrokeSyncDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import com.retro99.reader.domain.pen.PenBoard
import com.retro99.reader.domain.pen.PenCodec
import com.retro99.reader.domain.pen.PenOp
import com.retro99.reader.domain.pen.PenStroke
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonElement
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two phones and a fake Parrot Cloud that keeps push_pen_strokes' rules (the SQL is tested by pen_strokes_test.sql). */
class ParrotCloudPenStrokeSyncTest {
    private val cloud = FakePenCloud()
    private val a = Phone(cloud)
    private val b = Phone(cloud)

    @Test
    fun `a stroke on the first page reaches the server with its page`() = runTest {
        a.draw("first-page", page = 1)

        a.sync()

        assertEquals(setOf("first-page"), cloud.live.keys)
        assertEquals(1L, a.db.rows.getValue("first-page").remoteRevision)
    }

    @Test
    fun aStrokeDrawnOnOnePhoneReachesTheOtherWithItsBytes() = runTest {
        a.draw("s1", page = 3, bytes = ByteArray(16) { it.toByte() })

        a.sync()
        b.sync()

        val stroke = b.db.get("s1")!!
        assertEquals(BOOK, stroke.bookUuid)
        assertEquals(3, stroke.page)
        assertContentEquals(ByteArray(16) { it.toByte() }, stroke.points)
        assertEquals(1L, a.db.get("s1")?.remoteRevision, "A learns Parrot Cloud has it")
        assertTrue(b.outbox.entries.isEmpty(), "B does not send A's stroke back")
    }

    @Test
    fun anEraseOnOnePhoneRemovesTheStrokeOnTheOther() = runTest {
        a.draw("s1")
        a.draw("s2")
        a.sync()
        b.sync()

        b.erase("s1")
        b.sync()
        a.sync()

        assertNull(a.db.get("s1"))
        assertEquals("s2", a.db.get("s2")?.id)
        assertEquals(setOf("s1"), cloud.tombstones, "Parrot Cloud keeps a tombstone")
    }

    @Test
    fun aDeleteRacingALostUploadKeepsTheStrokeDeletedOnBothPhones() = runTest {
        a.draw("s1")
        a.sync(answersLost = true) // Parrot Cloud has it, A does not know and still holds the upload
        b.sync()
        b.erase("s1")
        b.sync()

        a.sync() // A sends the same upload again: the tombstone answers, the stroke goes

        assertNull(a.db.get("s1"))
        assertNull(b.db.get("s1"))
        assertEquals(setOf("s1"), cloud.tombstones)
        assertTrue(a.outbox.entries.isEmpty())
    }

    @Test
    fun anUploadAnsweredTwiceDoesNotDoubleTheStroke() = runTest {
        a.draw("s1")
        a.sync(answersLost = true)

        a.sync()
        b.sync()

        assertEquals(1, cloud.live.size)
        assertEquals(1L, a.db.get("s1")?.remoteRevision)
        assertEquals(listOf("s1"), b.db.ids())
    }

    @Test
    fun aStrokeErasedBeforeItsFirstUploadNeverReachesParrotCloud() = runTest {
        a.draw("s1")
        a.erase("s1")
        a.sync()

        assertTrue(cloud.live.isEmpty())
        assertTrue(cloud.tombstones.isEmpty())
    }

    @Test
    fun aBookParrotCloudDeletedAccountWideRefusesNewStrokesForGood() = runTest {
        cloud.deletedBooks += BOOK
        a.draw("s1")

        a.sync()
        val calls = cloud.pushes
        a.sync()

        assertTrue(cloud.live.isEmpty())
        assertEquals(0L, a.db.get("s1")?.remoteRevision, "refused for good")
        assertEquals(calls, cloud.pushes, "the next pass sends nothing")
    }

    @Test
    fun aFreshPhoneReceivesEveryStrokeOnce() = runTest {
        (1..5).forEach { a.draw("s$it", page = it) }
        a.sync()

        b.sync()
        b.sync()

        assertEquals((1..5).map { "s$it" }, b.db.ids().sorted())
        assertTrue(b.outbox.entries.isEmpty())
        assertEquals(5, cloud.live.size)
    }

    @Test
    fun strokesDrawnBeforeSyncExistedUploadOnceAndOnlyOnce() = runTest {
        a.db.preload("old-1")
        a.db.preload("old-2")

        a.sync()
        a.sync()

        assertEquals(setOf("old-1", "old-2"), cloud.live.keys)
        assertEquals(2, cloud.mutationsSeen)
    }

    @Test
    fun aStrokeOverTheSizeLimitStaysOnThePhoneAndOthersGoUp() = runTest {
        a.draw("big", bytes = ByteArray(ParrotCloudPenStrokeSync.MAX_POINTS_BYTES + 8))
        a.draw("exactly", bytes = ByteArray(ParrotCloudPenStrokeSync.MAX_POINTS_BYTES))

        a.sync()
        a.sync()

        assertEquals(setOf("exactly"), cloud.live.keys)
        assertEquals(0L, a.db.get("big")?.remoteRevision)
        assertEquals(1, cloud.mutationsSeen, "the big stroke was never sent")
    }

    @Test
    fun aRefusalFromTheServerSettlesAndATransientOneRetries() = runTest {
        val sync = ParrotCloudPenStrokeSync(InMemoryPenStrokes(), PenOutbox())
        val request = { id: String -> SyncMutationRequest(id, "pen_stroke", "s", "upsert", "{}", null, "x") }
        val responses = sync.push(listOf(request("m-1"), request("m-2"))) { part ->
            part.map { m ->
                if (m.mutationId == "m-1") SyncMutationResponse("m-1", "rejected", null, null, "pen_stroke_book_limit")
                else SyncMutationResponse("m-2", "rejected", null, null, "something_else")
            }
        }
        assertEquals(SyncMutationResponse("m-1", "accepted", 0L, null, "pen_stroke_book_limit"), responses[0])
        assertEquals("rejected", responses[1].status)
    }

    @Test
    fun twoHundredAndFiftyStrokesGoInCallsOfAtMostAHundred() = runTest {
        (1..250).forEach { a.draw("s$it") }

        a.sync()

        assertTrue(cloud.pushes.all { it <= ParrotCloudPenStrokeSync.MAX_CALL_STROKES }, "calls: ${cloud.pushes}")
        assertEquals(250, cloud.live.size)
    }

    // --- Round 2: undo and redo must never lose ink (the board's ops reach the store as the screen sends them) ---

    @Test
    fun undoingAnEraseBeforeItSyncedKeepsTheStrokeOnBothPhones() = runTest {
        a.boardDraw("s1")
        a.sync()
        b.sync()

        a.boardErase("s1")
        a.undo()
        a.sync()
        b.sync()
        a.sync()
        b.sync()

        assertEquals(1, a.db.rows.size, "A keeps the ink")
        assertEquals(1, b.db.rows.size, "B has the ink")
        assertEquals(a.db.rows.values.single().id, b.db.rows.values.single().id)
        assertEquals(1, cloud.live.size)
    }

    @Test
    fun undoingAnEraseAfterItSyncedKeepsTheStrokeOnBothPhones() = runTest {
        a.boardDraw("s1")
        a.sync()
        b.sync()

        a.boardErase("s1")
        a.sync() // the delete reached Parrot Cloud: the id is a tombstone now
        a.undo()
        a.sync()
        b.sync()
        a.sync()
        b.sync()

        assertEquals(1, a.db.rows.size, "A keeps the ink")
        assertEquals(1, b.db.rows.size, "B has the ink")
        assertEquals(a.db.rows.keys, b.db.rows.keys)
        assertEquals(1, cloud.live.size)
    }

    @Test
    fun undoingAnEraseTheOtherPhoneAlreadyAppliedBringsTheStrokeBackThere() = runTest {
        a.boardDraw("s1")
        a.sync()
        b.sync()
        a.boardErase("s1")
        a.sync()
        b.sync()
        assertTrue(b.db.rows.isEmpty())

        a.undo()
        a.sync()
        b.sync()

        assertEquals(1, b.db.rows.size)
        assertEquals(a.db.rows.keys, b.db.rows.keys)
    }

    @Test
    fun redoingADrawAfterItsUndoSyncedShowsTheStrokeOnBothPhones() = runTest {
        a.boardDraw("s1")
        a.sync()
        b.sync()

        a.undo()
        a.sync() // the draw's delete reached Parrot Cloud
        b.sync()
        assertTrue(b.db.rows.isEmpty())
        a.redo()
        a.sync()
        b.sync()
        a.sync()
        b.sync()

        assertEquals(1, a.db.rows.size, "A shows the redone stroke")
        assertEquals(1, b.db.rows.size, "B shows it too")
        assertEquals(a.db.rows.keys, b.db.rows.keys)
    }

    @Test
    fun redoingADrawBeforeItsUndoSyncedKeepsTheStroke() = runTest {
        a.boardDraw("s1")
        a.sync()
        b.sync()

        a.undo()
        a.redo()
        a.sync()
        b.sync()
        a.sync()
        b.sync()

        assertEquals(1, a.db.rows.size)
        assertEquals(a.db.rows.keys, b.db.rows.keys)
    }

    @Test
    fun twoPhonesThatEachUndoAnEraseDoNotLoseEachOthersInk() = runTest {
        a.boardDraw("s1")
        a.sync()
        b.sync()
        b.reopenBoard()

        a.boardErase("s1")
        b.boardErase("s1")
        a.undo()
        b.undo()
        a.sync()
        b.sync()
        a.sync()
        b.sync()

        assertTrue(a.db.rows.isNotEmpty() && b.db.rows.isNotEmpty(), "ink survives on both phones")
        assertEquals(a.db.rows.keys, b.db.rows.keys)
    }

    @Test
    fun anotherAccountSigningInOnThePhoneNeverReceivesTheFirstAccountsInk() = runTest {
        a.boardDraw("synced")
        a.sync() // account user-1
        a.draw("unsynced")
        val secondCloud = FakePenCloud()

        a.signInAs("user-2", secondCloud)
        a.sync()
        a.sync()

        assertTrue(secondCloud.live.isEmpty(), "none of user-1's ink reached user-2")
        assertEquals(0, secondCloud.mutationsSeen)
        assertEquals(setOf("synced", "unsynced"), a.db.rows.keys, "the ink stays on the phone")

        a.draw("own")
        a.sync()
        assertEquals(setOf("own"), secondCloud.live.keys, "ink drawn for the new account uploads")
    }

    // --- Round 3, item B: the adapter pulls before it queues, so the account must be adopted before the pull ---

    @Test
    fun strokesPulledForANewAccountAreNotMadeLocalOnlyByTheSwitch() = runTest {
        a.draw("old-ink")
        a.sync() // user-1
        val secondCloud = FakePenCloud()
        val c = Phone(secondCloud).also { it.signInAs("user-2", secondCloud) }
        c.draw("theirs")
        c.sync()

        a.signInAs("user-2", secondCloud)
        a.sync(pullFirst = true)
        assertEquals(1L, a.db.rows.getValue("theirs").remoteRevision, "pulled strokes are on the cloud")
        a.erase("theirs")
        a.sync(pullFirst = true)
        c.sync()

        assertFalse("theirs" in c.db.rows, "the erase reaches the other phone of the new account")
        assertEquals(-1L, a.db.rows.getValue("old-ink").remoteRevision)
    }

    // --- Round 3, item F: one over-cap upload must not hold back the deletes ---

    @Test
    fun anEraseStillReachesTheOtherPhoneWhileTheAccountIsOverItsCap() = runTest {
        a.draw("s1")
        a.draw("s2")
        a.sync()
        b.sync()

        cloud.overCap = true
        a.erase("s1")
        a.draw("new")
        a.sync()
        b.sync()

        assertFalse("s1" in b.db.rows, "the delete went through")
        assertEquals(setOf("s2"), cloud.live.keys, "the new stroke is not on the server")
        assertEquals(PEN_STROKE_CAP_REFUSED, a.db.rows.getValue("new").remoteRevision, "refused: it stays on this phone and the account screen counts it (QA-BUG-1063)")
        assertTrue(a.outbox.entries.isEmpty(), "no retry for ever")
    }

    @Test
    fun aStrokeRefusedAtTheCapIsNotRetriedInTheSameLaunchButOnceInTheNextAndThenSyncs() = runTest {
        cloud.overCap = true
        a.draw("capped")
        a.sync()
        assertEquals(PEN_STROKE_CAP_REFUSED, a.db.rows.getValue("capped").remoteRevision)
        val attempts = cloud.attempts

        a.sync()
        a.sync()
        assertEquals(attempts, cloud.attempts, "not retried in a loop within the launch")

        a.newLaunch()
        a.sync()
        assertEquals(attempts + 1, cloud.attempts, "queued once at the launch's first pass")
        assertEquals(PEN_STROKE_CAP_REFUSED, a.db.rows.getValue("capped").remoteRevision, "refused again: still kept on this phone only")
        a.sync()
        assertEquals(attempts + 1, cloud.attempts, "and then left alone for the rest of that launch")

        cloud.overCap = false
        a.newLaunch()
        a.sync()
        assertEquals(setOf("capped"), cloud.live.keys, "the server has room now: it ends synced")
        assertEquals(1L, a.db.rows.getValue("capped").remoteRevision)
    }

    @Test
    fun theRefusalAtTheCapIsRecognisedByTheServersMessageText() = runTest {
        // The server raises P0001 with this exact message (20261015140300_parrot_cloud_sync_lifetime_caps.sql); P0001 alone is shared with other raises.
        val sync = ParrotCloudPenStrokeSync(InMemoryPenStrokes(), PenOutbox())
        val upload = listOf(SyncMutationRequest("m-1", "pen_stroke", "s", "upsert", "{}", null, "x"))

        val other = sync.push(upload) { error("something else\nCode: P0001") }.single()
        val capped = sync.push(upload) { error("cloud_account_storage_limit\nCode: P0001") }.single()

        assertEquals("retry_later", other.status)
        assertEquals(PEN_STROKE_CAP_REFUSED, capped.revision)
    }

    @Test
    fun `a per-item storage cap rejection is marked refused like the batch error`() = runTest {
        // QA-BUG-2228: same reason, same mark (re-queued once per launch), whichever way the server says it.
        val sync = ParrotCloudPenStrokeSync(InMemoryPenStrokes(), PenOutbox())
        val upload = listOf(SyncMutationRequest("m-1", "pen_stroke", "s", "upsert", "{}", null, "x"))

        val capped = sync.push(upload) { listOf(SyncMutationResponse("m-1", "rejected", null, null, "cloud_account_storage_limit")) }.single()
        val tooBig = sync.push(upload) { listOf(SyncMutationResponse("m-1", "rejected", null, null, "pen_stroke_too_large")) }.single()

        assertEquals("accepted", capped.status)
        assertEquals(PEN_STROKE_CAP_REFUSED, capped.revision)
        assertEquals(0L, tooBig.revision)
    }

    // --- Round 2 of bugs-pen-1: a deleted account's ink stays local-only for the next account ---

    @Test
    fun afterAccountDeletionTheInkIsNotUploadedToTheNextAccountAndIsStillDrawn() = runTest {
        a.draw("synced")
        a.sync() // user-1
        a.draw("unsynced")
        a.db.releaseInk() // the account deletion's cleanup
        val secondCloud = FakePenCloud()

        a.signInAs("user-2", secondCloud)
        a.sync()
        a.sync()

        assertEquals(0, secondCloud.mutationsSeen, "none of the deleted account's ink was queued or uploaded")
        assertTrue(secondCloud.live.isEmpty())
        assertEquals(setOf("synced", "unsynced"), a.db.rows.keys, "still drawn here")
        assertEquals(setOf(-1L), a.db.rows.values.map { it.remoteRevision }.toSet())
        assertEquals(2, a.db.refusedCount(), "counted as kept on this phone only")
    }

    @Test
    fun anEraseMadeWhileTheServerLacksTheCallIsKeptAndReachesTheOtherPhoneLater() = runTest {
        a.boardDraw("s1")
        a.sync()
        b.sync()

        cloud.missing = true // production before its migration
        a.boardErase("s1")
        a.sync()
        assertEquals(1, a.outbox.entries.size, "the delete stays queued")
        a.clock += 7 * 60 * 60_000L
        cloud.missing = false
        a.sync()
        b.sync()

        assertTrue(a.outbox.entries.isEmpty())
        assertNull(b.db.get("s1"), "B lost the erased stroke")
        assertEquals(setOf("s1"), cloud.tombstones)
    }

    @Test
    fun otherKindsStillSyncWhilePenSyncWaitsForTheServer() = runTest {
        val sync = ParrotCloudPenStrokeSync(InMemoryPenStrokes(), PenOutbox())
        val calls = mutableListOf<String>()
        val push: suspend (String, List<SyncMutationRequest>) -> List<SyncMutationResponse> = { rpc, part ->
            calls += rpc
            if (rpc == PUSH_PEN_STROKES_RPC) error("Could not find the function public.push_pen_strokes in the schema cache\nCode: PGRST202")
            part.map { SyncMutationResponse(it.mutationId, "accepted", 7L, null, null) }
        }
        val mutations = listOf(
            SyncMutationRequest("m-ink", "pen_stroke", "s", "delete", "{}", null, "x"),
            SyncMutationRequest("m-book", "library_book", "b", "upsert", "{}", null, "x"),
        )

        val answers = pushWithShelves(mutations, testShelvesSync(), testBookOverrideSync(), sync, push).associateBy { it.mutationId }

        assertEquals("accepted", answers.getValue("m-book").status)
        assertEquals("retry_later", answers.getValue("m-ink").status)
    }

    @Test
    fun anUploadRefusedForTheAccountsStorageCapIsMarkedRefusedInsteadOfRetriedForEver() = runTest {
        val sync = ParrotCloudPenStrokeSync(InMemoryPenStrokes(), PenOutbox())
        val capped: suspend (List<SyncMutationRequest>) -> List<SyncMutationResponse> = { error("cloud_account_storage_limit\nCode: P0001") }

        val upload = sync.push(listOf(SyncMutationRequest("m-1", "pen_stroke", "s", "upsert", "{}", null, "x")), call = capped).single()
        val erase = sync.push(listOf(SyncMutationRequest("m-2", "pen_stroke", "s", "delete", "{}", null, "x")), call = capped).single()

        assertEquals("accepted", upload.status)
        assertEquals(PEN_STROKE_CAP_REFUSED, upload.revision, "the stroke stays on this phone, the account screen counts it, and a later launch tries it again")
        assertEquals("retry_later", erase.status, "an erase still waits")
    }

    @Test
    fun aServerWithoutTheCallTurnsPenSyncOffQuietly() = runTest {
        val sync = ParrotCloudPenStrokeSync(InMemoryPenStrokes(), PenOutbox())
        val responses = sync.push(listOf(SyncMutationRequest("m-1", "pen_stroke", "s", "upsert", "{}", null, "x"))) {
            error("Could not find the function public.push_pen_strokes in the schema cache\nCode: PGRST202")
        }
        // Kept queued, to try again when the server may have the call (QA-BUG-0486 round 2: dropping an erase lost it for good).
        assertEquals("retry_later", responses.single().status)
        assertTrue((responses.single().retryAfterMillis ?: 0L) > 0L)
        assertFalse(sync.isAvailable())
        // And while it is off, a pass sends nothing and keeps what is queued.
        val again = sync.push(listOf(SyncMutationRequest("m-1", "pen_stroke", "s", "upsert", "{}", null, "x"))) { error("not called") }
        assertEquals("retry_later", again.single().status)
    }
}

private const val USER = "user-1"
private const val BOOK = "book-1"

/** One phone: its own stroke table, outbox and sync, all talking to [cloud]. */
private class Phone(private var cloud: FakePenCloud) {
    private var user = USER
    val db = InMemoryPenStrokes()
    val outbox = PenOutbox()
    private var sync = ParrotCloudPenStrokeSync(db, outbox)
    private var cursor = 0
    var clock = 1_000_000_000_000L

    init {
        db.outbox = outbox
    }

    var board = PenBoard()
    private var drawn = 0L

    /** The screen drew [id] on its board and sent the ops to the store (PenStrokeRepository.apply). */
    suspend fun boardDraw(id: String, page: Int = 1) =
        apply(board.add(PenStroke(id, page, 0xFFE53935, 0.004f, floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f), ++drawn)))

    suspend fun boardErase(id: String) = apply(board.erase(listOf(id)))

    suspend fun undo() = apply(board.undo())

    suspend fun redo() = apply(board.redo())

    /** The reader is opened again: a board loaded from the store, with no history. */
    fun reopenBoard() {
        board = PenBoard(db.rows.values.sortedBy { it.createdAt }.map { PenStroke(it.id, it.page, it.color, it.width.toFloat(), PenCodec.decode(it.points), it.createdAt) })
    }

    // The database: an insert replaces the row (INSERT OR REPLACE, so the revision is null again); a delete is an erase.
    private suspend fun apply(ops: List<PenOp>) = ops.forEach { op ->
        when (op) {
            is PenOp.Insert -> db.rows[op.stroke.id] = PenStrokeEntity(
                op.stroke.id, BOOK, op.stroke.page, op.stroke.color, op.stroke.width.toDouble(), PenCodec.encode(op.stroke.points), op.stroke.createdAt,
            )
            is PenOp.Delete -> op.ids.forEach { db.erase(it) }
        }
    }

    fun draw(id: String, page: Int = 1, bytes: ByteArray = ByteArray(8) { it.toByte() }) {
        db.rows[id] = PenStrokeEntity(id, BOOK, page, 0xFFE53935, 0.004, bytes, db.rows.size.toLong())
    }

    suspend fun erase(id: String) = db.erase(id)

    /** The app is started again: the same database, a new sync object. */
    fun newLaunch() {
        sync = ParrotCloudPenStrokeSync(db, outbox)
    }

    /** Another account signs in on this phone: its own cloud, and its own place in the stream of changes. */
    fun signInAs(account: String, accountCloud: FakePenCloud) {
        user = account
        cloud = accountCloud
        cursor = 0
    }

    /** The pass as ParrotCloudSyncAdapter runs it: queue, prepare, push, settle, pull. [answersLost]: the answers never arrive. */
    suspend fun sync(answersLost: Boolean = false, pullFirst: Boolean = false) {
        sync.adoptAccount(user) // the adapter does this before the pass pulls
        if (pullFirst) pull()
        sync.enqueueUnsynced(user, clock)
        val entries = sync.preparePush(outbox.entries.toList())
        val requests = entries.map { SyncMutationRequest(it.mutationId, it.entityType, it.entityId, it.operation, it.payload, null, it.createdAt) }
        val responses = sync.push(requests, clock) { part ->
            if (part.any { it.operation == "upsert" }) cloud.attempts++
            if (cloud.overCap && part.any { it.operation == "upsert" }) error("cloud_account_storage_limit\nCode: P0001")
            if (cloud.missing) error("Could not find the function public.push_pen_strokes in the schema cache\nCode: PGRST202")
            cloud.pushes += part.size
            part.map(cloud::push)
        }.associateBy { it.mutationId }
        if (answersLost) return
        entries.forEach { entry ->
            val response = responses.getValue(entry.mutationId)
            when (response.status) {
                "accepted" -> sync.onAccepted(entry, response)
                "conflict" -> sync.onConflict(response)
            }
            if (response.status == "accepted" || response.status == "conflict") outbox.delete(entry.mutationId)
        }
        if (!pullFirst) pull()
    }

    private suspend fun pull() {
        cloud.changes.drop(cursor).forEach { (revision, payload) -> sync.applyRemote(payload, revision) }
        cursor = cloud.changes.size
    }
}

/** push_pen_strokes' rules: a stroke is added once, a delete always wins, a refused upload says why. */
private class FakePenCloud {
    var attempts = 0
    val live = linkedMapOf<String, ParrotCloudPenStrokePayload>()
    val tombstones = linkedSetOf<String>()
    val deletedBooks = mutableSetOf<String>()
    var missing = false
    var overCap = false
    val changes = mutableListOf<Pair<Long, JsonElement>>()
    val pushes = mutableListOf<Int>()
    var mutationsSeen = 0
    private var revision = 0L

    @OptIn(ExperimentalEncodingApi::class)
    fun push(request: SyncMutationRequest): SyncMutationResponse {
        mutationsSeen++
        val sent = Json.decodeFromString(ParrotCloudPenStrokePayload.serializer(), request.payload)
        val id = request.entityId
        if (request.operation == "delete") {
            val wasLive = live.remove(id) != null
            val isNew = tombstones.add(id)
            if (wasLive || isNew) record(tombstone(id, sent.bookKey))
            return SyncMutationResponse(request.mutationId, "accepted", revision, null, null)
        }
        // The server reads page, color and created_at as numbers and rejects an upsert that leaves one out (push_pen_strokes).
        val body = Json.parseToJsonElement(request.payload).jsonObject
        if (listOf("page", "color", "created_at").any { body[it] == null }) {
            return SyncMutationResponse(request.mutationId, "rejected", null, null, "invalid_pen_stroke")
        }
        if (id in tombstones) {
            return SyncMutationResponse(request.mutationId, "conflict", 2, Json.encodeToString(ParrotCloudPenStrokePayload.serializer(), tombstone(id, sent.bookKey)), "pen_stroke_deleted")
        }
        live[id]?.let {
            return SyncMutationResponse(request.mutationId, "conflict", 1, Json.encodeToString(ParrotCloudPenStrokePayload.serializer(), it), "pen_stroke_exists")
        }
        if (sent.bookKey.removePrefix("library:") in deletedBooks) {
            return SyncMutationResponse(request.mutationId, "rejected", null, null, "book_deleted")
        }
        if (Base64.decode(sent.points!!).size > ParrotCloudPenStrokeSync.MAX_POINTS_BYTES) {
            return SyncMutationResponse(request.mutationId, "rejected", null, null, "pen_stroke_too_large")
        }
        live[id] = sent.copy(remoteRevision = 1)
        record(live.getValue(id))
        return SyncMutationResponse(request.mutationId, "accepted", 1, null, null)
    }

    private fun tombstone(id: String, bookKey: String) =
        ParrotCloudPenStrokePayload(strokeId = id, bookKey = bookKey, deleted = true, remoteRevision = 2)

    private fun record(payload: ParrotCloudPenStrokePayload) {
        revision++
        changes += payload.remoteRevision!! to Json.parseToJsonElement(Json.encodeToString(ParrotCloudPenStrokePayload.serializer(), payload))
    }
}

/** The database's rules (PenStrokesSqlDelightDao): unsynced = no revision and nothing queued; an erase queues a delete when Parrot Cloud may have it. */
internal class InMemoryPenStrokes : PenStrokeSyncDatabase {
    val rows = linkedMapOf<String, PenStrokeEntity>()
    var outbox: PenOutbox? = null

    fun ids() = rows.keys.toList()

    fun preload(id: String) {
        rows[id] = PenStrokeEntity(id, BOOK, 1, 0xFFE53935, 0.004, ByteArray(8), 1)
    }

    suspend fun erase(id: String) {
        val stroke = rows.remove(id) ?: return
        val queued = outbox?.entries.orEmpty().any { it.entityId == id }
        if ((stroke.remoteRevision ?: 0L) > 0L || (stroke.remoteRevision == null && queued)) {
            outbox?.entries?.removeAll { it.entityId == id }
            outbox?.enqueue(
                SyncOutboxEntry.new(
                    SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, id, SyncOutboxEntry.OPERATION_DELETE, PenStrokeOutbox.deletePayload(id, stroke.bookUuid),
                ),
            )
        }
    }

    override suspend fun unsyncedIds(limit: Int) = rows.values
        .filter { it.remoteRevision == null && outbox?.entries.orEmpty().none { e -> e.entityId == it.id } }
        .map { it.id }.take(limit)

    override suspend fun get(id: String) = rows[id]

    private var owner: String? = null

    override suspend fun releaseInk() {
        owner = null
        rows.keys.toList().forEach { rows[it] = rows.getValue(it).copy(-1L) }
        outbox?.entries?.removeAll { it.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE }
    }

    override suspend fun refusedCount() = rows.values.count { it.remoteRevision in setOf(0L, -1L, PEN_STROKE_CAP_REFUSED) }

    override suspend fun requeueCapRefused() {
        rows.keys.toList().forEach { if (rows.getValue(it).remoteRevision == PEN_STROKE_CAP_REFUSED) rows[it] = rows.getValue(it).copy(null) }
    }

    /** The database's rule (PenStrokesSqlDelightDao.adoptAccount): another account takes over, the old ink goes local-only. */
    override suspend fun adoptAccount(cloudUserId: String) {
        if (owner != null && owner != cloudUserId) {
            rows.keys.toList().forEach { rows[it] = rows.getValue(it).copy(-1L) }
            outbox?.entries?.removeAll { it.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE }
        }
        owner = cloudUserId
    }

    override suspend fun markSynced(id: String, revision: Long) {
        rows[id]?.let { rows[id] = it.copy(remoteRevision = revision) }
    }

    override suspend fun applyRemote(stroke: PenStrokeEntity, revision: Long) {
        when {
            rows.containsKey(stroke.id) -> markSynced(stroke.id, revision)
            outbox?.entries.orEmpty().any { it.entityId == stroke.id && it.operation == SyncOutboxEntry.OPERATION_DELETE } -> Unit
            else -> rows[stroke.id] = stroke.copy(remoteRevision = revision)
        }
    }

    override suspend fun applyRemoteDelete(id: String) {
        rows.remove(id)
        outbox?.entries?.removeAll { it.entityId == id && it.operation == SyncOutboxEntry.OPERATION_UPSERT }
    }
}

private fun PenStrokeEntity.copy(remoteRevision: Long?) =
    PenStrokeEntity(id, bookUuid, page, color, width, points, createdAt, remoteRevision)

internal class PenOutbox : SyncOutboxDatabase {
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

internal fun testPenStrokeSync(): ParrotCloudPenStrokeSync = ParrotCloudPenStrokeSync(InMemoryPenStrokes(), PenOutbox())
