package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.KeptServerBook
import com.retro99.database.api.library.LibraryAudioTrackEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.links.BookLinkEntity
import com.retro99.database.api.links.BookLinkWrite
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.library.keepServerBookRows
import com.retro99.database.implementation.dao.links.readBookLink
import com.retro99.database.implementation.dao.links.writeBookLinks
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0187: a removed server's downloaded book kept as a library book, on the real schema. */
class KeepServerBookTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AppDatabase

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `an audiobook becomes a library book with its folder and tracks`() {
        // When
        database.keepServerBookRows(kept(UUID, "audiobookshelf:$UUID", audiobook = true))

        // Then
        assertEquals("The Story of Pocahontas", database.libraryBookQueries.getLibraryBookById(UUID).executeAsOne().title)
        val file = database.deviceFileQueries.getDeviceFile(UUID, "audiobook").executeAsOne()
        assertEquals(DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD, file.origin)
        assertEquals("/library/${UUID}_audiobook", file.file_path)
        assertEquals(listOf("01", "02", "03"), database.libraryAudioTrackQueries.getTracksForBook(UUID).executeAsList().map { it.file_name })
        assertEquals(1, outboxUpserts(UUID))
    }

    @Test
    fun `the place highlights stats and overrides stay with a book whose uuid is kept`() {
        // Given
        position(UUID, progression = 0.18)
        driver.execute(null, "INSERT INTO remote_position(book_uuid, progression) VALUES ('$UUID', 0.5)", 0)
        savedItem("h1", bookKey = "storyteller:$UUID", bookUuid = UUID)
        session(UUID)
        driver.execute(null, "INSERT INTO favorites(book_uuid, added_at) VALUES ('$UUID', '2026-11-01')", 0)
        driver.execute(null, "INSERT INTO book_override(copy_key, title, updated_at) VALUES ('storyteller:$UUID', 'My title', 1)", 0)

        // When
        database.keepServerBookRows(kept(UUID, "storyteller:$UUID"))

        // Then
        val place = database.positionQueries.getPositionByBookUuid(UUID).executeAsOne()
        assertEquals(0.18, place.total_progression)
        assertEquals(UUID, place.library_book_id)
        assertNull(database.positionQueries.getRemotePositionByBookUuid(UUID).executeAsOneOrNull())
        assertEquals("library:$UUID" to UUID, savedItemKey("h1"))
        assertEquals(1L, count("SELECT count(*) FROM reading_session WHERE book_uuid = '$UUID'"))
        assertEquals(1L, count("SELECT count(*) FROM favorites WHERE book_uuid = '$UUID'"))
        assertEquals(1L, count("SELECT count(*) FROM book_override WHERE copy_key = 'library:$UUID'"))
    }

    @Test
    fun `a server id that is no uuid moves its reading data to the library id`() {
        // Given
        position(LEGACY, progression = 0.4)
        savedItem("h2", bookKey = "audiobookshelf:$LEGACY", bookUuid = LEGACY)
        session(LEGACY)
        driver.execute(null, "INSERT INTO favorites(book_uuid, added_at) VALUES ('$LEGACY', '2026-11-01')", 0)

        // When
        database.keepServerBookRows(kept(LEGACY, "audiobookshelf:$LEGACY", libraryId = UUID))

        // Then
        assertEquals(0.4, database.positionQueries.getPositionByBookUuid(UUID).executeAsOne().total_progression)
        assertNull(database.positionQueries.getPositionByBookUuid(LEGACY).executeAsOneOrNull())
        assertEquals("library:$UUID" to UUID, savedItemKey("h2"))
        assertEquals(1L, count("SELECT count(*) FROM reading_session WHERE book_uuid = '$UUID'"))
        assertEquals(1L, count("SELECT count(*) FROM favorites WHERE book_uuid = '$UUID'"))
    }

    @Test
    fun `keeping the same book again changes nothing`() {
        // Given
        position(UUID, progression = 0.18)
        database.keepServerBookRows(kept(UUID, "audiobookshelf:$UUID", audiobook = true))

        // When
        database.keepServerBookRows(kept(UUID, "audiobookshelf:$UUID", audiobook = true))

        // Then
        assertEquals(1L, count("SELECT count(*) FROM library_books"))
        assertEquals(1L, count("SELECT count(*) FROM device_files"))
        assertEquals(3L, count("SELECT count(*) FROM library_audio_tracks"))
        assertEquals(1, outboxUpserts(UUID))
        assertEquals(listOf("audiobookshelf:$UUID", "library:$UUID"), liveLinks().single())
        assertEquals(0.18, database.positionQueries.getPositionByBookUuid(UUID).executeAsOne().total_progression)
    }

    @Test
    fun `the server copy is linked to the library book so a re-added server shows it once`() {
        // When
        database.keepServerBookRows(kept(UUID, "storyteller:$UUID"))

        // Then
        assertEquals(listOf(listOf("library:$UUID", "storyteller:$UUID")), liveLinks())
        assertEquals(1L, count("SELECT count(*) FROM sync_outbox WHERE entity_type = '${SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK}'"))
    }

    @Test
    fun `a server copy already linked to another server copy takes the library book into that link`() {
        // Given
        database.writeBookLinks(BookLinkWrite(links = listOf(link("L1", "storyteller:$UUID", "audiobookshelf:other"))))

        // When
        database.keepServerBookRows(kept(UUID, "storyteller:$UUID"))

        // Then
        assertEquals(listOf("audiobookshelf:other", "library:$UUID", "storyteller:$UUID"), database.readBookLink("L1")!!.members)
    }

    @Test
    fun `a server copy already linked to a library book keeps that link as it is`() {
        // Given
        database.writeBookLinks(BookLinkWrite(links = listOf(link("L1", "storyteller:$UUID", "library:mine"))))

        // When
        database.keepServerBookRows(kept(UUID, "storyteller:$UUID"))

        // Then
        assertEquals(listOf(listOf("library:mine", "storyteller:$UUID")), liveLinks())
    }

    @Test
    fun `a second server's book with the same uuid kept under another id leaves the first book's place and highlights alone`() {
        // Given the first server's book kept under its uuid, with a place and a highlight
        database.keepServerBookRows(kept(UUID, "storyteller:$UUID"))
        position(UUID, progression = 0.3)
        savedItem("h3", bookKey = "library:$UUID", bookUuid = UUID)

        // When another server's different file of the same uuid is kept under its own id
        database.keepServerBookRows(kept(UUID, "storyteller:$UUID", libraryId = OTHER))

        // Then
        assertEquals(0.3, database.positionQueries.getPositionByBookUuid(UUID).executeAsOne().total_progression)
        assertEquals("library:$UUID" to UUID, savedItemKey("h3"))
        assertEquals(2L, count("SELECT count(*) FROM library_books"))
        assertEquals(2L, count("SELECT count(*) FROM device_files"))
    }

    private fun kept(
        serverUuid: String,
        copyKey: String,
        libraryId: String = serverUuid,
        audiobook: Boolean = false,
    ): KeptServerBook {
        val book = LibraryBookEntity(
            libraryBookId = libraryId,
            title = if (audiobook) "The Story of Pocahontas" else "Pride and Prejudice",
            author = "A. Writer",
            sourceContentHash = "book-hash",
            sourceContentHashAlgorithm = "sha-256-v1",
            addedAt = "2026-11-12T10:00:00Z",
        )
        val type = if (audiobook) "audiobook" else "ebook"
        val file = DeviceFileEntity(
            libraryBookId = libraryId,
            mediaType = type,
            filePath = if (audiobook) "/library/${libraryId}_audiobook" else "/library/${libraryId}_ebook.epub",
            fileSize = 30,
            contentHash = "book-hash",
            contentHashAlgorithm = "sha-256-v1",
            origin = DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD,
            addedAt = "2026-11-12T10:00:00Z",
            kind = if (audiobook) null else "epub",
        )
        val tracks = if (!audiobook) emptyList() else (1..3).map { n ->
            LibraryAudioTrackEntity(libraryId, n - 1, "0$n", 10, "track-$n", 60_000L)
        }
        return KeptServerBook(
            serverBookUuid = serverUuid,
            serverCopyKey = copyKey,
            book = book,
            files = listOf(file),
            tracks = tracks,
            outboxEntry = SyncOutboxEntry.new(
                entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
                entityId = libraryId,
                operation = SyncOutboxEntry.OPERATION_UPSERT,
                payload = "{\"id\":\"$libraryId\"}",
            ),
        )
    }

    private fun position(bookUuid: String, progression: Double) = driver.execute(
        null,
        "INSERT INTO position(book_uuid, updated_at, progression, total_progression) VALUES ('$bookUuid', '2026-11-12T09:00:00Z', $progression, $progression)",
        0,
    )

    private fun savedItem(id: String, bookKey: String, bookUuid: String) = driver.execute(
        null,
        "INSERT INTO saved_items(id, book_key, book_uuid, type, href, text_quote, created_at, updated_at) " +
            "VALUES ('$id', '$bookKey', '$bookUuid', 'highlight', 'ch1.xhtml', 'It is a truth', '2026-11-12', '2026-11-12')",
        0,
    )

    private fun session(bookUuid: String) = driver.execute(
        null,
        "INSERT INTO reading_session(book_uuid, book_title, book_type, start_time, end_time, duration_ms) VALUES ('$bookUuid', 'B', 'ebook', 1, 2, 1)",
        0,
    )

    private fun savedItemKey(id: String): Pair<String, String> =
        database.savedItemQueries.getSavedItemById(id).executeAsOne().let { it.book_key to it.book_uuid }

    private fun outboxUpserts(bookId: String): Int = count(
        "SELECT count(*) FROM sync_outbox WHERE entity_type = '${SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK}' AND entity_id = '$bookId'",
    ).toInt()

    private fun liveLinks(): List<List<String>> = database.bookLinkQueries.selectLiveBookLinkMembers().executeAsList()
        .map { it.link_id }.distinct().mapNotNull { id -> database.readBookLink(id)?.members }

    private fun count(sql: String): Long =
        driver.executeQuery(null, sql, { cursor -> cursor.next(); app.cash.sqldelight.db.QueryResult.Value(cursor.getLong(0)!!) }, 0).value

    private fun link(id: String, vararg members: String) = BookLinkEntity(
        linkId = id,
        members = members.sorted(),
        createdAt = "2026-11-01T10:00:00Z",
        updatedAt = "2026-11-01T10:00:00Z",
        remoteRevision = 1,
    )

    private companion object {
        const val UUID = "28e9a7b6-6b2f-4ca7-94d2-f58df28e4046"
        const val LEGACY = "li_8x2kq"
        const val OTHER = "5f0c2b8e-1d2a-5c3b-9e4f-0a1b2c3d4e5f"
    }
}
