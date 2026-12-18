package com.retro99.sync.data

import com.retro99.database.api.sync.SyncCheckpoint
import com.retro99.database.api.sync.SyncCheckpointDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.LibraryBookMerger
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.SyncChangePage
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * QA-BUG-1060 and 1095 (docs/sync-book-dependency-plan.md): a change that names a library book never goes before the
 * book's own upsert, and one the server refused for a missing book goes again under a new id once the book is not holding it.
 */
class SyncBookDependencyTest {
    private val bookX = "11111111-1111-4111-8111-111111111111"
    private val bookY = "22222222-2222-4222-8222-222222222222"
    private val farFuture = "2999-01-01T00:00:00Z"
    // Backoff is set from the real clock: a time before it is a pass that comes too early.
    private val BEFORE_ANY_RETRY = "2000-01-01T00:00:00Z"
    private val account = "account-a"

    private fun book(
        id: String,
        mutationId: String = "book-$id",
        nextAttemptAt: String? = null,
        attemptCount: Int = 0,
        state: String = SyncOutboxEntry.STATE_PENDING,
        operation: String = SyncOutboxEntry.OPERATION_UPSERT,
        cloudUserId: String = account,
        lastError: String? = null,
    ) = SyncOutboxEntry(
        mutationId, cloudUserId, SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, id, operation,
        """{"library_book_id":"$id"}""", null, "2026-11-18T00:00:00Z", attemptCount, nextAttemptAt, lastError, state = state,
    )

    private fun position(
        bookId: String,
        mutationId: String = "position-$bookId",
        cloudUserId: String = account,
        lastError: String? = null,
        attemptCount: Int = 0,
    ) = SyncOutboxEntry(
        mutationId, cloudUserId, SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, bookId, SyncOutboxEntry.OPERATION_UPSERT,
        """{"library_book_id":"$bookId","position":{"progression":0.5}}""", null, "2026-11-18T00:00:00Z",
        attemptCount, null, lastError,
    )

    /** A bookmark, highlight or note: the outbox row holds only the item id; the book is in the item's row. */
    private fun savedItem(
        itemId: String,
        mutationId: String = "item-$itemId",
        operation: String = SyncOutboxEntry.OPERATION_UPSERT,
        lastError: String? = null,
        attemptCount: Int = 1,
    ) = SyncOutboxEntry(
        mutationId, account, SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, itemId, operation, """{"item_id":"$itemId"}""", null,
        "2026-11-18T00:00:00Z", attemptCount, null, lastError,
    )

    private fun penUpload(strokeId: String) = SyncOutboxEntry(
        "pen-$strokeId", account, SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, strokeId, SyncOutboxEntry.OPERATION_UPSERT,
        """{"stroke_id":"$strokeId"}""", null, "2026-11-18T00:00:00Z", 0, null, null,
    )

    /** The erase of a stroke: its payload carries the book key, which is no dependency. */
    private fun penErase(strokeId: String, bookId: String) = SyncOutboxEntry(
        "erase-$strokeId", account, SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, strokeId, SyncOutboxEntry.OPERATION_DELETE,
        """{"stroke_id":"$strokeId","book_key":"library:$bookId"}""", null, "2026-11-18T00:00:00Z", 0, null, null,
    )

    /** What the Parrot Cloud adapter reads from the item and stroke rows: every item and stroke here is on [bookX]. */
    private val rows = BookReferences { entry ->
        PayloadBookReferences.libraryBookOf(entry) ?: when {
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM && entry.operation == SyncOutboxEntry.OPERATION_UPSERT -> bookX
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE && entry.operation == SyncOutboxEntry.OPERATION_UPSERT -> bookX
            else -> null
        }
    }

    private suspend fun select(
        outbox: QueueOutbox,
        max: Int = 50,
        now: String = BEFORE_ANY_RETRY,
        forAccount: String = account,
        bookOf: BookReferences = rows,
    ) = SyncOutboxPreflight(outbox).selectEligible(forAccount, max, now, bookOf = bookOf)

    /** [rows], plus where each book stands on the device: a book not named is on it and Parrot Cloud has had it. */
    private fun standing(vararg standings: Pair<String, BookStanding>) = object : BookReferences {
        override suspend fun libraryBookOf(entry: SyncOutboxEntry) = rows.libraryBookOf(entry)
        override suspend fun standingOf(libraryBookId: String) = standings.toMap()[libraryBookId] ?: BookStanding.SENT
    }

    /** Books with no library row, as a Dropbox book or a server's own book has none: [BookStanding.GONE] by the row, but never a deleted library book. */
    private fun noLibraryRow() = object : BookReferences {
        override suspend fun libraryBookOf(entry: SyncOutboxEntry) = rows.libraryBookOf(entry)
        override suspend fun standingOf(libraryBookId: String) = BookStanding.GONE
    }

    /** What "changes waiting" counts: the changes that wait for the server, not the book's own refused row. */
    private suspend fun waiting(outbox: QueueOutbox) = SyncOutboxPreflight(outbox).pendingCount(
        account, SyncOutboxCapability(unsupportedEntityTypes = setOf(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK)),
    )

    private fun QueueOutbox.parked() = all.filter { it.isParkedForMissingBook() && it.entityType != SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION }
        .map { it.mutationId }

    /** The memory of a place dropped because its book had not landed. */
    private fun parkedPlace(bookId: String) = SyncOutboxEntry(
        "parked-place-$bookId", account, SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION, bookId, SyncOutboxEntry.OPERATION_UPSERT,
        "{}", null, "2026-11-18T00:00:00Z", 0, null, BOOK_NEVER_LANDED, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED,
    )

    private fun parked(entry: SyncOutboxEntry) = entry.copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = BOOK_NEVER_LANDED)

    /** A book whose standing the test changes; [place] is the reading place the device holds for it. */
    private inner class Landing(var standing: BookStanding, val place: SyncOutboxEntry? = null) : BookReferences {
        override suspend fun libraryBookOf(entry: SyncOutboxEntry) = rows.libraryBookOf(entry)
        override suspend fun standingOf(libraryBookId: String) = standing
        override suspend fun placeToSend(libraryBookId: String, accountId: String) = place?.copy(cloudUserId = accountId)
    }

    // QA-BUG-1141: a total bound on parked rows

    private val neverSent = object : BookReferences {
        override suspend fun libraryBookOf(entry: SyncOutboxEntry) = rows.libraryBookOf(entry)
        override suspend fun standingOf(libraryBookId: String) = BookStanding.NEVER_SENT
    }

    @Test
    fun `a parked place marker over the bound still queues its place when its book lands`() = runTest {
        val markers = (0 until 505).map { parkedPlace("book-$it") }
        val outbox = QueueOutbox(markers)
        var landed = false
        val books = object : BookReferences {
            override suspend fun libraryBookOf(entry: SyncOutboxEntry) = rows.libraryBookOf(entry)
            override suspend fun standingOf(libraryBookId: String) =
                if (landed && libraryBookId == "book-0") BookStanding.SENT else BookStanding.NEVER_SENT
            override suspend fun placeToSend(libraryBookId: String, accountId: String) = position(libraryBookId, "place-$libraryBookId")
        }

        select(outbox, bookOf = books)
        landed = true
        select(outbox, bookOf = books)

        assertTrue(outbox.all.any { it.mutationId == "place-book-0" }, "the place of the oldest marker's book is queued: ${outbox.all.size} rows")
    }

    @Test
    fun `passes over the bound log one line`() {
        val lines = mutableListOf<String>()
        val bound = ParkedCountWarning { lines += it }
        val queue = (0 until 505).map { parked(savedItem("item-$it")) }

        bound.check(queue)
        bound.check(queue)

        assertEquals(1, lines.size)
        bound.check(queue.take(10))
        bound.check(queue)
        assertEquals(2, lines.size)
    }

    @Test
    fun `a book refused for good then deleted leaves no refusal behind`() = runTest {
        val final = book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = LIBRARY_BOOK_NOT_FOUND)
            .copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())
        val outbox = QueueOutbox(listOf(final))

        select(outbox, bookOf = standing(bookX to BookStanding.GONE))

        assertEquals(0, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `a book refused for good and later accepted leaves no refusal behind`() = runTest {
        val final = book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = LIBRARY_BOOK_NOT_FOUND)
            .copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())
        val outbox = QueueOutbox(listOf(final))

        select(outbox, bookOf = standing(bookX to BookStanding.SENT))

        assertEquals(0, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `a book refused for good and still on the device stays refused`() = runTest {
        val final = book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = LIBRARY_BOOK_NOT_FOUND)
            .copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())
        val outbox = QueueOutbox(listOf(final))

        select(outbox, bookOf = standing(bookX to BookStanding.NEVER_SENT))

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    private fun refusedForGood(entry: SyncOutboxEntry, lastError: String = LIBRARY_BOOK_NOT_FOUND) =
        entry.copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = lastError, localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())

    private fun readingSession(bookId: String) = SyncOutboxEntry(
        "session-$bookId", account, SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, "session-id-$bookId", SyncOutboxEntry.OPERATION_UPSERT,
        """{"session_id":"session-id-$bookId","book_uuid":"$bookId"}""", null, "2026-11-18T00:00:00Z", 0, null, null,
    )

    private fun linkDecision(bookId: String) = SyncOutboxEntry(
        "decision-$bookId", account, SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION, "audiobookshelf:abs-1|library:$bookId",
        SyncOutboxEntry.OPERATION_UPSERT, """{"pair_key":"audiobookshelf:abs-1|library:$bookId","decision":"linked"}""", null,
        "2026-11-18T00:00:00Z", 0, null, null,
    )

    @Test
    fun `a later refused edit of a book already sent stays refused and is not dropped`() = runTest {
        val rename = refusedForGood(book(bookX), lastError = "invalid_metadata")
        val outbox = QueueOutbox(listOf(rename))

        select(outbox, bookOf = standing(bookX to BookStanding.SENT))

        assertEquals(listOf(rename.mutationId), outbox.all.filter { it.isFinalRefusal() }.map { it.mutationId })
    }

    @Test
    fun `a final reading session refusal of a deleted book is kept`() = runTest {
        val outbox = QueueOutbox(listOf(refusedForGood(readingSession(bookX), "invalid_session")))

        select(outbox, bookOf = standing(bookX to BookStanding.GONE))

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `a final reading session refusal for a Dropbox style id with no library row stays as a final refusal`() = runTest {
        val dropboxId = "0123456789abcdef0123456789abcdef"
        val outbox = QueueOutbox(listOf(refusedForGood(readingSession(dropboxId), "invalid_session")))

        select(outbox, bookOf = noLibraryRow())

        assertEquals(listOf("session-$dropboxId"), outbox.all.filter { it.isFinalRefusal() }.map { it.mutationId })
    }

    @Test
    fun `a final link decision refusal whose ids have no library rows stays as a final refusal`() = runTest {
        val outbox = QueueOutbox(listOf(refusedForGood(linkDecision(bookX), "invalid_decision")))

        select(outbox, bookOf = noLibraryRow())

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `a final reading session refusal for a soft deleted library book is kept`() = runTest {
        val outbox = QueueOutbox(listOf(refusedForGood(readingSession(bookX), "invalid_session")))
        val softDeleted = object : BookReferences {
            override suspend fun libraryBookOf(entry: SyncOutboxEntry) = rows.libraryBookOf(entry)
            override suspend fun standingOf(libraryBookId: String) = BookStanding.GONE
        }

        select(outbox, bookOf = softDeleted)

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `a final reading session refusal of a book whose delete is queued is kept`() = runTest {
        val outbox = QueueOutbox(
            listOf(refusedForGood(readingSession(bookX), "invalid_session"), book(bookX, "tombstone", operation = SyncOutboxEntry.OPERATION_DELETE)),
        )

        select(outbox, bookOf = noLibraryRow())

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `a final reading session refusal of a book on the device stays`() = runTest {
        val outbox = QueueOutbox(listOf(refusedForGood(readingSession(bookX), "invalid_session")))

        select(outbox, bookOf = standing(bookX to BookStanding.NEVER_SENT))
        select(outbox, bookOf = standing(bookX to BookStanding.SENT))

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `a final link decision refusal of a deleted book is kept`() = runTest {
        val outbox = QueueOutbox(listOf(refusedForGood(linkDecision(bookX), "invalid_decision")))

        select(outbox, bookOf = standing(bookX to BookStanding.GONE))

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `a final link decision refusal of a book whose delete is queued is kept`() = runTest {
        val outbox = QueueOutbox(
            listOf(refusedForGood(linkDecision(bookX), "invalid_decision"), book(bookX, "tombstone", operation = SyncOutboxEntry.OPERATION_DELETE)),
        )

        select(outbox, bookOf = noLibraryRow())

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `the dependents of a gone book are not settled when its upsert follows its delete`() = runTest {
        val outbox = QueueOutbox(
            listOf(
                book(bookX, "tombstone", operation = SyncOutboxEntry.OPERATION_DELETE),
                refusedForGood(book(bookX)),
                savedItem("item-1", attemptCount = 0),
            ),
        )

        select(outbox, bookOf = standing(bookX to BookStanding.GONE))

        val left = outbox.all.map { it.mutationId }
        assertTrue(savedItem("item-1").mutationId in left, "the dependents of a re-imported book are not deleted: $left")
        assertTrue(book(bookX).mutationId in left, "the refused upsert is kept: $left")
    }

    @Test
    fun `a final link decision refusal of a book on the device stays`() = runTest {
        val outbox = QueueOutbox(listOf(refusedForGood(linkDecision(bookX), "invalid_decision")))

        select(outbox, bookOf = standing(bookX to BookStanding.SENT))

        assertEquals(1, outbox.all.count { it.isFinalRefusal() })
    }

    @Test
    fun `the pending changes of a deleted book settle in the pass that drops its refusal`() = runTest {
        val outbox = QueueOutbox(listOf(refusedForGood(book(bookX)), savedItem("item-1", attemptCount = 0)))

        val sent = select(outbox, bookOf = standing(bookX to BookStanding.GONE))

        assertEquals(emptyList(), sent.map { it.mutationId }, "nothing of a deleted book is sent")
        assertEquals(emptyList(), outbox.all.map { it.mutationId }, "nothing of it is left to be parked on the next pass")
    }

    @Test
    fun `parked user changes over the bound are kept`() = runTest {
        val items = (0 until 505).map { parked(savedItem("item-$it")) }
        val outbox = QueueOutbox(items)

        select(outbox, bookOf = neverSent)

        assertEquals(505, outbox.all.size)
    }

    // Rule 1

    @Test
    fun `a position whose book upsert is backing off is not selected`() = runTest {
        val outbox = QueueOutbox(listOf(book(bookX, nextAttemptAt = farFuture, attemptCount = 1), position(bookX)))

        assertEquals(emptyList(), select(outbox).map { it.mutationId }, "the position went out before its book")
    }

    @Test
    fun `a bookmark and a pen upload whose book upsert is backing off are not selected`() = runTest {
        val outbox = QueueOutbox(
            listOf(book(bookX, nextAttemptAt = farFuture, attemptCount = 1), savedItem("i1", attemptCount = 0), penUpload("s1")),
        )

        assertEquals(emptyList(), select(outbox).map { it.mutationId }, "a bookmark or stroke went out before its book")
    }

    @Test
    fun `a dependent queued before its book upsert goes after it in the same pass`() = runTest {
        val outbox = QueueOutbox(listOf(position(bookX), savedItem("i1", attemptCount = 0), penUpload("s1"), book(bookX)))

        assertEquals(
            listOf("book-$bookX", "position-$bookX", "item-i1", "pen-s1"),
            select(outbox).map { it.mutationId },
        )
    }

    @Test
    fun `a batch that cannot hold every book leaves the dependents of the books it left out`() = runTest {
        val outbox = QueueOutbox(listOf(position(bookY), book(bookX), book(bookY)))

        assertEquals(listOf("book-$bookX"), select(outbox, max = 1).map { it.mutationId })
    }

    @Test
    fun `the pass does not send a position without its book when the batch cuts between them`() = runTest {
        val sentLibrary = mutableListOf<String>()
        val sentProgress = mutableListOf<String>()
        val outbox = QueueOutbox(listOf(position(bookX), position(bookY), book(bookX)))

        SyncBoundedPass(SyncPullEngine(NoCheckpoints())).execute(
            destinationId = "parrot-cloud",
            remoteAccountId = account,
            batchSize = 2,
            selectEntries = { select(outbox, max = 2) },
            pushProgressEntries = { entries -> sentProgress += entries.map { it.mutationId }; entries.size },
            pushLibraryMutationEntries = { entries, _ -> sentLibrary += entries.map { it.mutationId }; entries.size },
            fetchAndApply = { cursor, _, _ -> SyncPullPage(0, cursor, false) },
            pendingMutationCount = { 0 },
        )

        assertEquals(listOf("book-$bookX"), sentLibrary)
        assertEquals(listOf("position-$bookX"), sentProgress, "the position goes with its book, the other one stays queued")
    }

    // Rules 2 and 3

    @Test
    fun `a rejected position goes out again under a new id and keeps its attempts and its place`() = runTest {
        val rejected = position(bookX, "old", lastError = LIBRARY_BOOK_NOT_FOUND, attemptCount = 2)
        val outbox = QueueOutbox(listOf(rejected, savedItem("i1", attemptCount = 0)))

        val selected = select(outbox)

        val renewed = selected.first { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION }
        assertNotEquals("old", renewed.mutationId, "the server replays its first answer for the old id")
        assertEquals(renewed.mutationId, outbox.all.first().mutationId, "the row keeps its place in the queue")
        assertEquals(2, renewed.attemptCount, "backoff is not reset")
        assertEquals(rejected.payload, renewed.payload)
        assertEquals(LIBRARY_BOOK_RESENT, renewed.lastError, "marked, so a second refusal is recognised")
        assertEquals(1, outbox.all.count { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION })
    }

    @Test
    fun `a position refused before its book was queued lands once the book is queued and accepted`() = runTest {
        val server = FirstAnswerServer()
        val outbox = QueueOutbox(listOf(position(bookX)))
        // Pass 1: no book is queued, the server has none: refused, backs off.
        runPass(outbox, server, now = BEFORE_ANY_RETRY)
        assertEquals(listOf(LIBRARY_BOOK_NOT_FOUND), outbox.all.map { it.lastError })
        // The book is queued afterwards.
        outbox.enqueue(book(bookX))
        // Pass 2 (the position's backoff has not elapsed): the book goes, the position waits.
        runPass(outbox, server, now = BEFORE_ANY_RETRY)
        assertEquals(setOf(bookX), server.books)
        assertEquals(1, outbox.all.size, "only the position is left")
        // Pass 3 (backoff elapsed): the position goes under a new id and lands.
        runPass(outbox, server, now = farFuture)

        assertTrue(outbox.all.isEmpty(), "the position was never accepted: ${outbox.all}")
        assertEquals(listOf(bookX), server.positionsAccepted)
    }

    @Test
    fun `a bookmark refused while its book was queued lands after the book was accepted`() = runTest {
        val server = FirstAnswerServer()
        val outbox = QueueOutbox(listOf(savedItem("i1", attemptCount = 0), book(bookX, nextAttemptAt = farFuture)))
        // Held behind the backing-off book, then the book's retry time comes and the pass sends both.
        runPass(outbox, server, now = BEFORE_ANY_RETRY)
        assertEquals(emptyList(), server.itemsAnswered, "the bookmark went out before its book")
        runPass(outbox, server, now = farFuture)

        assertTrue(outbox.all.isEmpty(), "left in the outbox: ${outbox.all}")
        assertEquals(listOf("accepted"), server.itemsAnswered)
    }

    // Rule 4

    @Test
    fun `order among mutations of one row is kept when one is sent again under a new id`() = runTest {
        val upsert = savedItem("i1", "item-up", lastError = LIBRARY_BOOK_NOT_FOUND)
        val erase = savedItem("i1", "item-del", operation = SyncOutboxEntry.OPERATION_DELETE)
        val outbox = QueueOutbox(listOf(upsert, erase))

        select(outbox)

        assertEquals(
            listOf(SyncOutboxEntry.OPERATION_UPSERT, SyncOutboxEntry.OPERATION_DELETE),
            outbox.all.map { it.operation },
        )
        assertEquals("item-del", outbox.all.last().mutationId)
        assertNotEquals("item-up", outbox.all.first().mutationId)
        assertEquals(1, outbox.all.first().attemptCount)
    }

    @Test
    fun `a rejection with another reason keeps its id`() = runTest {
        val outbox = QueueOutbox(listOf(position(bookY, "keep", lastError = "invalid_position", attemptCount = 1)))

        assertEquals(listOf("keep"), select(outbox).map { it.mutationId })
    }

    // Rule 5

    @Test
    fun `a pen erase is not held by the book key in its payload`() = runTest {
        val outbox = QueueOutbox(listOf(book(bookX, nextAttemptAt = farFuture, attemptCount = 1), penErase("s1", bookX)))

        assertEquals(listOf("erase-s1"), select(outbox).map { it.mutationId })
    }

    @Test
    fun `a queued delete of a book stays ahead of a later upsert of it`() = runTest {
        val outbox = QueueOutbox(
            listOf(book(bookX, "delete", operation = SyncOutboxEntry.OPERATION_DELETE), position(bookY), book(bookX, "upsert")),
        )

        val selected = select(outbox).map { it.mutationId }

        assertTrue(selected.indexOf("delete") < selected.indexOf("upsert"), "the upsert went ahead of the delete: $selected")
    }

    @Test
    fun `an upsert of a book that was sent before its delete stays ahead of it`() = runTest {
        val outbox = QueueOutbox(
            listOf(book(bookX, "upsert", state = SyncOutboxEntry.STATE_DISPATCHED), book(bookX, "delete", operation = SyncOutboxEntry.OPERATION_DELETE)),
        )

        assertEquals(listOf("upsert", "delete"), select(outbox).map { it.mutationId })
    }

    @Test
    fun `the pass keeps a book delete ahead of a later upsert of it`() = runTest {
        val sentLibrary = mutableListOf<String>()
        val entries = listOf(
            book(bookX, "delete", operation = SyncOutboxEntry.OPERATION_DELETE),
            savedItem("i1", attemptCount = 0),
            book(bookX, "upsert"),
        )

        SyncBoundedPass(SyncPullEngine(NoCheckpoints())).execute(
            destinationId = "parrot-cloud", remoteAccountId = account, batchSize = 50,
            selectEntries = { entries },
            pushProgressEntries = { it.size },
            pushLibraryMutationEntries = { sent, _ -> sentLibrary += sent.map { it.mutationId }; sent.size },
            fetchAndApply = { cursor, _, _ -> SyncPullPage(0, cursor, false) },
            pendingMutationCount = { 0 },
        )

        assertEquals(listOf("delete", "upsert", "item-i1"), sentLibrary)
    }

    // Rule 6

    @Test
    fun `a book retrying ten times keeps holding its dependents and nothing is sent`() = runTest {
        val outbox = QueueOutbox(
            listOf(book(bookX, nextAttemptAt = farFuture, attemptCount = 10), position(bookX), savedItem("i1", attemptCount = 0), penUpload("s1")),
        )
        val server = FirstAnswerServer()

        repeat(3) { runPass(outbox, server, now = BEFORE_ANY_RETRY) }

        assertEquals(emptyList(), server.answeredIds, "a dependent was sent while its book was still retrying")
        assertEquals(listOf(null, null, null), outbox.all.drop(1).map { it.lastError })
        assertEquals(3, waiting(outbox), "they wait as long as the book does")
    }

    @Test
    fun `dependents held by a backing off book do not take the places of other kinds`() = runTest {
        val held = (1..60).map { savedItem("i$it", attemptCount = 0) }
        val outbox = QueueOutbox(listOf(book(bookX, nextAttemptAt = farFuture, attemptCount = 1)) + held + position(bookY))

        assertEquals(listOf("position-$bookY"), select(outbox, max = 50).map { it.mutationId })
    }

    // Rule 7

    @Test
    fun `nothing held for one account is sent under another`() = runTest {
        val bOnly = position(bookY, "b-position", cloudUserId = "account-b")
        val outbox = QueueOutbox(
            listOf(book(bookX, nextAttemptAt = farFuture, attemptCount = 1), position(bookX), bOnly),
        )

        assertEquals(listOf("b-position"), select(outbox, forAccount = "account-b").map { it.mutationId })
        assertEquals(emptyList(), select(outbox, forAccount = account).map { it.mutationId })
    }

    @Test
    fun `a book queued for another account does not hold this account's position`() = runTest {
        val outbox = QueueOutbox(
            listOf(book(bookX, cloudUserId = "account-b", nextAttemptAt = farFuture, attemptCount = 1), position(bookX)),
        )

        assertEquals(listOf("position-$bookX"), select(outbox).map { it.mutationId })
    }

    // Round 2, rules 2 to 4: a change whose book can never land is parked, never sent, and stops counting

    @Test
    fun `a book refused and reopened by the next pass holds its dependents whatever the refusal was`() = runTest {
        // Every last_error the reopen query handles (SyncOutbox.sq reopenPreservedNonProgressConflicts): the book is retrying, not refused for good.
        val refusals = listOf(
            null, "library_book_hash_taken", "Revival kept failing", "id_mismatch", "identity_required",
            "id_mismatch (repair failed: boom)", "Remote mutation conflict",
        )
        for (error in refusals) {
            val outbox = QueueOutbox(
                listOf(book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = error), position(bookX), savedItem("i1", attemptCount = 0), penUpload("s1")),
            )
            val server = FirstAnswerServer()

            runPass(outbox, server, now = BEFORE_ANY_RETRY)

            assertEquals(emptyList(), server.answeredIds, "a dependent was sent while its book was refused with '$error'")
            assertEquals(emptyList(), outbox.parked(), "nothing is parked for a book the reopen resets ('$error'): ${outbox.all}")
            assertEquals(3, outbox.all.count { it.entityType != SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK }, "the dependents stay queued ('$error')")
            assertEquals(3, waiting(outbox), "they still wait for the book ('$error')")
        }
    }

    @Test
    fun `the reopen rule says which preserved rows come back`() {
        val errors = listOf(null, "library_book_hash_taken", "Revival kept failing", "id_mismatch (repair failed: boom)", "anything else")
        for (type in listOf(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION)) {
            for (error in errors) {
                assertTrue(book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = error).copy(entityType = type).reopensOnNextPass(), "$type '$error'")
            }
        }
        assertTrue(!book(bookX).reopensOnNextPass(), "a pending row is not preserved")
        assertTrue(!position(bookX).copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED).reopensOnNextPass(), "a reading place conflict stays")
        assertTrue(!parked(savedItem("i1")).reopensOnNextPass(), "a parked saved item is not a book row")
    }

    @Test
    fun `a parked saved item and pen stroke are sent once when their book is later accepted`() = runTest {
        val outbox = QueueOutbox(
            listOf(savedItem("i1", lastError = LIBRARY_BOOK_NOT_FOUND), penUpload("s1").copy(lastError = LIBRARY_BOOK_NOT_FOUND, attemptCount = 1)),
        )
        val landing = Landing(BookStanding.NEVER_SENT)
        val server = FirstAnswerServer()

        runPass(outbox, server, now = farFuture, bookOf = landing)
        assertEquals(emptyList(), server.answeredIds, "nothing is sent for a book that has no upload")
        assertEquals(listOf("item-i1", "pen-s1"), outbox.parked())

        server.books += bookX
        landing.standing = BookStanding.SENT
        repeat(3) { runPass(outbox, server, now = farFuture, bookOf = landing) }

        assertEquals(mapOf("i1" to 1, "s1" to 1), server.answeredByEntity.mapValues { it.value.size }, "each is sent once: ${server.answeredByEntity}")
        assertTrue(outbox.all.isEmpty(), "both landed: ${outbox.all}")
        assertEquals(0, waiting(outbox))
    }

    @Test
    fun `a book that lands queues the reading place of the device once`() = runTest {
        val outbox = QueueOutbox(listOf(position(bookX, lastError = LIBRARY_BOOK_NOT_FOUND, attemptCount = 1)))
        val landing = Landing(BookStanding.NEVER_SENT, place = position(bookX, "place-now"))
        val server = FirstAnswerServer()

        runPass(outbox, server, now = farFuture, bookOf = landing)
        assertEquals(emptyList(), server.answeredIds)
        assertEquals(listOf(SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION), outbox.all.map { it.entityType }, "the dropped place is remembered: ${outbox.all}")
        assertEquals(0, waiting(outbox))

        server.books += bookX
        landing.standing = BookStanding.SENT
        repeat(3) { runPass(outbox, server, now = farFuture, bookOf = landing) }

        assertEquals(listOf("place-now"), server.answeredIds, "the place of the device goes once")
        assertTrue(outbox.all.isEmpty(), "${outbox.all}")
    }

    @Test
    fun `a book that lands with no reading place on the device queues none`() = runTest {
        val outbox = QueueOutbox(listOf(parkedPlace(bookX)))
        val server = FirstAnswerServer().also { it.books += bookX }

        repeat(2) { runPass(outbox, server, now = farFuture, bookOf = Landing(BookStanding.SENT)) }

        assertEquals(emptyList(), server.answeredIds)
        assertTrue(outbox.all.isEmpty(), "the memory is spent: ${outbox.all}")
    }

    @Test
    fun `dependents parked for a gone book stay while its upload or delete is queued and go when it has been sent`() = runTest {
        val gone = standing(bookX to BookStanding.GONE)
        for (queued in listOf(book(bookX), book(bookX, "tombstone", operation = SyncOutboxEntry.OPERATION_DELETE))) {
            val outbox = QueueOutbox(listOf(queued, parked(savedItem("i1")), parked(penUpload("s1")), parkedPlace(bookX)))

            select(outbox, bookOf = gone)
            assertEquals(listOf("item-i1", "pen-s1"), outbox.parked(), "they stay while ${queued.mutationId} is queued")
            assertEquals(4, outbox.all.size)

            outbox.delete(queued.mutationId)
            select(outbox, bookOf = gone)
            assertTrue(outbox.all.isEmpty(), "nothing is left for ever once it was sent: ${outbox.all}")
        }
    }

    @Test
    fun `a book deleted with a queued saved item and pen stroke sends neither and nothing waits`() = runTest {
        for (queue in listOf(
            listOf(book(bookX, "delete", operation = SyncOutboxEntry.OPERATION_DELETE), savedItem("i1", attemptCount = 0), penUpload("s1"), position(bookX)),
            listOf(savedItem("i1", attemptCount = 0), penUpload("s1"), position(bookX), book(bookX, "delete", operation = SyncOutboxEntry.OPERATION_DELETE)),
        )) {
            val outbox = QueueOutbox(queue)
            val server = FirstAnswerServer()

            // The book row is gone from the device, as the adapter reports once the book is deleted (the pass sends the delete, then selects again).
            runPass(outbox, server, now = BEFORE_ANY_RETRY, bookOf = standing(bookX to BookStanding.GONE))

            assertEquals(emptyList(), server.answeredIds, "a dependent of a deleted book was sent: $queue")
            assertEquals(0, waiting(outbox))
            // The adapter-like pass sends the delete, then selects again: the book is gone with nothing of it queued, so the parked rows go with it.
            val left = outbox.all.filter { it.entityId in setOf("i1", "s1") }
            assertEquals(emptyList(), left.filter { !it.isParkedForMissingBook() }, "a dependent of a deleted book is still queued: ${outbox.all}")
            assertEquals(emptyList(), left, "the dependents of a deleted book are dropped, not kept: ${outbox.all}")
        }
    }

    @Test
    fun `an upsert of a book that comes after its delete holds its dependents`() = runTest {
        val outbox = QueueOutbox(
            listOf(book(bookX, "delete", operation = SyncOutboxEntry.OPERATION_DELETE), book(bookX, "revive", nextAttemptAt = farFuture, attemptCount = 1), savedItem("i1", attemptCount = 0)),
        )

        assertEquals(listOf("delete"), select(outbox).map { it.mutationId })
        assertEquals(emptyList(), outbox.parked(), "the book is coming back: its dependents wait for it")
    }

    @Test
    fun `dependents of a book gone from the device are parked while its upload is queued`() = runTest {
        val outbox = QueueOutbox(listOf(book(bookX), position(bookX), savedItem("i1", attemptCount = 0)))

        assertEquals(listOf("book-$bookX"), select(outbox, bookOf = standing(bookX to BookStanding.GONE)).map { it.mutationId })
        assertEquals(listOf("item-i1"), outbox.parked())
        assertEquals(0, waiting(outbox), "the place and the item no longer wait")
    }

    @Test
    fun `a place of a book gone from the device is still sent once before the server has said anything`() = runTest {
        val outbox = QueueOutbox(listOf(position(bookX)))

        assertEquals(listOf("position-$bookX"), select(outbox, bookOf = standing(bookX to BookStanding.GONE)).map { it.mutationId })
    }

    @Test
    fun `a refusal for a missing book of a book gone from the device ends the change`() = runTest {
        val outbox = QueueOutbox(
            listOf(position(bookX, lastError = LIBRARY_BOOK_NOT_FOUND, attemptCount = 1), savedItem("i1", lastError = LIBRARY_BOOK_NOT_FOUND)),
        )
        val server = FirstAnswerServer()

        runPass(outbox, server, now = farFuture, bookOf = standing(bookX to BookStanding.GONE))

        assertEquals(emptyList(), server.answeredIds)
        assertEquals(listOf("item-i1"), outbox.parked())
        assertEquals(0, waiting(outbox))
    }

    @Test
    fun `a change refused for a missing book that is on the device with no upload queued ends and is not sent again`() = runTest {
        val outbox = QueueOutbox(
            listOf(position(bookX, lastError = LIBRARY_BOOK_NOT_FOUND, attemptCount = 1), savedItem("i1", lastError = LIBRARY_BOOK_NOT_FOUND)),
        )

        val selected = select(outbox, now = farFuture, bookOf = standing(bookX to BookStanding.NEVER_SENT))

        assertEquals(emptyList(), selected.map { it.mutationId }, "the book was never sent and nothing queues it: sending again only repeats the refusal")
        assertEquals(listOf("item-i1"), outbox.parked())
        assertEquals(0, waiting(outbox))
    }

    @Test
    fun `a dependent whose book Parrot Cloud keeps refusing is sent again once at most`() = runTest {
        val outbox = QueueOutbox(listOf(position(bookX), savedItem("i1", attemptCount = 0), penUpload("s1")))
        val server = FirstAnswerServer()

        repeat(6) { runPass(outbox, server, now = farFuture) }

        assertEquals(
            mapOf(bookX to 2, "i1" to 2, "s1" to 2),
            server.answeredByEntity.mapValues { it.value.size },
            "each is sent, refused, sent again under a new id, refused again: ${server.answeredByEntity}",
        )
        assertEquals(listOf("item-i1", "pen-s1").size, outbox.parked().size, "the place is dropped, the other two are parked: ${outbox.all}")
        assertEquals(0, waiting(outbox))
    }

    @Test
    fun `a twice refused bookmark can sync after its book first arrives`() = runTest {
        val entry = savedItem("i1", lastError = LIBRARY_BOOK_STILL_NOT_FOUND)
        val outbox = QueueOutbox(listOf(entry))

        assertTrue(select(outbox, bookOf = standing(bookX to BookStanding.NEVER_SENT)).isEmpty())
        assertEquals(listOf(entry.mutationId), outbox.parked())

        val selected = select(outbox, bookOf = standing(bookX to BookStanding.SENT))

        assertEquals(listOf(entry.entityId), selected.map { it.entityId })
        assertTrue(selected.single().mutationId != entry.mutationId)
        assertEquals(emptyList(), outbox.parked())
    }

    @Test
    fun `a previously parked bookmark needs a live row before it can retry`() = runTest {
        val saved = parked(savedItem("i1")).copy(lastError = BOOK_REFUSED_AFTER_RESEND)
        val otherAccount = saved.copy(mutationId = "other-account-item", cloudUserId = "other-account")
        val outbox = QueueOutbox(listOf(saved, otherAccount))
        val preflight = SyncOutboxPreflight(outbox)

        assertTrue(select(outbox).isEmpty())
        preflight.reviveRefusedChangesForBooks(account, setOf("another-book"), rows)
        assertTrue(select(outbox).isEmpty())

        preflight.reviveRefusedChangesForBooks(account, setOf(bookX), rows)
        val next = select(outbox).single()
        assertEquals(saved.entityId, next.entityId)
        assertTrue(next.mutationId != saved.mutationId)
        assertEquals(otherAccount, outbox.all.first { it.cloudUserId == otherAccount.cloudUserId })

        outbox.markConflict(next.mutationId, BOOK_REFUSED_AFTER_RESEND)
        assertTrue(select(outbox).isEmpty())
    }

    @Test
    fun `a live row does not revive a bookmark for a book queued for deletion`() = runTest {
        val saved = parked(savedItem("i1")).copy(lastError = BOOK_REFUSED_AFTER_RESEND)
        val deletion = book(bookX, operation = SyncOutboxEntry.OPERATION_DELETE)
        val outbox = QueueOutbox(listOf(saved, deletion))

        SyncOutboxPreflight(outbox).reviveRefusedChangesForBooks(account, setOf(bookX), rows)

        assertEquals(listOf(saved.mutationId), outbox.parked())
    }

    @Test
    fun `a saved item refused before its book was queued lands once the book is queued and accepted`() = runTest {
        val server = FirstAnswerServer()
        val outbox = QueueOutbox(listOf(savedItem("i1", attemptCount = 0)))
        runPass(outbox, server, now = BEFORE_ANY_RETRY)
        assertEquals(listOf(LIBRARY_BOOK_NOT_FOUND), outbox.all.map { it.lastError })
        outbox.enqueue(book(bookX))
        runPass(outbox, server, now = BEFORE_ANY_RETRY)
        runPass(outbox, server, now = farFuture)

        assertTrue(outbox.all.isEmpty(), "the saved item never landed: ${outbox.all}")
        assertEquals(listOf("rejected", "accepted"), server.itemsAnswered)
    }

    @Test
    fun `a book refused for good for one account parks nothing of another`() = runTest {
        val outbox = QueueOutbox(
            listOf(
                book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED),
                position(bookX),
                position(bookX, "b-position", cloudUserId = "account-b"),
            ),
        )

        assertEquals(listOf("b-position"), select(outbox, forAccount = "account-b").map { it.mutationId })
        assertTrue("position-$bookX" in outbox.all.map { it.mutationId }, "account A's row is untouched by account B's pass")
    }


    // Round 5: the reopen is bounded (docs/sync-book-dependency-plan.md, round 5)

    private val t0 = Instant.parse("2026-11-18T12:00:00Z")

    /** One pass as the adapter runs it: the reopen first, then the selection and the push, both at [at]. */
    private suspend fun adapterPass(outbox: QueueOutbox, server: FirstAnswerServer, at: Instant, bookOf: BookReferences = unsent) {
        outbox.reopenPreservedNonProgressConflicts(account, at)
        runPass(outbox, server, now = at.toString(), bookOf = bookOf)
    }

    /** Parrot Cloud has never accepted these books, which is what the adapter reports for a book whose upload keeps being refused. */
    private val unsent = standing(bookX to BookStanding.NEVER_SENT, bookY to BookStanding.NEVER_SENT)

    private val hashTaken = mapOf(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK to "library_book_hash_taken")

    private fun session(id: String) = SyncOutboxEntry(
        "session-$id", account, SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, id, SyncOutboxEntry.OPERATION_UPSERT, "{}", null,
        "2026-11-18T00:00:00Z", 0, null, null,
    )

    @Test
    fun `a book refused on every attempt is sent three more times and then never again`() = runTest {
        val outbox = QueueOutbox(listOf(book(bookX)))
        val server = FirstAnswerServer(conflictFor = hashTaken)

        repeat(20) { n -> adapterPass(outbox, server, t0 + (n * 11).minutes) }

        val books = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK
        assertEquals(1 + SyncOutboxEntry.REOPEN_LIMIT, server.sent[books], "sends of a book that is refused every time")
        val row = outbox.all.single()
        assertEquals(SyncOutboxEntry.STATE_CONFLICT_PRESERVED, row.state, "the refused book stays preserved")
        assertTrue(row.isFinalRefusal(), "and it is final: $row")
    }

    @Test
    fun `a reopen within the spacing window does not resend`() = runTest {
        val outbox = QueueOutbox(listOf(book(bookX)))
        val server = FirstAnswerServer(conflictFor = hashTaken)
        val books = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK

        adapterPass(outbox, server, t0)
        adapterPass(outbox, server, t0 + 1.minutes)
        assertEquals(2, server.sent[books], "the first reopen is not held back")
        adapterPass(outbox, server, t0 + 5.minutes)
        adapterPass(outbox, server, t0 + 10.minutes)
        assertEquals(2, server.sent[books], "inside ten minutes of the last reopen nothing goes")
        adapterPass(outbox, server, t0 + 12.minutes)
        assertEquals(3, server.sent[books], "ten minutes after the last reopen the next attempt goes")
    }

    @Test
    fun `the dependents of a book that was refused for good are parked and nothing waits for them`() = runTest {
        val outbox = QueueOutbox(listOf(book(bookX), position(bookX), savedItem("i1", attemptCount = 0), penUpload("s1")))
        val server = FirstAnswerServer(conflictFor = hashTaken)

        repeat(20) { n -> adapterPass(outbox, server, t0 + (n * 11).minutes) }

        assertEquals(emptyList(), server.answeredIds, "no dependent was ever sent")
        assertEquals(listOf("item-i1", "pen-s1"), outbox.parked(), "kept on this phone, not sent: ${outbox.all}")
        assertEquals(0, waiting(outbox), "nothing waits for the book")
        assertEquals(0, SyncOutboxPreflight(outbox).pendingCount(account), "the final book itself is not a change that waits")
    }

    @Test
    fun `a book that is final is not counted while one that will be reopened still is`() = runTest {
        val refused = book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = "library_book_hash_taken")
        assertEquals(1, SyncOutboxPreflight(QueueOutbox(listOf(refused))).pendingCount(account), "a refused book with reopens left still waits")
        assertEquals(0, SyncOutboxPreflight(QueueOutbox(listOf(refused.copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())))).pendingCount(account))
    }

    @Test
    fun `a final book that lands by another path gives its parked dependents back`() = runTest {
        val finalBook = book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = "library_book_hash_taken")
            .copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())
        val outbox = QueueOutbox(listOf(finalBook, savedItem("i1", attemptCount = 0), penUpload("s1")))
        val landing = Landing(BookStanding.NEVER_SENT)

        assertEquals(emptyList(), select(outbox, bookOf = landing).map { it.mutationId }, "nothing goes while the book is refused")
        assertEquals(listOf("item-i1", "pen-s1"), outbox.parked())

        landing.standing = BookStanding.SENT // a pull brought the book
        assertEquals(listOf("i1", "s1"), select(outbox, bookOf = landing).map { it.entityId }, "sent once, in queue order")
        assertEquals(emptyList(), outbox.parked(), "revived and sent once")
    }

    @Test
    fun `a reading session refused for good stops after the same limit`() = runTest {
        val outbox = QueueOutbox(listOf(session("a")))
        val server = FirstAnswerServer(conflictFor = mapOf(SyncOutboxEntry.ENTITY_TYPE_READING_SESSION to "reading_session_fields_required"))

        repeat(20) { n -> adapterPass(outbox, server, t0 + (n * 11).minutes) }

        assertEquals(1 + SyncOutboxEntry.REOPEN_LIMIT, server.sent[SyncOutboxEntry.ENTITY_TYPE_READING_SESSION])
        assertTrue(outbox.all.single().isFinalRefusal())
    }

    @Test
    fun `a reading session the server rejects as invalid is dropped from the outbox at once`() = runTest {
        val outbox = QueueOutbox(listOf(session("a")))
        val server = FirstAnswerServer(rejectFor = mapOf(SyncOutboxEntry.ENTITY_TYPE_READING_SESSION to "reading_session_fields_required"))

        repeat(3) { n -> adapterPass(outbox, server, t0 + (n * 11).minutes) }

        assertEquals(1, server.sent[SyncOutboxEntry.ENTITY_TYPE_READING_SESSION], "reopening cannot make it valid")
        assertEquals(emptyList(), outbox.all, "no row is kept")
    }

    @Test
    fun `a dropped invalid reading session is counted in the push summary`() = runTest {
        val outbox = QueueOutbox(listOf(session("a"), session("b")))
        val server = FirstAnswerServer(rejectFor = mapOf(SyncOutboxEntry.ENTITY_TYPE_READING_SESSION to "reading_session_fields_required"))
        val transport = object : LibraryMutationSyncTransport {
            override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?) =
                mutations.map { server.answer(it.mutationId, it.entityType, it.entityId, it.payload) }

            override suspend fun pull(cursor: String?, limit: Int) = SyncChangePage(emptyList(), cursor, false)
        }

        val summary = LibraryMutationSyncEngine(outbox, NoMerger(), { _, _ -> false }).push(
            entries = outbox.all, transport = transport, applier = NoopApplier(), cursor = "0",
        )

        assertEquals(2, summary.droppedInvalidSessionCount)
        assertEquals(emptyList(), outbox.all)
    }

    @Test
    fun `a reading session the server rejects for another reason stops after the same limit and no longer waits`() = runTest {
        val outbox = QueueOutbox(listOf(session("a")))
        // Status "rejected", as the server sends it; a reason other than reading_session_fields_required keeps the bounded reopen.
        val server = FirstAnswerServer(rejectFor = mapOf(SyncOutboxEntry.ENTITY_TYPE_READING_SESSION to "some_other_reason"))

        repeat(20) { n -> adapterPass(outbox, server, t0 + (n * 11).minutes) }

        assertEquals(1 + SyncOutboxEntry.REOPEN_LIMIT, server.sent[SyncOutboxEntry.ENTITY_TYPE_READING_SESSION], "sends of a session that is rejected every time")
        assertTrue(outbox.all.single().isFinalRefusal(), "it is final: ${outbox.all}")
        assertEquals(0, waiting(outbox), "a session refused for good does not wait")
    }

    @Test
    fun `a book refused twice then accepted on the third attempt lands and its dependents follow once in order`() = runTest {
        val outbox = QueueOutbox(listOf(book(bookX), position(bookX), savedItem("i1", attemptCount = 0), penUpload("s1")))
        val server = FirstAnswerServer(conflictFor = hashTaken, acceptBookOnSend = 3)
        val books = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK

        adapterPass(outbox, server, t0)
        adapterPass(outbox, server, t0 + 11.minutes)
        assertEquals(2, server.sent[books])
        assertEquals(emptyList(), server.answeredIds, "held while the book is refused")
        adapterPass(outbox, server, t0 + 22.minutes)
        repeat(5) { n -> adapterPass(outbox, server, t0 + (30 + n * 11).minutes) }

        assertEquals(3, server.sent[books], "the book landed on its third send and was not sent again")
        assertEquals(setOf(bookX), server.books)
        assertEquals(listOf("accepted"), server.itemsAnswered.take(1), "the saved item was accepted")
        assertEquals(1, server.answeredByEntity.getValue("i1").size, "the saved item is sent once")
        assertEquals(1, server.answeredByEntity.getValue("s1").size, "the pen stroke is sent once")
        assertEquals(listOf(bookX), server.positionsAccepted, "the place is sent once")
        assertEquals(emptyList(), outbox.all, "the outbox is empty")
    }

    @Test
    fun `final and held rows do not crowd sendable ones out of a batch`() = runTest {
        val finalBook = book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = "library_book_hash_taken")
            .copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())
        val reopening = book(bookY, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = "library_book_hash_taken")
        val outbox = QueueOutbox(
            listOf(finalBook, reopening, position(bookX), position(bookY), session("a"), session("b")),
        )

        val picked = select(outbox, max = 2, bookOf = unsent).map { it.mutationId }

        assertEquals(listOf("session-a", "session-b"), picked, "the batch holds the two rows that can go")
    }

    @Test
    fun `a new change to a book whose upload is final gets a fresh set of attempts`() = runTest {
        val finalBook = book(bookX, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = "library_book_hash_taken")
            .copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())
        val fresh = book(bookX, mutationId = "book-new")
        val outbox = QueueOutbox(listOf(finalBook, fresh, savedItem("i1", attemptCount = 0)))
        val server = FirstAnswerServer(conflictFor = hashTaken)

        repeat(20) { n -> adapterPass(outbox, server, t0 + (n * 11).minutes) }

        assertEquals(1 + SyncOutboxEntry.REOPEN_LIMIT, server.sent[SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK], "the new upsert has its own attempts; the final row is not sent")
        assertEquals(0, server.sent[SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM] ?: 0)
    }

    // A small driver: one pass, like the adapter's, over a server that keeps its first answer per mutation id.

    private suspend fun runPass(outbox: QueueOutbox, server: FirstAnswerServer, now: String, bookOf: BookReferences = rows) {
        val first = select(outbox, now = now, bookOf = bookOf)
        val libraryTransport = object : LibraryMutationSyncTransport {
            override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?) =
                mutations.map { server.answer(it.mutationId, it.entityType, it.entityId, it.payload) }

            override suspend fun pull(cursor: String?, limit: Int) = SyncChangePage(emptyList(), cursor, false)
        }
        // ParrotCloudSyncAdapter.pushLibraryMutations: books go alone first (LibraryMutationBatch), then the rest is selected again; five chunks at most.
        val libraryEntries = first.filter { it.entityType != SyncOutboxEntry.ENTITY_TYPE_READING_POSITION }
        var chunk = libraryEntries
        val attempted = mutableSetOf<String>()
        var chunks = 0
        while (chunk.isNotEmpty() && chunks < 5) {
            val unattempted = chunk.filter { it.mutationId !in attempted }
            val batch = unattempted.filter { it.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK }.ifEmpty { unattempted }
            if (batch.isEmpty()) break
            attempted += batch.map { it.mutationId }
            LibraryMutationSyncEngine(outbox, NoMerger(), { _, _ -> false }).push(
                entries = batch, transport = libraryTransport, applier = NoopApplier(), cursor = "0",
            )
            chunks++
            chunk = select(outbox, now = now, bookOf = bookOf).filter { it.entityType != SyncOutboxEntry.ENTITY_TYPE_READING_POSITION }
        }
        val positions = (if (libraryEntries.isEmpty()) first else select(outbox, now = now, bookOf = bookOf))
            .filter { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION }
        if (positions.isEmpty()) return
        val transport = RecordingTransport(
            pushResults = positions.map { entry ->
                val answer = server.answer(entry.mutationId, entry.entityType, entry.entityId, entry.payload)
                if (answer.status == "accepted") ProgressPushResult.Accepted(entry.mutationId, "1")
                else ProgressPushResult.Rejected(entry.mutationId, answer.reason ?: "rejected")
            },
        )
        ProgressSyncEngine(outbox, RecordingPositionDatabase(), RecordingWrites(), RecordingSyncedReading()).push(
            positions, transport,
            ProgressOutboxCodec { entry ->
                ProgressMutation(
                    mutationId = entry.mutationId, entityId = entry.entityId, remoteBookId = entry.entityId,
                    libraryBookId = entry.entityId, kind = ProgressKind.EBOOK, snapshot = snapshot(), baseVersion = null,
                    observedAt = entry.createdAt,
                )
            },
        )
    }

    private fun snapshot() = ProgressSnapshot(
        timestamp = 1L, createdAt = "2026-11-18T00:00:00Z", updatedAt = "2026-11-18T00:00:00Z", locator = null,
        audioTimestampMs = null, chapterIndex = null, progression = null, totalChapters = null,
        totalDurationMs = null, totalProgression = null, position = null,
    )

    /** Parrot Cloud as far as these tests need it: a book it holds, and the same answer again for a mutation id it has seen. */
    private inner class FirstAnswerServer(
        /** Entity types the server refuses with a conflict, and why (a book refused for good, a session with no fields). */
        val conflictFor: Map<String, String> = emptyMap(),
        /** The book's upsert is accepted from this send on (1-based); null: [conflictFor] decides every time. */
        val acceptBookOnSend: Int? = null,
        /** Entity types the server refuses with status "rejected" and this reason, as it does a session with no fields. */
        val rejectFor: Map<String, String> = emptyMap(),
    ) {
        /** How many mutations of each entity type reached the server (a replayed id is not counted). */
        val sent = mutableMapOf<String, Int>()
        val books = mutableSetOf<String>()
        val positionsAccepted = mutableListOf<String>()
        val itemsAnswered = mutableListOf<String>()
        val answeredIds = mutableListOf<String>()
        val answeredByEntity = mutableMapOf<String, MutableList<String>>()
        private val answers = mutableMapOf<String, SyncMutationResponse>()

        fun answer(mutationId: String, entityType: String, entityId: String, payload: String): SyncMutationResponse =
            answers.getOrPut(mutationId) {
                sent[entityType] = (sent[entityType] ?: 0) + 1
                rejectFor[entityType]?.let { return@getOrPut SyncMutationResponse(mutationId, "rejected", null, null, it) }
                val conflictReason = conflictFor[entityType]
                if (conflictReason != null && (entityType != SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK || acceptBookOnSend == null || sent.getValue(entityType) < acceptBookOnSend)) {
                    return@getOrPut SyncMutationResponse(mutationId, "conflict", null, null, conflictReason)
                }
                if (entityType != SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK) {
                    answeredIds += mutationId
                    answeredByEntity.getOrPut(entityId) { mutableListOf() } += mutationId
                }
                val accepted = SyncMutationResponse(mutationId, "accepted", 1L, null, null)
                when (entityType) {
                    SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK -> accepted.also { books += entityId }
                    SyncOutboxEntry.ENTITY_TYPE_READING_POSITION ->
                        if (entityId in books) accepted.also { positionsAccepted += entityId }
                        else SyncMutationResponse(mutationId, "rejected", null, null, LIBRARY_BOOK_NOT_FOUND)
                    else ->
                        if (bookX in books) accepted.also { itemsAnswered += "accepted" }
                        else SyncMutationResponse(mutationId, "rejected", null, null, LIBRARY_BOOK_NOT_FOUND)
                            .also { itemsAnswered += "rejected" }
                }
            }
    }
}

private class NoMerger : LibraryBookMerger {
    override suspend fun merge(fromId: String, intoId: String) = Unit
}

private class NoopApplier : LibraryMutationApplier {
    override suspend fun onAccepted(entry: SyncOutboxEntry, response: SyncMutationResponse) = Unit
    override suspend fun onConflict(entry: SyncOutboxEntry, response: SyncMutationResponse) = Unit
    override suspend fun onDuplicate(entry: SyncOutboxEntry, response: SyncMutationResponse) = Unit
}

private class NoCheckpoints : SyncCheckpointDatabase {
    override suspend fun getCheckpoint(destinationId: String, remoteAccountId: String): SyncCheckpoint? = null
    override suspend fun saveCheckpoint(checkpoint: SyncCheckpoint) = Unit
    override suspend fun clearAllData() = Unit
}

/**
 * An outbox that keeps its rows in a list, in queue order, and like the real one offers only the account's own rows and
 * those whose retry time has come. A failure counts an attempt; a renewal changes only the id, state and error.
 */
private class QueueOutbox(initial: List<SyncOutboxEntry>) : SyncOutboxDatabase {
    private val rows = initial.toMutableList()
    val all: List<SyncOutboxEntry> get() = rows.toList()

    override suspend fun enqueue(entry: SyncOutboxEntry) { rows += entry }
    override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
    override suspend fun getPending(cloudUserId: String) = rows.filter { it.cloudUserId == cloudUserId }
    override suspend fun getEligible(cloudUserId: String, now: String) = getPending(cloudUserId).filter {
        it.state != SyncOutboxEntry.STATE_CONFLICT_PRESERVED && (it.nextAttemptAt == null || it.nextAttemptAt!! <= now)
    }

    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
    override suspend fun markDispatched(mutationId: String) = update(mutationId) { it.copy(state = SyncOutboxEntry.STATE_DISPATCHED) }
    override suspend fun markConflict(mutationId: String, error: String) =
        update(mutationId) { it.copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = error) }
    override suspend fun delete(mutationId: String) { rows.removeAll { it.mutationId == mutationId } }
    override suspend fun deleteByEntityType(entityType: String) { rows.removeAll { it.entityType == entityType } }
    override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) =
        update(mutationId) { it.copy(attemptCount = it.attemptCount + 1, nextAttemptAt = nextAttemptAt, lastError = error) }
    @OptIn(ExperimentalUuidApi::class)
    override suspend fun reopenPreservedNonProgressConflicts(cloudUserId: String, now: Instant) {
        rows.replaceAll { if (it.cloudUserId == cloudUserId && it.reopenDueAt(now)) it.reopenedAt(now, Uuid.random().toString()) else it }
    }
    override suspend fun renewMutationId(mutationId: String, newMutationId: String, lastError: String?) =
        update(mutationId) { it.copy(mutationId = newMutationId, state = SyncOutboxEntry.STATE_PENDING, lastError = lastError) }
    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = Unit
    override suspend fun clearAllData() = Unit

    private fun update(mutationId: String, change: (SyncOutboxEntry) -> SyncOutboxEntry) {
        val index = rows.indexOfFirst { it.mutationId == mutationId }
        if (index >= 0) rows[index] = change(rows[index])
    }
}
