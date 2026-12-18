package com.retro99.cloudaccount.data

import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.pen.PenStrokeSyncDatabase
import com.retro99.database.api.statistics.ReadingSessionDatabase
import com.retro99.database.api.sync.SyncCheckpointDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.saved.SavedItemEntity
import com.retro99.database.api.saved.SavedItemsDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class CloudPendingChangesDataRepositoryTest {
    @Test
    fun `only eligible cloud mutations are counted as uploadable`() {
        assertTrue(entry(SyncOutboxEntry.STATE_PENDING).isUploadableCloudMutation())
        assertTrue(entry(SyncOutboxEntry.STATE_DISPATCHED).isUploadableCloudMutation())
        assertFalse(entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).isUploadableCloudMutation())
        assertFalse(entry("ignored").copy(entityType = "local_only").isUploadableCloudMutation())
    }

    @Test
    fun `a change parked for a missing book counts toward the sign out warning`() {
        val parked = entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(
            entityType = SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, lastError = "library_book_never_landed",
        )
        val refusedAgain = parked.copy(mutationId = "again", lastError = "library_book_never_landed_after_resend")
        val counts = parkedCloudChangeCounts(listOf(parked, refusedAgain))

        assertEquals(mapOf(CloudPendingChangeKind.SAVED_ITEMS to 2), counts)
        assertEquals(2, CloudPendingChanges(parkedByKind = counts).signOutLossCount)
        // The sync card and the synced state still ignore them: nothing will ever send a parked change.
        assertEquals(0, CloudPendingChanges(parkedByKind = counts).uploadableCount)
    }

    @Test
    fun `a book refused for good is counted as refused and not as waiting`() = runTest {
        val final = entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(
            entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong(),
        )
        val reopening = final.copy(mutationId = "again", localGeneration = 1)
        val queued = entry(SyncOutboxEntry.STATE_PENDING)

        assertEquals(1, refusedForGoodCount(listOf(final, reopening, queued)))
    }

    @Test
    fun `a final refusal counts toward the sign out warning`() {
        val final = entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(
            entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong(),
        )

        assertEquals(mapOf(CloudPendingChangeKind.BOOKS to 1), parkedCloudChangeCounts(listOf(final)))
    }

    @Test
    fun `a kept pen stroke delete and an ordinary conflict do not count as parked`() {
        val penDelete = entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(
            entityType = SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE,
            operation = SyncOutboxEntry.OPERATION_DELETE,
            lastError = "library_book_never_landed",
        )
        val readingConflict = entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED)
        val queued = entry(SyncOutboxEntry.STATE_PENDING).copy(lastError = "library_book_never_landed")

        assertEquals(emptyMap(), parkedCloudChangeCounts(listOf(penDelete, readingConflict, queued)))
    }

    @Test
    fun `sign out loss adds parked changes to uploadable ones by kind and is empty with nothing pending`() {
        val changes = CloudPendingChanges(
            uploadableByKind = mapOf(CloudPendingChangeKind.SAVED_ITEMS to 1),
            parkedByKind = mapOf(CloudPendingChangeKind.SAVED_ITEMS to 2, CloudPendingChangeKind.BOOKS to 1),
        )

        assertEquals(mapOf(CloudPendingChangeKind.SAVED_ITEMS to 3, CloudPendingChangeKind.BOOKS to 1), changes.signOutLossByKind)
        assertEquals(4, changes.signOutLossCount)
        assertEquals(0, CloudPendingChanges().signOutLossCount)
    }

    private val now = Instant.parse("2026-11-18T12:00:00Z")

    private fun preserved(type: String, id: String = "mutation", entityId: String = id) =
        entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = id, entityType = type, entityId = entityId)

    @Test
    fun `a preserved change the next pass after sign in sends again is not counted as lost`() {
        val savedItem = preserved(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "item")
        val setting = preserved(SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, "setting")
        val lost = preserved(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "lost")

        // The caller names the rows whose local data is swept again after sign in (get does, from the rows themselves).
        assertEquals(
            mapOf(CloudPendingChangeKind.SAVED_ITEMS to 1),
            parkedCloudChangeCounts(listOf(savedItem, setting, lost), now, notLost = setOf("item", "setting")),
        )
    }

    @Test
    fun `a saved item or setting is swept again only while Parrot Cloud never had it and it is not removed`() {
        assertFalse(changeLostOnSignOut(remoteRevision = null, deletedAt = null))
        assertTrue(changeLostOnSignOut(remoteRevision = 4L, deletedAt = null))
        assertTrue(changeLostOnSignOut(remoteRevision = null, deletedAt = "2026-11-18T10:00:00Z"))
        assertTrue(changeLostOnSignOut(remoteRevision = 4L, deletedAt = "2026-11-18T10:00:00Z"))
    }

    @Test
    fun `a reopen kind with reopens left and its reopen due is waiting not lost`() {
        val kinds = SyncOutboxEntry.REOPENED_CONFLICT_ENTITY_TYPES.toList()
        val due = kinds.map { preserved(it, it).copy(localGeneration = 1L, nextAttemptAt = (now - 11.minutes).toString()) }
        val neverReopened = kinds.map { preserved(it, "never-$it") }
        val all = due + neverReopened

        assertEquals(emptyMap(), parkedCloudChangeCounts(all, now))
        // library_book and book_link_decision are books, reading_session is reading history; each kind twice.
        assertEquals(mapOf(CloudPendingChangeKind.BOOKS to 4, CloudPendingChangeKind.READING_HISTORY to 2), dueReopenCounts(all, now))
    }

    @Test
    fun `a reopen row that is not due or parked or final or not a reopen kind is not waiting`() {
        val tooSoon = preserved(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "soon").copy(nextAttemptAt = (now - 2.minutes).toString())
        val final = preserved(SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, "final").copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())
        val parked = preserved(SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION, "parked").copy(lastError = "library_book_never_landed")
        val link = preserved(SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK, "link")
        val queued = preserved(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "queued").copy(state = SyncOutboxEntry.STATE_PENDING)

        assertEquals(emptyMap(), dueReopenCounts(listOf(tooSoon, final, parked, link, queued), now))
    }

    @Test
    fun `a due reopen row with no user is waiting because every pass binds it to the account first`() {
        val noUser = preserved(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "no-user").copy(cloudUserId = null)

        assertEquals(mapOf(CloudPendingChangeKind.BOOKS to 1), dueReopenCounts(listOf(noUser), now))
        assertEquals(emptyMap(), parkedCloudChangeCounts(listOf(noUser), now))
    }

    @Test
    fun `a reopen kind counts when its reopen is not due or it is parked or a final refusal`() {
        val tooSoon = preserved(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "soon").copy(nextAttemptAt = (now - 2.minutes).toString())
        val final = preserved(SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, "final").copy(localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong())
        val parked = preserved(SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION, "parked").copy(lastError = "library_book_never_landed")
        val parkedAgain = preserved(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "again").copy(lastError = "library_book_never_landed_after_resend")
        val link = preserved(SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK, "link")

        assertEquals(
            mapOf(CloudPendingChangeKind.BOOKS to 4, CloudPendingChangeKind.READING_HISTORY to 1),
            parkedCloudChangeCounts(listOf(tooSoon, final, parked, parkedAgain, link), now),
        )
    }

    @Test
    fun `get counts only the preserved changes sign out loses for good`() = runTest {
        val resent = preserved(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "resent")
        val editLost = preserved(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "edit")
        val removedLost = preserved(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "removed")
        val settingResent = preserved(SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, "setting-resent", "fontSize")
        val settingLost = preserved(SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, "setting-lost", "lineHeight")
        val reopenDue = preserved(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "book-due")
        val queued = resent.copy(mutationId = "queued", state = SyncOutboxEntry.STATE_PENDING)
        val items = mapOf(
            "resent" to (null to null),
            "edit" to (7L to null),
            "removed" to (null to "2026-11-18T10:00:00Z"),
        )
        val changes = CloudPendingChangesDataRepository(
            database = stub { name, _ ->
                if (name == "getPendingIncludingUnassigned") {
                    listOf(resent, editLost, removedLost, settingResent, settingLost, reopenDue, queued)
                } else {
                    null
                }
            },
            positions = stub { _, _ -> null },
            libraryBooks = stub { _, _ -> null },
            files = stub { _, _ -> emptyList<Any>() },
            sessions = stub { _, _ -> emptyList<Any>() },
            checkpoints = stub { _, _ -> null },
            bookStorage = stub { name, _ -> if (name == "getEnabled") MutableStateFlow(false) else null },
            penStrokes = stub { _, _ -> 0 },
            savedItems = stub { name, args ->
                if (name == "get") {
                    val (revision, deletedAt) = items.getValue(args!![0] as String)
                    stub<SavedItemEntity> { field, _ -> if (field == "getRemoteRevision") revision else if (field == "getDeletedAt") deletedAt else null }
                } else {
                    null
                }
            },
            readerSettings = stub { name, _ ->
                if (name == "getAll") {
                    listOf(
                        ReaderSettingsEntity("fontSize", "18", remoteRevision = null, deletedAt = null),
                        ReaderSettingsEntity("lineHeight", "1.4", remoteRevision = 3L, deletedAt = null),
                    )
                } else {
                    null
                }
            },
        ).get("account")

        assertEquals(mapOf(CloudPendingChangeKind.SAVED_ITEMS to 2, CloudPendingChangeKind.SETTINGS to 1), changes.parkedByKind)
        // The queued row and the due reopen row wait; the due one is never lost.
        assertEquals(mapOf(CloudPendingChangeKind.SAVED_ITEMS to 1, CloudPendingChangeKind.BOOKS to 1), changes.uploadableByKind.filterValues { it > 0 })
        // The queued row is for an item Parrot Cloud never had: the sweep after sign in queues it again, so it is not lost (QA-BUG-1174).
        assertEquals(4, changes.signOutLossCount)
    }

    @Test
    fun `get does not count a queued saved item or setting that the sweep after sign in sends again as lost`() = runTest {
        val newItem = entry(SyncOutboxEntry.STATE_PENDING).copy(mutationId = "new-item", entityType = SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, entityId = "new")
        val editedItem = newItem.copy(mutationId = "edited-item", entityId = "edited")
        val newSetting = newItem.copy(mutationId = "new-setting", entityType = SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, entityId = "fontSize")
        val editedSetting = newSetting.copy(mutationId = "edited-setting", entityId = "lineHeight")
        val session = entry(SyncOutboxEntry.STATE_PENDING).copy(mutationId = "session", entityType = SyncOutboxEntry.ENTITY_TYPE_READING_SESSION)
        val items = mapOf("new" to (null to null), "edited" to (7L to null))
        val changes = CloudPendingChangesDataRepository(
            database = stub { name, _ ->
                if (name == "getPendingIncludingUnassigned") listOf(newItem, editedItem, newSetting, editedSetting, session) else null
            },
            positions = stub { _, _ -> null },
            libraryBooks = stub { _, _ -> null },
            files = stub { _, _ -> emptyList<Any>() },
            sessions = stub { _, _ -> emptyList<Any>() },
            checkpoints = stub { _, _ -> null },
            bookStorage = stub { name, _ -> if (name == "getEnabled") MutableStateFlow(false) else null },
            penStrokes = stub { _, _ -> 0 },
            savedItems = stub { name, args ->
                if (name == "get") {
                    val (revision, deletedAt) = items.getValue(args!![0] as String)
                    stub<SavedItemEntity> { field, _ -> if (field == "getRemoteRevision") revision else if (field == "getDeletedAt") deletedAt else null }
                } else {
                    null
                }
            },
            readerSettings = stub { name, _ ->
                if (name == "getAll") {
                    listOf(
                        ReaderSettingsEntity("fontSize", "18", remoteRevision = null, deletedAt = null),
                        ReaderSettingsEntity("lineHeight", "1.4", remoteRevision = 3L, deletedAt = null),
                    )
                } else {
                    null
                }
            },
        ).get("account")

        // All five still wait for the next sync; only the edit of an item or setting Parrot Cloud has, and the session, are lost by sign-out.
        assertEquals(5, changes.uploadableCount)
        assertEquals(
            mapOf(CloudPendingChangeKind.SAVED_ITEMS to 1, CloudPendingChangeKind.SETTINGS to 1, CloudPendingChangeKind.READING_HISTORY to 1),
            changes.signOutLossByKind.filterValues { it > 0 },
        )
    }

    @Test
    fun `get with only a due reopen row warns and offers the sync because it is waiting`() = runTest {
        val changes = repository(listOf(preserved(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "book-due"))).get("account")

        assertEquals(mapOf(CloudPendingChangeKind.BOOKS to 1), changes.uploadableByKind.filterValues { it > 0 })
        assertEquals(emptyMap(), changes.parkedByKind)
        // The dialog warns and offers "Sync first" when signOutLossCount is over 0.
        assertEquals(1, changes.signOutLossCount)
    }

    @Test
    fun `get counts a due reopen row with no user as waiting not lost`() = runTest {
        val changes = repository(listOf(preserved(SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, "no-user").copy(cloudUserId = null))).get("account")

        assertEquals(1, changes.uploadableCount)
        assertEquals(emptyMap(), changes.parkedByKind)
        assertEquals(1, changes.signOutLossCount)
    }

    private fun repository(entries: List<SyncOutboxEntry>, books: Map<String, LibraryBookEntity> = emptyMap()) = CloudPendingChangesDataRepository(
        database = stub { name, _ -> if (name == "getPendingIncludingUnassigned") entries else null },
        positions = stub { _, _ -> null },
        libraryBooks = stub { name, args -> if (name == "getLibraryBookById") books[args!![0] as String] else null },
        files = stub { _, _ -> emptyList<Any>() },
        sessions = stub { _, _ -> emptyList<Any>() },
        checkpoints = stub { _, _ -> null },
        bookStorage = stub { name, _ -> if (name == "getEnabled") MutableStateFlow(false) else null },
        penStrokes = stub { _, _ -> 0 },
        savedItems = stub { _, _ -> null },
        readerSettings = stub { _, _ -> emptyList<Any>() },
    )

    private val bookX = "11111111-1111-4111-8111-111111111111"
    private val bookY = "22222222-2222-4222-8222-222222222222"

    private fun libraryRow(id: String, deletedAt: String?) = LibraryBookEntity(libraryBookId = id, title = "t", addedAt = "2026-11-01T00:00:00Z", deletedAt = deletedAt)

    private fun finalRefusal(type: String, entityId: String, payload: String) = SyncOutboxEntry(
        "refused-$entityId", "account", type, entityId, SyncOutboxEntry.OPERATION_UPSERT, payload, null, "2026-11-18T00:00:00Z", 0, null, "invalid",
        state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong(),
    )

    private fun sessionRefusal(book: String) =
        finalRefusal(SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, "session-$book", """{"session_id":"session-$book","book_uuid":"$book"}""")

    private fun decisionRefusal(vararg books: String): SyncOutboxEntry {
        val key = (listOf("audiobookshelf:abs-1") + books.map { "library:$it" }).joinToString("|")
        return finalRefusal(SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION, key, """{"pair_key":"$key","decision":"linked"}""")
    }

    private fun bookRow(operation: String, id: String = bookX) = SyncOutboxEntry(
        "$operation-$id", "account", SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, id, operation, "{}", null, "2026-11-18T00:00:00Z", 0, null, null,
        state = SyncOutboxEntry.STATE_PENDING,
    )

    @Test
    fun `a final session refusal of a soft deleted library book is not counted and the row is kept`() = runTest {
        val refusal = sessionRefusal(bookX)

        val changes = repository(listOf(refusal), mapOf(bookX to libraryRow(bookX, "2026-11-18T10:00:00Z"))).get("account")

        assertEquals(0, changes.refusedForGoodCount)
        assertEquals(1, refusedForGoodCount(listOf(refusal)), "the row itself is still a final refusal, only the warning skips it")
    }

    @Test
    fun `the same book revived counts its final session refusal again`() = runTest {
        val refusal = sessionRefusal(bookX)

        val changes = repository(listOf(refusal), mapOf(bookX to libraryRow(bookX, null))).get("account")

        assertEquals(1, changes.refusedForGoodCount)
    }

    @Test
    fun `a delete then an upsert queued for the book counts its final session refusal and a lone delete does not`() = runTest {
        val refusal = sessionRefusal(bookX)
        val delete = bookRow(SyncOutboxEntry.OPERATION_DELETE)
        val upsert = bookRow(SyncOutboxEntry.OPERATION_UPSERT)

        assertEquals(0, repository(listOf(refusal, delete)).get("account").refusedForGoodCount)
        assertEquals(1, repository(listOf(refusal, delete, upsert)).get("account").refusedForGoodCount)
        // An upsert that came before the delete does not bring the book back.
        assertEquals(0, repository(listOf(refusal, upsert, delete)).get("account").refusedForGoodCount)
    }

    @Test
    fun `a queued upsert after the last delete wins over a row that still says deleted`() = runTest {
        val refusal = sessionRefusal(bookX)
        val deletedRow = mapOf(bookX to libraryRow(bookX, "2026-11-18T10:00:00Z"))
        val delete = bookRow(SyncOutboxEntry.OPERATION_DELETE)
        val upsert = bookRow(SyncOutboxEntry.OPERATION_UPSERT)

        assertEquals(1, repository(listOf(refusal, delete, upsert), deletedRow).get("account").refusedForGoodCount, "a re-import on its way")
        assertEquals(1, repository(listOf(refusal, upsert), deletedRow).get("account").refusedForGoodCount, "an upsert and no delete")
        assertEquals(0, repository(listOf(refusal, upsert, delete), deletedRow).get("account").refusedForGoodCount, "the delete is last")
        assertEquals(0, repository(listOf(refusal), deletedRow).get("account").refusedForGoodCount, "no queue rows: the row decides")
    }

    @Test
    fun `a final session refusal of a book with no library row is counted`() = runTest {
        val dropboxId = "0123456789abcdef0123456789abcdef"

        assertEquals(1, repository(listOf(sessionRefusal(dropboxId))).get("account").refusedForGoodCount)
    }

    @Test
    fun `a final link decision refusal follows the same rules as a session refusal`() = runTest {
        val deleted = mapOf(bookX to libraryRow(bookX, "2026-11-18T10:00:00Z"))

        assertEquals(0, repository(listOf(decisionRefusal(bookX)), deleted).get("account").refusedForGoodCount)
        assertEquals(1, repository(listOf(decisionRefusal(bookX)), mapOf(bookX to libraryRow(bookX, null))).get("account").refusedForGoodCount)
        assertEquals(1, repository(listOf(decisionRefusal(bookX))).get("account").refusedForGoodCount, "no library row")
        // One of the pair is still alive: the decision still matters.
        val mixed = deleted + (bookY to libraryRow(bookY, null))
        assertEquals(1, repository(listOf(decisionRefusal(bookX, bookY)), mixed).get("account").refusedForGoodCount)
        assertEquals(0, repository(listOf(decisionRefusal(bookX), bookRow(SyncOutboxEntry.OPERATION_DELETE)).let { it }).get("account").refusedForGoodCount)
        assertEquals(1, repository(listOf(decisionRefusal(bookX), bookRow(SyncOutboxEntry.OPERATION_DELETE), bookRow(SyncOutboxEntry.OPERATION_UPSERT))).get("account").refusedForGoodCount)
    }

    @Test
    fun `a final refusal of a library book itself is counted whatever its row says`() = runTest {
        val book = finalRefusal(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, bookX, "{}")

        assertEquals(1, repository(listOf(book), mapOf(bookX to libraryRow(bookX, "2026-11-18T10:00:00Z"))).get("account").refusedForGoodCount)
    }

    /** An interface whose suspend functions answer from [answer] (name, args), so a test fakes only what a call reads. */
    private inline fun <reified T : Any> stub(crossinline answer: (String, Array<Any?>?) -> Any?): T =
        java.lang.reflect.Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            answer(method.name, args)
        } as T

    @Test
    fun `preserved reading conflicts are unique by book`() {
        val entries = listOf(
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "first"),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "second"),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "third", entityId = "another-book"),
        )

        assertEquals(listOf("book", "another-book"), preservedReadingPositionBookIds(entries))
    }

    @Test
    fun `conflict count is distinct books rather than preserved mutations`() {
        val entries = listOf(
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "first"),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "second"),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "third", entityId = "another-book"),
        )

        assertEquals(2, CloudPendingChanges(conflictsByKind = preservedConflictCounts(entries)).conflictCount)
    }

    @Test
    fun `only reading positions count as conflicts that need a choice`() {
        // The line says "N reading positions need a choice"; other kinds have no choice to make.
        val entries = listOf(
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "position"),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(
                mutationId = "book",
                entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
            ),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(
                mutationId = "session",
                entityType = SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
            ),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(
                mutationId = "decision",
                entityType = SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION,
            ),
        )

        assertEquals(1, CloudPendingChanges(conflictsByKind = preservedConflictCounts(entries)).conflictCount)
    }

    @Test
    fun `preserved conflict titles are listed once per book`() = runTest {
        val entries = listOf(
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "first"),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "second"),
            entry(SyncOutboxEntry.STATE_CONFLICT_PRESERVED).copy(mutationId = "third", entityId = "another-book"),
        )

        assertEquals(
            listOf("Pride and Prejudice", "Emma"),
            preservedReadingPositionBookTitles(entries) { id ->
                mapOf("book" to "Pride and Prejudice", "another-book" to "Emma")[id]
            },
        )
    }

    @Test
    fun `a failed upload is not a change waiting to sync`() {
        val counts = listOf(
            transfer("tts_prepared_audio", "failed"),
            transfer("tts_prepared_audio", "pending"),
            transfer("EBOOK", "failed"),
            transfer("EBOOK", "transferring"),
            transfer("EBOOK", "pending").copy(direction = "download"),
        ).waitingUploadCounts(bookStorageEnabled = true)

        assertEquals(
            mapOf(CloudPendingChangeKind.PREPARED_AUDIO to 1, CloudPendingChangeKind.BOOKS to 1),
            counts,
        )
    }

    @Test
    fun `the card counts failed book uploads only and only with book storage on`() {
        val rows = listOf(
            transfer("tts_prepared_audio", "failed"),
            transfer("EBOOK", "failed"),
            transfer("EBOOK", "pending"),
            transfer("EBOOK", "failed").copy(direction = "download"),
        )
        // A failed prepared-audio upload is retried from its chapter row, not from a book, so the card's "open the book" line leaves it out.
        assertEquals(1, rows.failedUploadCount(bookStorageEnabled = true))
        assertEquals(0, rows.failedUploadCount(bookStorageEnabled = false))
    }

    @Test
    fun `uploads that sync only mode will not send are not waiting`() {
        // QA-BUG-0234: with book storage off the rows are kept but nothing sends them, so Sync now never cleared the count.
        val rows = listOf(transfer("EBOOK", "pending"), transfer("tts_prepared_audio", "transferring"))

        assertEquals(emptyMap(), rows.waitingUploadCounts(bookStorageEnabled = false))
        assertEquals(
            mapOf(CloudPendingChangeKind.BOOKS to 1, CloudPendingChangeKind.PREPARED_AUDIO to 1),
            rows.waitingUploadCounts(bookStorageEnabled = true),
        )
    }

    private fun transfer(mediaType: String, state: String) = CloudFileTransferEntity(
        transferId = "$mediaType-$state",
        serverId = "parrot-cloud",
        direction = "upload",
        libraryBookId = "book",
        cloudBookFileId = null,
        mediaType = mediaType,
        stagingPath = null,
        sizeBytes = 10,
        bytesTransferred = 0,
        contentHash = null,
        contentHashAlgorithm = null,
        uploadId = null,
        storagePath = null,
        tusUploadUrl = null,
        tusExpiresAt = null,
        rightsAttestation = null,
        state = state,
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = if (state == "failed") "file_exists" else null,
        createdAt = "now",
        updatedAt = "now",
    )

    private fun entry(state: String) = SyncOutboxEntry(
        mutationId = "mutation",
        cloudUserId = "account",
        entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
        entityId = "book",
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = "{}",
        baseRevision = null,
        createdAt = "now",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        state = state,
    )
}
