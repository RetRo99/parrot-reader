package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.CopyFingerprintEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.database.implementation.dao.library.CopyFingerprintSqlDelightDao
import com.retro99.database.implementation.dao.library.deleteBookFromDeviceRows
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The `copy_fingerprint` table (migration 64): what a downloaded copy's files hash to, kept on this device. */
class CopyFingerprintDatabaseTest {

    // The migration file's number: the version before it. A renumber changes only this and the file name.
    private val migration = 64L

    private fun row(server: String = "s1", uuid: String = "u1", role: String = "ebook", hash: String = "h1", size: Long = 10) =
        CopyFingerprintEntity(server, uuid, role, "sha-256-v1", hash, size, "2026-11-14T10:00:00Z")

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

    private fun tempDb() = File.createTempFile("copy-fingerprint", ".db").apply { deleteOnExit() }

    @Test
    fun `a fingerprint survives a restart with every field`() {
        val file = tempDb()
        withDatabase(file, create = true) { _, _, manager ->
            CopyFingerprintSqlDelightDao(manager).upsert(row(hash = "abc", size = 1234))
        }
        withDatabase(file, create = false) { _, _, manager ->
            val rows = CopyFingerprintSqlDelightDao(manager).forCopy("s1", "u1")
            val only = rows.single()
            assertEquals(listOf("s1", "u1", "ebook", "sha-256-v1", "abc"), listOf(only.serverId, only.copyUuid, only.fileRole, only.algorithm, only.hash))
            assertEquals(1234L, only.size)
            assertEquals("2026-11-14T10:00:00Z", only.computedAt)
        }
    }

    @Test
    fun `a copy keeps one row per role and a new download of a role replaces its row`() {
        withDatabase(tempDb(), create = true) { _, _, manager ->
            val dao = CopyFingerprintSqlDelightDao(manager)
            dao.upsert(row(role = "ebook", hash = "old"))
            dao.upsert(row(role = "audiobook", hash = "tracks"))
            dao.upsert(row(role = "ebook", hash = "new"))
            dao.upsert(row(uuid = "other", role = "ebook", hash = "elsewhere"))

            val copy = dao.forCopy("s1", "u1")
            assertEquals(listOf("audiobook" to "tracks", "ebook" to "new"), copy.map { it.fileRole to it.hash })
            assertEquals(3, dao.all().size)
        }
    }

    @Test
    fun `the same uuid on two servers has two rows`() {
        withDatabase(tempDb(), create = true) { _, _, manager ->
            val dao = CopyFingerprintSqlDelightDao(manager)
            dao.upsert(row(server = "a", hash = "one"))
            dao.upsert(row(server = "b", hash = "two"))
            assertEquals("one", dao.forCopy("a", "u1").single().hash)
            assertEquals("two", dao.forCopy("b", "u1").single().hash)
        }
    }

    @Test
    fun `removing a server's books removes its fingerprints and no other server's`() {
        withDatabase(tempDb(), create = true) { _, _, manager ->
            val dao = CopyFingerprintSqlDelightDao(manager)
            dao.upsert(row(server = "a"))
            dao.upsert(row(server = "b"))

            BooksSqlDelightDao(manager).deleteBooksByServer("a")

            assertEquals(listOf("b"), dao.all().map { it.serverId })
        }
    }

    @Test
    fun `deleting the download leaves the fingerprint but deleting the book removes it`() {
        withDatabase(tempDb(), create = true) { driver, database, manager ->
            val dao = CopyFingerprintSqlDelightDao(manager)
            driver.execute(null, "INSERT INTO books(uuid, server_id, id, title) VALUES ('u1', 's1', 1, 'Book')", 0)
            dao.upsert(row())
            dao.upsert(row(server = "s2"))
            database.upsertLibraryBookRow(LibraryBookEntity(libraryBookId = "u1", title = "Book", addedAt = "2026-11-14T00:00:00Z"))

            database.deleteBookFromDeviceRows("u1")
            assertEquals(1, dao.forCopy("s1", "u1").size)

            BooksSqlDelightDao(manager).deleteBook("u1")

            assertEquals(emptyList(), dao.forCopy("s1", "u1"))
            assertEquals(emptyList(), dao.forCopy("s2", "u1"))
        }
    }

    @Test
    fun `a database from before the table gets it when migrated`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            executeScript(driver, readResource("v28_schema.sql"))
            AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = migration)

            AppDatabase.Schema.migrate(driver, oldVersion = migration, AppDatabase.Schema.version)

            val database = AppDatabase(driver)
            database.copyFingerprintQueries.upsertFingerprint("s", "u", "ebook", "sha-256-v1", "h", 5, "t")
            assertEquals(1, database.copyFingerprintQueries.selectAll().executeAsList().size)
            assertTrue(AppDatabase.Schema.version > migration)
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
