package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryAudioTrackEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.library.attachAudiobookRows
import com.retro99.database.implementation.dao.library.deleteBookFromDeviceRows
import com.retro99.database.implementation.dao.library.deleteDeviceFileRows
import com.retro99.database.implementation.dao.library.insertImportedAudiobookRows
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertDeviceFileRow
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A library audiobook's tracks (55.sqm, docs/library-audiobooks-plan.md §2). */
class LibraryAudioTracksTest {

    // The migration file's number: the version before it. A renumber changes only this and the file name.
    private val tracksMigration = 55L

    private val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)

    @AfterTest
    fun close() = driver.close()

    @Test
    fun `the migration adds an empty track table to an existing library`() {
        // Given a database just before the migration, with a library EPUB
        executeScript(readResource("v28_schema.sql"))
        AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = tracksMigration)
        executeScript(
            "INSERT INTO device_files(library_book_id, media_type, file_path, file_size, added_at) " +
                "VALUES ('b1', 'ebook', 'library/b1_ebook.epub', 10, 't')",
        )

        // When
        AppDatabase.Schema.migrate(driver, oldVersion = tracksMigration, AppDatabase.Schema.version)

        // Then
        val database = AppDatabase(driver)
        assertSchemaIsLatest(driver)
        assertTrue(database.libraryAudioTrackQueries.getTracksForBook("b1").executeAsList().isEmpty())
        assertEquals("library/b1_ebook.epub", database.deviceFileQueries.getDeviceFile("b1", "ebook").executeAsOne().file_path)
        database.libraryAudioTrackQueries.insertTrack("b1", 0, "0001.mp3", 5, "h1", null)
        assertEquals("0001.mp3", database.libraryAudioTrackQueries.getTracksForBook("b1").executeAsOne().file_name)
    }

    @Test
    fun `a new audiobook book writes its book, device file, tracks in play order and outbox together`() {
        // Given
        val database = newDatabase()

        // When
        database.insertImportedAudiobookRows(book("b1"), audiobookFile("b1"), tracks("b1", 3), outbox("b1"))

        // Then
        val stored = database.libraryAudioTrackQueries.getTracksForBook("b1").executeAsList()
        assertEquals(listOf("0001.mp3", "0002.mp3", "0003.mp3"), stored.map { it.file_name })
        assertEquals(listOf(0L, 1L, 2L), stored.map { it.track_index })
        assertNull(stored.first().duration_ms)
        val file = database.deviceFileQueries.getDeviceFile("b1", "audiobook").executeAsOne()
        assertNull(file.kind, "an audiobook has no book kind")
        assertEquals(1, database.syncOutboxQueries.getAllMutations().executeAsList().size)
    }

    @Test
    fun `a duration is stored per track`() {
        // Given
        val database = newDatabase()
        database.insertImportedAudiobookRows(book("b1"), audiobookFile("b1"), tracks("b1", 2), outbox("b1"))

        // When
        database.libraryAudioTrackQueries.setTrackDuration(duration_ms = 61_000, library_book_id = "b1", track_index = 1)

        // Then
        assertEquals(listOf(null, 61_000L), database.libraryAudioTrackQueries.getTracksForBook("b1").executeAsList().map { it.duration_ms })
    }

    @Test
    fun `adding an audiobook to an EPUB book keeps the EPUB and replaces older tracks`() {
        // Given an EPUB book that once had a two-track audiobook
        val database = newDatabase()
        database.upsertLibraryBookRow(book("b1"))
        database.upsertDeviceFileRow(epubFile("b1"))
        database.attachAudiobookRows(audiobookFile("b1"), tracks("b1", 2))

        // When
        database.attachAudiobookRows(audiobookFile("b1"), tracks("b1", 1))

        // Then
        assertEquals(1, database.libraryAudioTrackQueries.getTracksForBook("b1").executeAsList().size)
        assertEquals(
            setOf("ebook", "audiobook"),
            database.deviceFileQueries.getDeviceFilesForBook("b1").executeAsList().map { it.media_type }.toSet(),
        )
    }

    @Test
    fun `removing only the audiobook copy deletes its tracks and keeps the EPUB`() {
        // Given
        val database = newDatabase()
        database.upsertLibraryBookRow(book("b1"))
        database.upsertDeviceFileRow(epubFile("b1"))
        database.attachAudiobookRows(audiobookFile("b1"), tracks("b1", 2))

        // When
        database.deleteDeviceFileRows("b1", "audiobook")

        // Then
        assertTrue(database.libraryAudioTrackQueries.getTracksForBook("b1").executeAsList().isEmpty())
        assertEquals(listOf("ebook"), database.deviceFileQueries.getDeviceFilesForBook("b1").executeAsList().map { it.media_type })
    }

    @Test
    fun `removing only the EPUB copy keeps the tracks`() {
        // Given
        val database = newDatabase()
        database.upsertLibraryBookRow(book("b1"))
        database.upsertDeviceFileRow(epubFile("b1"))
        database.attachAudiobookRows(audiobookFile("b1"), tracks("b1", 2))

        // When
        database.deleteDeviceFileRows("b1", "ebook")

        // Then
        assertEquals(2, database.libraryAudioTrackQueries.getTracksForBook("b1").executeAsList().size)
    }

    @Test
    fun `deleting the book from the device deletes its tracks`() {
        // Given
        val database = newDatabase()
        database.insertImportedAudiobookRows(book("b1"), audiobookFile("b1"), tracks("b1", 2), outbox("b1"))

        // When
        database.deleteBookFromDeviceRows("b1")

        // Then
        assertTrue(database.libraryAudioTrackQueries.getTracksForBook("b1").executeAsList().isEmpty())
    }

    @Test
    fun `a merge moves the tracks with the audiobook, or drops them when the survivor has one`() {
        // Given: a has an audiobook, b has none; c and d both have one
        val database = newDatabase()
        listOf("a", "b", "c", "d").forEach { id -> database.upsertLibraryBookRow(book(id)) }
        database.attachAudiobookRows(audiobookFile("a"), tracks("a", 2))
        database.attachAudiobookRows(audiobookFile("c"), tracks("c", 3))
        database.attachAudiobookRows(audiobookFile("d"), tracks("d", 1))

        // When
        database.mergeLibraryBookRows(fromId = "a", intoId = "b")
        val redundant = database.mergeLibraryBookRows(fromId = "c", intoId = "d")

        // Then
        assertEquals(2, database.libraryAudioTrackQueries.getTracksForBook("b").executeAsList().size)
        assertTrue(database.libraryAudioTrackQueries.getTracksForBook("a").executeAsList().isEmpty())
        assertEquals(1, database.libraryAudioTrackQueries.getTracksForBook("d").executeAsList().size)
        assertTrue(database.libraryAudioTrackQueries.getTracksForBook("c").executeAsList().isEmpty())
        assertEquals(listOf("/library/c_audiobook"), redundant)
    }

    private fun newDatabase(): AppDatabase {
        AppDatabase.Schema.create(driver)
        return AppDatabase(driver)
    }

    private fun book(id: String) = LibraryBookEntity(libraryBookId = id, title = "Book $id", addedAt = "t")

    private fun epubFile(id: String) = DeviceFileEntity(id, "ebook", "/library/${id}_ebook.epub", 10, "e-$id", "sha256", "import", "t", "epub")

    private fun audiobookFile(id: String) = DeviceFileEntity(id, "audiobook", "/library/${id}_audiobook", 30, "a-$id", "sha256", "import", "t")

    private fun tracks(id: String, count: Int) = (0 until count).map { index ->
        LibraryAudioTrackEntity(
            libraryBookId = id,
            trackIndex = index,
            fileName = "${(index + 1).toString().padStart(4, '0')}.mp3",
            sizeBytes = 10,
            contentHash = "t$index",
            durationMs = null,
        )
    }

    private fun outbox(id: String) = SyncOutboxEntry.new(
        entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
        entityId = id,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = "{}",
    )

    private fun readResource(name: String): String {
        val stream = javaClass.classLoader.getResourceAsStream(name)
        assertTrue(stream != null, "missing test resource $name")
        return stream.bufferedReader().use { reader -> reader.readText() }
    }

    private fun executeScript(script: String) {
        script.split(';')
            .map { statement -> statement.trim() }
            .filter { statement -> statement.isNotEmpty() && !statement.startsWith("CREATE TABLE sqlite_sequence") }
            .forEach { statement -> driver.execute(null, statement, 0) }
    }
}
