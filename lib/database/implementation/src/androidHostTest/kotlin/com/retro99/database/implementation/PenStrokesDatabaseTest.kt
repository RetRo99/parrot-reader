package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.pen.PenStrokeEntity
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.database.implementation.dao.library.deleteBookFromDeviceRows
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import com.retro99.database.implementation.dao.pen.PenStrokesSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The `pen_strokes` table (migration 63): ink on PDF pages, kept on this device. */
class PenStrokesDatabaseTest {

    // The migration file's number: the version before it. A renumber changes only this and the file name.
    private val penMigration = 63L

    private fun stroke(id: String, book: String = "b1", page: Int = 1, createdAt: Long = 1, bytes: Int = 8) =
        PenStrokeEntity(id, book, page, 0xFFE53935, 0.004, ByteArray(bytes) { it.toByte() }, createdAt)

    private fun <T> withDatabase(file: File, create: Boolean, block: suspend (SqlDriver, AppDatabase, DatabaseManager) -> T): T {
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        if (create) AppDatabase.Schema.create(driver)
        val manager = DatabaseManager(
            userRegistry = NoProfiles,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        return try {
            runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) { block(driver, AppDatabase(driver), manager) } }
        } finally {
            runBlocking { manager.close() }
            driver.close()
        }
    }

    private fun tempDb() = File.createTempFile("pen-strokes", ".db").apply { deleteOnExit() }

    @Test
    fun `strokes survive a restart in drawing order with their bytes`() {
        val file = tempDb()
        withDatabase(file, create = true) { _, _, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            dao.insert(stroke("late", createdAt = 5))
            dao.insert(stroke("early", createdAt = 2, bytes = 16))
            dao.insert(stroke("other-book", book = "b2"))
        }
        withDatabase(file, create = false) { _, _, manager ->
            val rows = PenStrokesSqlDelightDao(manager).forBook("b1")
            assertEquals(listOf("early", "late"), rows.map { it.id })
            assertContentEquals(ByteArray(16) { it.toByte() }, rows[0].points)
            assertEquals(0xFFE53935, rows[0].color)
            assertEquals(0.004, rows[0].width)
        }
    }

    @Test
    fun `an open book observes strokes pulled and erased by sync`() {
        withDatabase(tempDb(), create = true) { _, database, manager ->
            database.upsertLibraryBookRow(libraryBook("b1", remoteRevision = 7))
            val dao = PenStrokesSqlDelightDao(manager)
            coroutineScope {
                val visible = Channel<List<String>>(Channel.BUFFERED)
                val watch = launch {
                    dao.observeChangesForBook("b1").collect { visible.send(dao.forBook("b1").map { it.id }) }
                }
                try {
                    assertEquals(emptyList(), withTimeout(2_000) { visible.receive() })
                    dao.applyRemote(stroke("remote"), revision = 9)
                    assertEquals(listOf("remote"), withTimeout(2_000) { visible.receive() })
                    dao.applyRemoteDelete("remote")
                    assertEquals(emptyList(), withTimeout(2_000) { visible.receive() })
                } finally {
                    watch.cancelAndJoin()
                }
            }
        }
    }

    @Test
    fun `deleting strokes by id leaves the others and an empty list is fine`() {
        withDatabase(tempDb(), create = true) { driver, _, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            dao.insert(stroke("a"))
            dao.insert(stroke("b", createdAt = 2))
            dao.delete(emptyList())
            dao.delete(listOf("a", "missing"))
            assertEquals(listOf("b"), dao.forBook("b1").map { it.id })
        }
    }

    @Test
    fun `removing a book from the device deletes its strokes unless a server has it`() {
        withDatabase(tempDb(), create = true) { driver, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            dao.insert(stroke("local", book = "local-book"))
            dao.insert(stroke("served", book = "server-book"))
            serverCopy(driver, "server-book")

            database.deleteBookFromDeviceRows("local-book")
            database.deleteBookFromDeviceRows("server-book")

            assertTrue(dao.forBook("local-book").isEmpty())
            assertEquals(listOf("served"), dao.forBook("server-book").map { it.id })
        }
    }

    @Test
    fun `deleting a book row deletes its strokes`() {
        withDatabase(tempDb(), create = true) { driver, _, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            serverCopy(driver, "gone")
            dao.insert(stroke("s", book = "gone"))
            dao.insert(stroke("t", book = "kept"))

            BooksSqlDelightDao(manager).deleteBook("gone")

            assertTrue(dao.forBook("gone").isEmpty())
            assertEquals(listOf("t"), dao.forBook("kept").map { it.id })
        }
    }

    private fun libraryBook(id: String, remoteRevision: Long?, deletedAt: String? = null) = LibraryBookEntity(
        libraryBookId = id,
        title = "Book $id",
        addedAt = "2026-11-14T00:00:00Z",
        remoteRevision = remoteRevision,
        deletedAt = deletedAt,
    )

    @Test
    fun `a book exists while a library row without a tombstone has its id`() {
        withDatabase(tempDb(), create = true) { _, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            database.upsertLibraryBookRow(libraryBook("live", remoteRevision = null))
            database.upsertLibraryBookRow(libraryBook("dead", remoteRevision = 7, deletedAt = "2026-11-14T01:00:00Z"))
            assertTrue(dao.bookExists("live"))
            assertTrue(!dao.bookExists("dead"))
            assertTrue(!dao.bookExists("never"))
        }
    }

    @Test
    fun `a library book Parrot Cloud still holds keeps its strokes when removed from the device`() {
        withDatabase(tempDb(), create = true) { _, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            database.upsertLibraryBookRow(libraryBook("cloud", remoteRevision = 7))
            dao.insert(stroke("ink", book = "cloud"))

            database.deleteBookFromDeviceRows("cloud")

            assertEquals(listOf("ink"), dao.forBook("cloud").map { it.id })
        }
    }

    @Test
    fun `a book removed from the device still exists for writes while Parrot Cloud keeps its strokes`() {
        withDatabase(tempDb(), create = true) { _, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            database.upsertLibraryBookRow(libraryBook("cloud", remoteRevision = 7))
            dao.insert(stroke("ink", book = "cloud"))
            database.upsertLibraryBookRow(libraryBook("local", remoteRevision = null))
            dao.insert(stroke("ink2", book = "local"))

            database.deleteBookFromDeviceRows("cloud")
            database.deleteBookFromDeviceRows("local")

            assertTrue(dao.bookExists("cloud"))
            assertTrue(!dao.bookExists("local"))
        }
    }

    @Test
    fun `a library book that never reached Parrot Cloud loses its strokes when removed from the device`() {
        withDatabase(tempDb(), create = true) { _, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            database.upsertLibraryBookRow(libraryBook("local", remoteRevision = null))
            dao.insert(stroke("ink", book = "local"))

            database.deleteBookFromDeviceRows("local")

            assertTrue(dao.forBook("local").isEmpty())
        }
    }

    @Test
    fun `a library book Parrot Cloud has deleted loses its strokes on removal and on the tombstone`() {
        withDatabase(tempDb(), create = true) { _, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            database.upsertLibraryBookRow(libraryBook("gone", remoteRevision = 7, deletedAt = "2026-11-14T01:00:00Z"))
            dao.insert(stroke("ink", book = "gone"))
            database.deleteBookFromDeviceRows("gone")
            assertTrue(dao.forBook("gone").isEmpty())

            database.upsertLibraryBookRow(libraryBook("later", remoteRevision = 7))
            dao.insert(stroke("ink2", book = "later"))
            database.upsertLibraryBookRow(libraryBook("later", remoteRevision = 8, deletedAt = "2026-11-14T02:00:00Z"))
            assertTrue(dao.forBook("later").isEmpty())
        }
    }

    @Test
    fun `clearing one server deletes the strokes of its books only`() {
        withDatabase(tempDb(), create = true) { driver, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            serverCopy(driver, "a-book", server = "server-a")
            serverCopy(driver, "b-book", server = "server-b")
            serverCopy(driver, "kept-in-library", server = "server-a")
            database.upsertLibraryBookRow(libraryBook("kept-in-library", remoteRevision = null))
            listOf("a-book", "b-book", "kept-in-library", "cloud-only").forEach { dao.insert(stroke("s-$it", book = it)) }

            BooksSqlDelightDao(manager).deleteBooksByServer("server-a")

            assertTrue(dao.forBook("a-book").isEmpty())
            assertEquals(1, dao.forBook("b-book").size)
            assertEquals(1, dao.forBook("kept-in-library").size)
            assertEquals(1, dao.forBook("cloud-only").size)
        }
    }

    @Test
    fun `deleting every book and its related data deletes the strokes of server books`() {
        withDatabase(tempDb(), create = true) { driver, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            serverCopy(driver, "s1", server = "server-a")
            serverCopy(driver, "s2", server = "server-b")
            database.upsertLibraryBookRow(libraryBook("lib", remoteRevision = 3))
            listOf("s1", "s2", "lib").forEach { dao.insert(stroke("s-$it", book = it)) }

            BooksSqlDelightDao(manager).deleteAllBooks()
            assertTrue(dao.forBook("s1").isEmpty() && dao.forBook("s2").isEmpty())
            assertEquals(1, dao.forBook("lib").size)

            serverCopy(driver, "s3", server = "server-a")
            dao.insert(stroke("s-s3", book = "s3"))
            BooksSqlDelightDao(manager).deleteAllRelatedData()
            assertTrue(dao.forBook("s3").isEmpty())
        }
    }

    @Test
    fun `merging library books moves the strokes and keeps both sets on the same page`() {
        withDatabase(tempDb(), create = true) { _, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = null))
            dao.insert(stroke("f1", book = "from", page = 2, createdAt = 1))
            dao.insert(stroke("i1", book = "into", page = 2, createdAt = 2))

            database.mergeLibraryBookRows(fromId = "from", intoId = "into")

            assertEquals(listOf("f1", "i1"), dao.forBook("into").map { it.id })
            assertTrue(dao.forBook("from").isEmpty())
        }
    }

    // QA-BUG-0876: a merge into a survivor Parrot Cloud already deleted, then a later save of that row, must not take the moved ink.
    @Test
    fun `strokes merged into a cloud deleted survivor stay through a later save of its row`() {
        withDatabase(tempDb(), create = true) { _, database, manager ->
            val dao = PenStrokesSqlDelightDao(manager)
            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = 3, deletedAt = "2026-11-01T00:00:00Z"))
            database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
            dao.insert(stroke("f1", book = "from", page = 2, createdAt = 1))

            database.mergeLibraryBookRows(fromId = "from", intoId = "into")
            assertEquals(listOf("f1"), dao.forBook("into").map { it.id })

            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = 4, deletedAt = "2026-11-01T00:00:00Z"))

            assertEquals(listOf("f1"), dao.forBook("into").map { it.id })
        }
    }

    @Test
    fun `the migration adds the table and leaves existing rows alone`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            executeScript(driver, readResource("v28_schema.sql"))
            AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = penMigration)
            driver.execute(null, "INSERT INTO books(uuid, server_id, id, title) VALUES ('b1', 's', 1, 'Book')", 0)

            AppDatabase.Schema.migrate(driver, oldVersion = penMigration, AppDatabase.Schema.version)

            val database = AppDatabase(driver)
            assertEquals(listOf("b1"), database.bookQueries.getAllBooks().executeAsList().map { it.uuid })
            database.penStrokeQueries.insertStroke("s1", "b1", 3, 0xFF000000, 0.01, byteArrayOf(1, 2), 7)
            assertEquals(1, database.penStrokeQueries.selectForBook("b1").executeAsList().size)
        } finally {
            driver.close()
        }
    }

    private fun readResource(name: String): String {
        val stream = javaClass.classLoader.getResourceAsStream(name)
        assertTrue(stream != null, "missing test resource $name")
        return stream.bufferedReader().use { reader -> reader.readText() }
    }

    private fun executeScript(driver: SqlDriver, script: String) {
        script.split(';').map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("CREATE TABLE sqlite_sequence") }
            .forEach { driver.execute(null, it, 0) }
    }

    private fun serverCopy(driver: SqlDriver, uuid: String, server: String = "server") {
        driver.execute(null, "INSERT INTO books(uuid, server_id, id, title) VALUES ('$uuid', '$server', 1, 'Book')", 0)
    }

    private object NoProfiles : UserRegistry {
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
}
