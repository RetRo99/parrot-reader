package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.library.renameLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertDeviceFileRow
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import com.retro99.database.implementation.dao.sync.enqueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A book whose id changes (a profile book becomes an account book) keeps everything it had. */
class LibraryBookRenameTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AppDatabase

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
        database.upsertLibraryBookRow(book(FROM, remoteRevision = 3))
        database.upsertDeviceFileRow(deviceFile(FROM))
        database.syncOutboxQueries.enqueue(upsert(FROM, "old"))
        database.favoriteQueries.insertFavorite(FROM, "2026-09-01")
        driver.execute(null, "INSERT INTO synced_reading(book_uuid, year, progression, reached_at) VALUES ('$FROM', 2026, 0.5, 10)", 0)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `a rename gives the book its new id with its title hash file and data`() {
        val redundant = database.renameLibraryBookRows(FROM, INTO, upsert(INTO, "new"))

        assertTrue(redundant.isEmpty())
        assertNull(database.libraryBookQueries.getLibraryBookById(FROM).executeAsOneOrNull())
        val renamed = assertNotNull(database.libraryBookQueries.getLibraryBookById(INTO).executeAsOneOrNull())
        assertEquals("Book", renamed.title)
        assertEquals("hash-1", renamed.source_content_hash)
        assertEquals("sha-256-v1", renamed.source_content_hash_algorithm)
        assertNull(renamed.remote_revision)
        assertEquals("/files/from.epub", database.deviceFileQueries.getDeviceFilesForBook(INTO).executeAsOne().file_path)
        assertEquals(listOf(INTO), database.favoriteQueries.getAllFavorites().executeAsList())
        assertEquals(
            listOf(INTO),
            database.syncedReadingQueries.selectAll().executeAsList().map { row -> row.book_uuid },
        )
    }

    @Test
    fun `a rename replaces the old upsert with a first push of the new id`() {
        database.renameLibraryBookRows(FROM, INTO, upsert(INTO, "new"))

        val queued = database.syncOutboxQueries.getAllMutations().executeAsList()
        assertEquals(listOf(INTO), queued.map { it.entity_id })
        assertEquals(listOf("new"), queued.map { it.payload })
        assertEquals(listOf<Long?>(null), queued.map { it.base_revision })
    }

    @Test
    fun `a rename onto a book that already exists merges into it and queues nothing new`() {
        database.upsertLibraryBookRow(book(INTO, remoteRevision = 5))

        database.renameLibraryBookRows(FROM, INTO, upsert(INTO, "new"))

        assertNull(database.libraryBookQueries.getLibraryBookById(FROM).executeAsOneOrNull())
        assertEquals(5L, database.libraryBookQueries.getLibraryBookById(INTO).executeAsOne().remote_revision)
        assertEquals(listOf(INTO), database.favoriteQueries.getAllFavorites().executeAsList())
        assertTrue(database.syncOutboxQueries.getAllMutations().executeAsList().isEmpty())
    }

    @Test
    fun `renaming a book to its own id changes nothing`() {
        val redundant = database.renameLibraryBookRows(FROM, FROM, upsert(FROM, "new"))

        assertTrue(redundant.isEmpty())
        assertEquals(3L, database.libraryBookQueries.getLibraryBookById(FROM).executeAsOne().remote_revision)
        assertEquals(listOf("old"), database.syncOutboxQueries.getAllMutations().executeAsList().map { it.payload })
    }

    private fun upsert(id: String, payload: String) = SyncOutboxEntry.new(
        entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
        entityId = id,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = payload,
        baseRevision = null,
    )

    private fun book(id: String, remoteRevision: Long) = LibraryBookEntity(
        libraryBookId = id,
        title = "Book",
        sourceContentHash = "hash-1",
        sourceContentHashAlgorithm = "sha-256-v1",
        addedAt = "2026-09-30T00:00:00Z",
        remoteRevision = remoteRevision,
    )

    private fun deviceFile(bookId: String) = DeviceFileEntity(
        libraryBookId = bookId,
        mediaType = "ebook",
        filePath = "/files/from.epub",
        fileSize = 1,
        contentHash = "hash-1",
        contentHashAlgorithm = "sha-256-v1",
        origin = DeviceFileEntity.ORIGIN_IMPORT,
        addedAt = "2026-09-30T00:00:00Z",
    )

    private companion object {
        const val FROM = "11111111-1111-4111-8111-111111111111"
        const val INTO = "22222222-2222-4222-8222-222222222222"
    }
}
