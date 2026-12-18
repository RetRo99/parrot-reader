package com.retro99.database.implementation

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.BookLengthEntity
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastQuoteEntity
import com.retro99.database.api.copy.CopyJobEntity
import com.retro99.database.implementation.dao.cast.CastSqlDelightDao
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.TtsAutomaticPreparationSkip
import com.retro99.database.api.tts.TtsDeviceVoiceSentenceCompletion
import com.retro99.database.api.tts.TtsPreparationJobDatabase
import com.retro99.database.api.tts.TtsPreparationJobEntity
import com.retro99.database.implementation.dao.books.SyncedReadingSqlDelightDao
import com.retro99.database.implementation.dao.copy.CopyJobsSqlDelightDao
import com.retro99.database.implementation.dao.readwise.ReadwiseSentSqlDelightDao
import com.retro99.database.implementation.dao.tts.PrepareActivitySqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsAutomaticPreparationSqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsDeviceVoiceChapterHistorySqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsPreparationJobSqlDelightDao
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.database.api.links.LinkedCopyWriteEntity
import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.CoverChange
import com.retro99.database.api.pen.PenStrokeEntity
import com.retro99.database.api.recap.SessionRecapEntity
import com.retro99.database.api.saved.SavedItemEntity
import com.retro99.database.api.saved.SavedItemMutation
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.books.BooksDatabaseImpl
import com.retro99.database.implementation.dao.books.BookLengthSqlDelightDao
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.database.implementation.dao.cloudfiles.CloudFilesSqlDelightDao
import com.retro99.database.implementation.dao.favorites.FavoritesSqlDelightDao
import com.retro99.database.implementation.dao.library.deleteBookFromDeviceRows
import com.retro99.database.implementation.dao.library.renameLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import com.retro99.database.implementation.dao.links.LinkedCopyWritesDatabaseImpl
import com.retro99.database.implementation.dao.overrides.BookOverridesSqlDelightDao
import com.retro99.database.implementation.dao.pen.PenStrokesSqlDelightDao
import com.retro99.database.implementation.dao.recap.SessionRecapSqlDelightDao
import com.retro99.database.implementation.dao.saved.SavedItemsSqlDelightDao
import com.retro99.database.implementation.dao.shelves.UserShelvesSqlDelightDao
import com.retro99.database.implementation.dao.statistics.ReadingSessionSqlDelightDao
import com.retro99.database.implementation.dao.statistics.ReadingSessionSqlDelightEntity
import com.retro99.database.api.shelves.ShelfEdit
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * QA-BUG-1109 and QA-BUG-1110: every writer keyed by a library book id follows a rename or merge the way the reading
 * position does. A reader open on the old id writes after the rename: the row lands on the new id (and its outbox mutation
 * names it); with the new book gone too, or the book deleted, the write is dropped; an id that never was a library book
 * (a Dropbox or Audiobookshelf key) is written as asked.
 */
class WritersAfterRenameTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var manager: DatabaseManager
    private lateinit var database: AppDatabase

    /** One writer under test: [write] saves for a book id; [rows] are the book ids its table holds afterwards. */
    private class Writer(val name: String, val rows: String, val outboxType: String? = null, val write: suspend (String) -> Unit)

    private val writers: List<Writer> by lazy {
        val savedItems = SavedItemsSqlDelightDao(manager)
        val pen = PenStrokesSqlDelightDao(manager)
        val sessions = ReadingSessionSqlDelightDao(manager)
        val recaps = SessionRecapSqlDelightDao(manager)
        val books = BooksDatabaseImpl(BooksSqlDelightDao(manager))
        val favorites = FavoritesSqlDelightDao(manager)
        val shelves = UserShelvesSqlDelightDao(manager)
        val overrides = BookOverridesSqlDelightDao(manager)
        val cloudFiles = CloudFilesSqlDelightDao(manager, FakeUserRegistry)
        val linked = LinkedCopyWritesDatabaseImpl(manager)
        val lengths = BookLengthSqlDelightDao(manager)
        val copyJobs = CopyJobsSqlDelightDao(manager)
        val cast = CastSqlDelightDao(manager)
        val readwise = ReadwiseSentSqlDelightDao(manager)
        val ttsJobs = TtsPreparationJobSqlDelightDao(manager)
        val ttsHistory = TtsDeviceVoiceChapterHistorySqlDelightDao(manager)
        val ttsAuto = TtsAutomaticPreparationSqlDelightDao(manager)
        val prepareActivity = PrepareActivitySqlDelightDao(manager)
        val syncedReading = SyncedReadingSqlDelightDao(manager)
        var next = 0
        listOf(
            Writer("cloud file transfer", "SELECT library_book_id FROM cloud_file_transfers") { id ->
                cloudFiles.saveTransfer(
                    CloudFileTransferEntity(
                        transferId = "transfer-${next++}", serverId = "local", direction = "upload", libraryBookId = id,
                        cloudBookFileId = null, mediaType = "application/epub+zip", stagingPath = null, sizeBytes = 1,
                        bytesTransferred = 0, contentHash = null, contentHashAlgorithm = null, uploadId = null,
                        storagePath = null, tusUploadUrl = null, tusExpiresAt = null, rightsAttestation = null,
                        state = "pending", attemptCount = 0, nextAttemptAt = null, lastError = null,
                        createdAt = "2026-11-18", updatedAt = "2026-11-18",
                    ),
                )
            },
            Writer("saved item", "SELECT book_uuid FROM saved_items", SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM) { id ->
                val itemId = "item-${next++}"
                savedItems.upsertWithMutations(
                    listOf(
                        SavedItemMutation(
                            Item(itemId, "library:$id", id),
                            SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, itemId, SyncOutboxEntry.OPERATION_UPSERT, """{"book_uuid":"$id"}"""),
                        ),
                    ),
                )
            },
            Writer("saved item without a mutation", "SELECT book_uuid FROM saved_items") { id ->
                savedItems.upsert(listOf(Item("item-${next++}", "library:$id", id)))
            },
            Writer("pen stroke", "SELECT book_uuid FROM pen_strokes") { id ->
                pen.insert(PenStrokeEntity("stroke-${next++}", id, 1, 0xFFE53935, 0.004, ByteArray(8), 1))
            },
            Writer("reading session", "SELECT book_uuid FROM reading_session") { id ->
                sessions.insertSession(ReadingSessionSqlDelightEntity(0, id, "T", "ebook", 1, 2, 1, null, null, null, null))
            },
            Writer("recap", "SELECT book_uuid FROM session_recap") { id ->
                recaps.insertCapturing(SessionRecapEntity(sessionId = "recap-${next++}", serverId = "local", bookUuid = id, status = "capturing", createdAt = 1, updatedAt = 1))
            },
            Writer("position without a mutation", "SELECT book_uuid FROM position") { id ->
                books.upsertPosition(Position(id))
            },
            Writer("favorite", "SELECT book_uuid FROM favorites") { id -> favorites.insertFavorite(id) },
            Writer("favorite set if", "SELECT book_uuid FROM favorites") { id -> favorites.setFavoriteIf(id, expected = false, favorite = true) },
            Writer("shelf book", "SELECT book_uuid FROM user_shelf_book") { id -> shelves.addBookToShelf(shelves.createShelf("S${next++}"), id) },
            Writer("shelf book by edit", "SELECT book_uuid FROM user_shelf_book") { id ->
                shelves.applyEdits(listOf(ShelfEdit.AddToShelf(shelves.createShelf("S${next++}"), id)))
            },
            Writer("tag", "SELECT book_uuid FROM user_book_tag") { id -> shelves.addTag(id, "t") },
            Writer("tag by edit", "SELECT book_uuid FROM user_book_tag") { id -> shelves.applyEdits(listOf(ShelfEdit.AddTag(id, "t"))) },
            Writer("book override", "SELECT copy_key FROM book_override") { id ->
                overrides.saveOverride(BookOverrideEntity(key = id, title = "Edited"), CoverChange.Keep)
            },
            Writer("linked copy write", "SELECT target_book_uuid FROM linked_copy_writes") { id ->
                linked.replace(LinkedCopyWriteEntity("library:$id", id, null, null, "2026-11-18T10:00:00Z", null, null, null, null, null), "2000-01-01T00:00:00Z")
            },
            Writer("book length", "SELECT book_uuid FROM book_length") { id -> lengths.upsert(BookLengthEntity(id, 1000, 0, null, 1)) },
            Writer("cloud file state", "SELECT library_book_id FROM cloud_book_file_state") { id ->
                cloudFiles.upsertFileState(CloudBookFileEntity(id, "file-${next++}", "application/epub+zip", "", "a.epub", "ready", 1, "h", "sha-256-v1", 1, "2026-11-18"))
            },
            Writer("copy job source", "SELECT replace(source_key, 'library:', '') FROM copy_job") { id -> copyJobs.upsert(copyJob("job-${next++}", "library:$id", null)) },
            Writer("copy job target", "SELECT replace(target_key, 'library:', '') FROM copy_job") { id -> copyJobs.upsert(copyJob("job-${next++}", "dropbox:/x.epub", "library:$id")) },
            Writer("cast characters", "SELECT book_id FROM cast_character") { id -> cast.saveCharacters(id, listOf(castCharacter(1))) },
            Writer("cast chapter", "SELECT book_id FROM cast_quote") { id -> cast.saveChapter(id, "c1.xhtml", listOf(CastQuoteEntity(0, 5, 1, 0.9, "rules")), 1) },
            Writer("cast quote correction", "SELECT book_id FROM cast_quote WHERE source = 'user'") { id ->
                cast.correctQuote(id, "c1.xhtml", CastQuoteEntity(0, 5, 1, 1.0, "user"))
            },
            Writer("cast voice", "SELECT book_id FROM cast_character WHERE voice_id = 'v-set'") { id ->
                cast.upsertCharacter(id, castCharacter(1))
                cast.setVoice(id, 1, "v-set", true)
            },
            Writer("cast character", "SELECT book_id FROM cast_character") { id -> cast.upsertCharacter(id, castCharacter(1)) },
            Writer("readwise sent", "SELECT replace(book_key, 'library:', '') FROM readwise_sent") { id -> readwise.markSent(mapOf("h-${next++}" to "library:$id"), 1) },
            Writer("tts preparation job", "SELECT book_id FROM tts_preparation_jobs") { id ->
                ttsJobs.add(TtsPreparationJobEntity("tj-${next++}", id, null, "c1", null, "v", "1", 100, 100, "neural", 0, "manual", 0, "queued", 0, 1, 1, 1), 10)
            },
            Writer("tts history", "SELECT book_id FROM tts_device_voice_chapter_history") { id ->
                ttsHistory.recordFinishedSentence(TtsDeviceVoiceSentenceCompletion(id, null, "c1", 1, 0, "neural", "v", "1", 100, 100, 5, "fp"))
            },
            Writer("tts auto skip", "SELECT book_id FROM tts_auto_prepare_skips") { id -> ttsAuto.suppress(TtsAutomaticPreparationSkip(id, "", "c1", 1)) },
            Writer("tts auto summary", "SELECT book_id FROM tts_auto_prepare_summary") { id -> ttsAuto.recordSuccessfulChapter(1, "night", id, false) },
            Writer("prepare activity", "SELECT book_id FROM prepare_activity") { id -> prepareActivity.upsert(PrepareActivityEntity("dev", id, "", "c1", 1)) },
            Writer("synced reading", "SELECT book_uuid FROM synced_reading") { id -> syncedReading.record(id, 0.5, 1_700_000_000_000) },
            Writer("recap cloud cursor", "SELECT book_id FROM recap_cloud_cursor") { id -> recaps.setCloudCursor("acct", id, 5) },
            Writer("recap cloud book", "SELECT cloud_book_id FROM session_recap WHERE cloud_book_id IS NOT NULL") { id ->
                val session = "cloud-${next++}"
                recaps.insertCapturing(SessionRecapEntity(sessionId = session, serverId = "local", bookUuid = OTHER, status = "RUNNING", createdAt = 1, updatedAt = 1))
                driver.execute(null, "UPDATE session_recap SET status = 'RUNNING' WHERE session_id = '$session'", 0)
                recaps.bindCloudIdentity(session, id)
            },
        )
    }

    @BeforeTest
    fun setup() {
        LibraryBookRedirects.clear()
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
        manager = DatabaseManager(
            userRegistry = FakeUserRegistry,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) { } }
        database.upsertLibraryBookRow(book(FROM))
    }

    @AfterTest
    fun tearDown() {
        runBlocking { manager.close() }
        LibraryBookRedirects.clear()
    }

    private suspend fun Writer.run(id: String) = manager.withProfile(UserRegistry.DEFAULT_USER_ID) { write(id) }

    private fun renamed() {
        database.renameLibraryBookRows(FROM, INTO, SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, INTO, SyncOutboxEntry.OPERATION_UPSERT, "new"))
    }

    private fun checkAfterRename(name: String) = runBlocking {
        val w = writers.single { it.name == name }
        renamed()
        w.run(FROM)
        assertEquals(setOf(INTO), ids(w.rows), "${w.name}: rows after a write under the old id")
        val naming = database.syncOutboxQueries.getAllMutations().executeAsList().filter { FROM in it.entity_id || FROM in it.payload }
        assertTrue(naming.isEmpty(), "${w.name}: outbox rows naming the old id: ${naming.map { it.entity_type + ":" + it.entity_id }}")
        if (w.outboxType != null) {
            val mine = database.syncOutboxQueries.getAllMutations().executeAsList().filter { it.entity_type == w.outboxType }
            assertTrue(mine.isNotEmpty() && mine.all { INTO in it.payload }, "${w.name}: outbox ${mine.map { it.payload }}")
        }
    }

    private fun checkAfterMergeThenDelete(name: String) = runBlocking {
        val w = writers.single { it.name == name }
        renamed()
        database.libraryBookQueries.deleteLibraryBook(INTO)
        w.run(FROM)
        assertEquals(emptySet(), ids(w.rows), "${w.name}: rows after the new book was deleted")
        val outbox = database.syncOutboxQueries.getAllMutations().executeAsList().filter { it.entity_type != SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK }
        assertTrue(outbox.isEmpty(), "${w.name}: outbox ${outbox.map { it.entity_type + ":" + it.entity_id }}")
    }

    private fun checkNeverLibraryBook(name: String, key: String = KEY) = runBlocking {
        val w = writers.single { it.name == name }
        renamed()
        w.run(key)
        assertEquals(setOf(key), ids(w.rows), "${w.name}: a key that never was a library book")
    }

    private fun checkDeletedBook(name: String) = runBlocking {
        val w = writers.single { it.name == name }
        database.deleteBookFromDeviceRows(FROM)
        w.run(FROM)
        assertEquals(emptySet(), ids(w.rows), "${w.name}: rows after the book was deleted")
        w.run(KEY)
        assertEquals(setOf(KEY), ids(w.rows), "${w.name}: a key that never was a library book")
    }

    @Test fun `QA-BUG-1197 tts job add for a deleted book says the book is gone`() = runBlocking {
        database.deleteBookFromDeviceRows(FROM)
        val job = TtsPreparationJobEntity("tj-gone", FROM, null, "c1", null, "v", "1", 100, 100, "neural", 0, "manual", 0, "queued", 0, 1, 1, 1)
        val added = manager.withProfile(UserRegistry.DEFAULT_USER_ID) { TtsPreparationJobSqlDelightDao(manager).add(job, 10) }
        assertEquals(TtsPreparationJobDatabase.ADD_BOOK_GONE, added)
    }

    @Test fun `cast characters after a rename lands on the new id`() = checkAfterRename("cast characters")
    @Test fun `cast characters after rename then delete is dropped`() = checkAfterMergeThenDelete("cast characters")
    @Test fun `cast characters for a dropbox key is unchanged`() = checkNeverLibraryBook("cast characters")
    @Test fun `cast chapter after a rename lands on the new id`() = checkAfterRename("cast chapter")
    @Test fun `cast chapter after rename then delete is dropped`() = checkAfterMergeThenDelete("cast chapter")
    @Test fun `cast chapter for a dropbox key is unchanged`() = checkNeverLibraryBook("cast chapter")
    @Test fun `cast quote correction after a rename lands on the new id`() = checkAfterRename("cast quote correction")
    @Test fun `cast quote correction after rename then delete is dropped`() = checkAfterMergeThenDelete("cast quote correction")
    @Test fun `cast quote correction for a dropbox key is unchanged`() = checkNeverLibraryBook("cast quote correction")
    @Test fun `cast voice after a rename lands on the new id`() = checkAfterRename("cast voice")
    @Test fun `cast voice after rename then delete is dropped`() = checkAfterMergeThenDelete("cast voice")
    @Test fun `cast voice for a dropbox key is unchanged`() = checkNeverLibraryBook("cast voice")
    @Test fun `cast character after a rename lands on the new id`() = checkAfterRename("cast character")
    @Test fun `cast character after rename then delete is dropped`() = checkAfterMergeThenDelete("cast character")
    @Test fun `cast character for a dropbox key is unchanged`() = checkNeverLibraryBook("cast character")

    // QA-BUG-1197 note: the clears of the cast follow the same rule as its writes.
    private fun castRows() = ids("SELECT book_id FROM cast_character")

    @Test fun `cast clearBook after a rename clears the new id`() = runBlocking {
        val cast = CastSqlDelightDao(manager)
        renamed()
        manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            cast.saveCharacters(INTO, listOf(castCharacter(1)))
            cast.clearBook(FROM)
        }
        assertEquals(emptySet(), castRows())
    }
    @Test fun `cast clearBook for a key that never was a library book clears that key`() = runBlocking {
        val cast = CastSqlDelightDao(manager)
        manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            cast.saveCharacters(KEY, listOf(castCharacter(1)))
            cast.saveCharacters(INTO, listOf(castCharacter(1)))
            cast.clearBook(KEY)
        }
        assertEquals(setOf(INTO), castRows())
    }
    @Test fun `cast clearBook for a deleted book clears the leftover rows under its id`() = runBlocking {
        val cast = CastSqlDelightDao(manager)
        manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            cast.saveCharacters(FROM, listOf(castCharacter(1)))
            database.deleteBookFromDeviceRows(FROM)
            driver.execute(null, "INSERT INTO cast_character (book_id, character_id, name, aliases, gender, voice_locked) VALUES ('$FROM', 1, 'N', '', 'Unknown', 0)", 0)
            cast.clearBook(FROM)
        }
        assertEquals(emptySet(), castRows())
    }
    @Test fun `cast clearAllData clears every book`() = runBlocking {
        val cast = CastSqlDelightDao(manager)
        manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            cast.saveCharacters(KEY, listOf(castCharacter(1)))
            cast.saveCharacters(FROM, listOf(castCharacter(1)))
            cast.clearAllData()
        }
        assertEquals(emptySet(), castRows())
    }
    @Test fun `copy job upsert for a deleted book is saved so the job can end`() = runBlocking {
        val jobs = CopyJobsSqlDelightDao(manager)
        manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            jobs.upsert(copyJob("j1", "library:$FROM", null).copy(state = "Running"))
            database.deleteBookFromDeviceRows(FROM)
            jobs.upsert(copyJob("j1", "library:$FROM", null).copy(state = "Failed"))
        }
        assertEquals(setOf("Failed"), ids("SELECT state FROM copy_job"))
    }
    @Test fun `copy job upsert after rename then delete is saved so the job can end`() = runBlocking {
        val jobs = CopyJobsSqlDelightDao(manager)
        manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            jobs.upsert(copyJob("j1", "dropbox:/x.epub", "library:$FROM").copy(state = "Running"))
            renamed()
            database.libraryBookQueries.deleteLibraryBook(INTO)
            jobs.upsert(copyJob("j1", "dropbox:/x.epub", "library:$FROM").copy(state = "Done"))
        }
        assertEquals(setOf("Done"), ids("SELECT state FROM copy_job"))
    }
    @Test fun `copy job source after a rename lands on the new id`() = checkAfterRename("copy job source")
    @Test fun `copy job source for a dropbox key is unchanged`() = checkNeverLibraryBook("copy job source")
    @Test fun `copy job target after a rename lands on the new id`() = checkAfterRename("copy job target")
    @Test fun `copy job target for a dropbox key is unchanged`() = checkNeverLibraryBook("copy job target")
    @Test fun `readwise sent after a rename lands on the new id`() = checkAfterRename("readwise sent")
    @Test fun `readwise sent after rename then delete is dropped`() = checkAfterMergeThenDelete("readwise sent")
    @Test fun `readwise sent for a dropbox key is unchanged`() = checkNeverLibraryBook("readwise sent")
    @Test fun `tts preparation job after a rename lands on the new id`() = checkAfterRename("tts preparation job")
    @Test fun `tts preparation job after rename then delete is dropped`() = checkAfterMergeThenDelete("tts preparation job")
    @Test fun `tts preparation job for a dropbox key is unchanged`() = checkNeverLibraryBook("tts preparation job")
    @Test fun `tts history after a rename lands on the new id`() = checkAfterRename("tts history")
    @Test fun `tts history after rename then delete is dropped`() = checkAfterMergeThenDelete("tts history")
    @Test fun `tts history for a dropbox key is unchanged`() = checkNeverLibraryBook("tts history")
    @Test fun `tts auto skip after a rename lands on the new id`() = checkAfterRename("tts auto skip")
    @Test fun `tts auto skip after rename then delete is dropped`() = checkAfterMergeThenDelete("tts auto skip")
    @Test fun `tts auto skip for a dropbox key is unchanged`() = checkNeverLibraryBook("tts auto skip")
    @Test fun `tts auto summary after a rename lands on the new id`() = checkAfterRename("tts auto summary")
    @Test fun `tts auto summary after rename then delete is dropped`() = checkAfterMergeThenDelete("tts auto summary")
    @Test fun `tts auto summary for a dropbox key is unchanged`() = checkNeverLibraryBook("tts auto summary")
    @Test fun `prepare activity after a rename lands on the new id`() = checkAfterRename("prepare activity")
    @Test fun `prepare activity after rename then delete is dropped`() = checkAfterMergeThenDelete("prepare activity")
    @Test fun `prepare activity for a dropbox key is unchanged`() = checkNeverLibraryBook("prepare activity")
    @Test fun `synced reading after a rename lands on the new id`() = checkAfterRename("synced reading")
    @Test fun `synced reading after rename then delete is dropped`() = checkAfterMergeThenDelete("synced reading")
    @Test fun `synced reading for a dropbox key is unchanged`() = checkNeverLibraryBook("synced reading")
    @Test fun `recap cloud cursor after a rename lands on the new id`() = checkAfterRename("recap cloud cursor")
    @Test fun `recap cloud cursor after rename then delete is dropped`() = checkAfterMergeThenDelete("recap cloud cursor")
    @Test fun `recap cloud cursor for a dropbox key is unchanged`() = checkNeverLibraryBook("recap cloud cursor")
    @Test fun `recap cloud book after a rename lands on the new id`() = checkAfterRename("recap cloud book")
    @Test fun `recap cloud book after rename then delete is dropped`() = checkAfterMergeThenDelete("recap cloud book")
    @Test fun `recap cloud book for a dropbox key is unchanged`() = checkNeverLibraryBook("recap cloud book")
    @Test fun `cloud file transfer after a rename lands on the new id`() = checkAfterRename("cloud file transfer")
    @Test fun `cloud file transfer after rename then delete is dropped`() = checkAfterMergeThenDelete("cloud file transfer")
    @Test fun `cloud file transfer for an unknown book is unchanged`() = checkNeverLibraryBook("cloud file transfer")
    @Test fun `saved item after a rename lands on the new id`() = checkAfterRename("saved item")
    @Test fun `saved item after rename then delete is dropped`() = checkAfterMergeThenDelete("saved item")
    @Test fun `saved item for a dropbox key is unchanged`() = checkNeverLibraryBook("saved item")
    @Test fun `saved item for a deleted book is dropped`() = checkDeletedBook("saved item")
    @Test fun `saved item without a mutation after a rename lands on the new id`() = checkAfterRename("saved item without a mutation")
    @Test fun `saved item without a mutation after rename then delete is dropped`() = checkAfterMergeThenDelete("saved item without a mutation")
    @Test fun `saved item without a mutation for a dropbox key is unchanged`() = checkNeverLibraryBook("saved item without a mutation")
    @Test fun `pen stroke after a rename lands on the new id`() = checkAfterRename("pen stroke")
    @Test fun `pen stroke after rename then delete is dropped`() = checkAfterMergeThenDelete("pen stroke")
    @Test fun `pen stroke for a dropbox key is unchanged`() = checkNeverLibraryBook("pen stroke")
    @Test fun `reading session after a rename lands on the new id`() = checkAfterRename("reading session")
    @Test fun `reading session after rename then delete is dropped`() = checkAfterMergeThenDelete("reading session")
    @Test fun `reading session for a dropbox key is unchanged`() = checkNeverLibraryBook("reading session")
    @Test fun `recap after a rename lands on the new id`() = checkAfterRename("recap")
    @Test fun `recap after rename then delete is dropped`() = checkAfterMergeThenDelete("recap")
    @Test fun `recap for a dropbox key is unchanged`() = checkNeverLibraryBook("recap")
    @Test fun `position without a mutation after a rename lands on the new id`() = checkAfterRename("position without a mutation")
    @Test fun `position without a mutation after rename then delete is dropped`() = checkAfterMergeThenDelete("position without a mutation")
    @Test fun `position without a mutation for a dropbox key is unchanged`() = checkNeverLibraryBook("position without a mutation")
    @Test fun `position without a mutation for a deleted book is dropped`() = checkDeletedBook("position without a mutation")
    @Test fun `favorite after a rename lands on the new id`() = checkAfterRename("favorite")
    @Test fun `favorite after rename then delete is dropped`() = checkAfterMergeThenDelete("favorite")
    @Test fun `favorite for a dropbox key is unchanged`() = checkNeverLibraryBook("favorite")
    @Test fun `favorite set if after a rename lands on the new id`() = checkAfterRename("favorite set if")
    @Test fun `favorite set if after rename then delete is dropped`() = checkAfterMergeThenDelete("favorite set if")
    @Test fun `favorite set if for a dropbox key is unchanged`() = checkNeverLibraryBook("favorite set if")
    @Test fun `shelf book after a rename lands on the new id`() = checkAfterRename("shelf book")
    @Test fun `shelf book after rename then delete is dropped`() = checkAfterMergeThenDelete("shelf book")
    @Test fun `shelf book for a dropbox key is unchanged`() = checkNeverLibraryBook("shelf book")
    @Test fun `shelf book by edit after a rename lands on the new id`() = checkAfterRename("shelf book by edit")
    @Test fun `shelf book by edit after rename then delete is dropped`() = checkAfterMergeThenDelete("shelf book by edit")
    @Test fun `shelf book by edit for a dropbox key is unchanged`() = checkNeverLibraryBook("shelf book by edit")
    @Test fun `tag after a rename lands on the new id`() = checkAfterRename("tag")
    @Test fun `tag after rename then delete is dropped`() = checkAfterMergeThenDelete("tag")
    @Test fun `tag for a dropbox key is unchanged`() = checkNeverLibraryBook("tag")
    @Test fun `tag by edit after a rename lands on the new id`() = checkAfterRename("tag by edit")
    @Test fun `tag by edit after rename then delete is dropped`() = checkAfterMergeThenDelete("tag by edit")
    @Test fun `tag by edit for a dropbox key is unchanged`() = checkNeverLibraryBook("tag by edit")
    @Test fun `book override after a rename lands on the new id`() = checkAfterRename("book override")
    @Test fun `book override after rename then delete is dropped`() = checkAfterMergeThenDelete("book override")
    @Test fun `book override for a dropbox key is unchanged`() = checkNeverLibraryBook("book override")
    @Test fun `linked copy write after a rename lands on the new id`() = checkAfterRename("linked copy write")
    @Test fun `linked copy write after rename then delete is dropped`() = checkAfterMergeThenDelete("linked copy write")
    @Test fun `linked copy write for a server key is unchanged`() = checkNeverLibraryBook("linked copy write")
    @Test fun `book length after a rename lands on the new id`() = checkAfterRename("book length")
    @Test fun `book length after rename then delete is dropped`() = checkAfterMergeThenDelete("book length")
    @Test fun `book length for a dropbox key is unchanged`() = checkNeverLibraryBook("book length")
    @Test fun `cloud file state after a rename lands on the new id`() = checkAfterRename("cloud file state")
    @Test fun `cloud file state after rename then delete is dropped`() = checkAfterMergeThenDelete("cloud file state")
    @Test fun `cloud file state for an unknown book is unchanged`() = checkNeverLibraryBook("cloud file state")

    @Test
    fun `every writer leaves an audiobookshelf style key unchanged after a rename`() {
        // The key shape of a server book: "<server>:<item id>", never a library book id.
        val failures = writers.mapNotNull { w ->
            runCatching { checkNeverLibraryBook(w.name, ABS_KEY) }.exceptionOrNull()?.message
        }
        assertTrue(failures.isEmpty(), failures.joinToString("; "))
    }

    @Test
    fun `a rolled back upsert keeps the book deleted`() {
        database.deleteBookFromDeviceRows(FROM)
        assertTrue(LibraryBookRedirects.wasDeleted(FROM))

        runCatching { database.transaction { database.upsertLibraryBookRow(book(FROM)); error("roll back") } }

        assertTrue(LibraryBookRedirects.wasDeleted(FROM), "the id was forgotten by an upsert that rolled back")
        database.upsertLibraryBookRow(book(FROM))
        assertFalse(LibraryBookRedirects.wasDeleted(FROM))
    }

    @Test
    fun `a tombstone upsert after recordDeleted keeps the id deleted`() {
        database.deleteBookFromDeviceRows(FROM)
        database.upsertLibraryBookRow(book(FROM).copy(deletedAt = "2026-11-18T10:00:00Z"))
        assertTrue(LibraryBookRedirects.wasDeleted(FROM), "a pulled tombstone made the deleted book look live")
    }

    @Test
    fun `a write for a book whose row is a tombstone is dropped`() = runBlocking {
        database.upsertLibraryBookRow(book(FROM).copy(deletedAt = "2026-11-18T10:00:00Z"))
        val w = writers.single { it.name == "favorite" }
        w.run(FROM)
        assertEquals(emptySet(), ids(w.rows), "rows written for a book the library deleted")
    }

    @Test
    fun `a write under a renamed id whose new row is a tombstone is dropped`() = runBlocking {
        renamed()
        database.upsertLibraryBookRow(book(INTO).copy(deletedAt = "2026-11-18T10:00:00Z"))
        val w = writers.single { it.name == "favorite" }
        w.run(FROM)
        assertEquals(emptySet(), ids(w.rows), "rows written for a renamed book the library then deleted")
    }

    private val tombstone = "2026-11-18T10:00:00Z"
    // A copy job for a deleted book is saved on purpose, so the job can end (the copy job tests above).

    /** QA-BUG-1148: a tombstone pulled for a book this device never deleted: every writer drops its write, not just favorites. */
    @Test
    fun `every writer drops a write for a book whose row is a pulled tombstone`() = runBlocking {
        database.upsertLibraryBookRow(book(FROM).copy(deletedAt = tombstone))
        val failures = writers.filterNot { it.name.startsWith("copy job") }.mapNotNull { w ->
            w.run(FROM)
            ids(w.rows).takeIf { it.isNotEmpty() }?.let { "${w.name}: $it" }
        }
        assertTrue(failures.isEmpty(), "rows written for a tombstoned book: $failures")
    }

    /** QA-BUG-1148: the surviving book of a merge was then tombstoned: a write under the old id is dropped by every writer. */
    @Test
    fun `every writer drops a write under an old id whose merge survivor is a tombstone`() = runBlocking {
        renamed()
        database.upsertLibraryBookRow(book(INTO).copy(deletedAt = tombstone))
        val failures = writers.filterNot { it.name.startsWith("copy job") }.mapNotNull { w ->
            w.run(FROM)
            ids(w.rows).takeIf { it.isNotEmpty() }?.let { "${w.name}: $it" }
        }
        assertTrue(failures.isEmpty(), "rows written for a merge survivor the library deleted: $failures")
    }

    @Test
    fun `a live re-import after a deletion accepts writes again`() = runBlocking {
        database.deleteBookFromDeviceRows(FROM)
        database.upsertLibraryBookRow(book(FROM))
        assertFalse(LibraryBookRedirects.wasDeleted(FROM))
        val w = writers.single { it.name == "favorite" }
        w.run(FROM)
        assertEquals(setOf(FROM), ids(w.rows))
    }

    @Test
    fun `shelf reorder after a rename orders the book under the new id`() = runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
        val shelves = UserShelvesSqlDelightDao(manager)
        val shelf = shelves.createShelf("S")
        shelves.addBookToShelf(shelf, FROM)
        shelves.addBookToShelf(shelf, KEY)
        shelves.addBookToShelf(shelf, OTHER)
        renamed()

        shelves.reorderShelfBooks(shelf, listOf(KEY, FROM, OTHER))

        assertEquals(listOf(KEY, INTO, OTHER), ids("SELECT book_uuid FROM user_shelf_book ORDER BY position").toList())
    } }

    private fun castCharacter(id: Long) = CastCharacterEntity(id, "N", setOf("n"), "Unknown", null, null, false)

    private fun copyJob(id: String, sourceKey: String, targetKey: String?) = CopyJobEntity(
        jobId = id, sourceKey = sourceKey, sourceServerId = "s", sourceFilePath = "/a", mediaType = "epub", title = "T", sizeBytes = 1,
        localProfileId = "p", state = "pending", failure = null, stagingPath = null, downloadedBytes = null, targetKey = targetKey,
        targetMediaType = null, transferId = null, createdAt = "2026-11-19", updatedAt = "2026-11-19",
    )

    private fun ids(sql: String): Set<String> = driver.executeQuery(
        null, sql,
        { cursor ->
            val out = linkedSetOf<String>()
            while (cursor.next().value) out += cursor.getString(0)!!
            QueryResult.Value(out)
        },
        0,
    ).value

    private fun book(id: String) = LibraryBookEntity(
        libraryBookId = id,
        title = "Book",
        sourceContentHash = "hash-1",
        sourceContentHashAlgorithm = "sha-256-v1",
        addedAt = "2026-09-30T00:00:00Z",
        remoteRevision = 3,
    )

    private data class Item(
        override val id: String,
        override val bookKey: String,
        override val bookUuid: String,
        override val bookTitle: String? = null,
        override val bookAuthor: String? = null,
        override val type: String = "bookmark",
        override val href: String = "c1",
        override val mediaType: String? = null,
        override val progression: Double? = null,
        override val totalProgression: Double? = null,
        override val position: Int? = null,
        override val chapterTitle: String? = null,
        override val textBefore: String? = null,
        override val textQuote: String? = null,
        override val textAfter: String? = null,
        override val color: String? = null,
        override val note: String? = null,
        override val audioHref: String? = null,
        override val audioMs: Long? = null,
        override val snippetPending: Boolean = false,
        override val createdAt: String = "2026-09-01",
        override val updatedAt: String = "2026-09-01",
        override val deletedAt: String? = null,
        override val remoteRevision: Long? = null,
    ) : SavedItemEntity

    private data class Position(
        override val bookUuid: String,
        override val progression: Double? = 0.5,
        override val updatedAt: String? = "2026-11-18T10:00:00Z",
        override val libraryBookId: String? = bookUuid,
        override val localGeneration: Long = 1L,
        override val remoteRevision: Long? = null,
        override val timestamp: Long? = 100L,
        override val createdAt: String? = null,
        override val locatorHref: String? = "chapter-1",
        override val locatorType: String? = "epub",
        override val locatorTitle: String? = "Chapter 1",
        override val locatorTarget: Int? = 10,
        override val audioTimestampMs: Long? = null,
        override val chapterIndex: Int? = 1,
        override val totalChapters: Int? = 10,
        override val totalDurationMs: Long? = null,
        override val totalProgression: Double? = progression,
        override val position: Int? = 10,
        override val sourceDeviceId: String? = null,
        override val deviceName: String? = null,
        override val bookTimeMs: Long? = null,
    ) : PositionEntity

    private object FakeUserRegistry : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Not used")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String? = null
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = false
        override fun isProfileActive(): Boolean = false
    }

    private companion object {
        const val FROM = "11111111-1111-4111-8111-111111111111"
        const val INTO = "22222222-2222-4222-8222-222222222222"
        const val OTHER = "33333333-3333-4333-8333-333333333333"
        const val KEY = "dropbox:/Books/abs-key.epub"
        const val ABS_KEY = "audiobookshelf:44444444-4444-4444-8444-444444444444:li_abc123"
    }
}
