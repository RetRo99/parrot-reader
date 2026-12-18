package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.books.BookEntity
import com.retro99.database.api.books.CollectionEntity
import com.retro99.database.api.books.MediaFileEntity
import com.retro99.database.api.books.PersonEntity
import com.retro99.database.api.books.ReadaloudEntity
import com.retro99.database.api.books.SeriesWithPositionEntity
import com.retro99.database.api.books.StatusEntity
import com.retro99.database.api.books.TagEntity
import com.retro99.database.implementation.dao.books.BooksDatabaseImpl
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * docs/library-duplicate-key-report.txt, "Known problems": one server added under two entries
 * gives two books with the same uuid. Each entry's cached copy must survive the other's writes
 * and the other's removal, or a downloaded copy cannot be found offline and reads as having no file.
 */
class SameServerTwiceBooksTest {
    private companion object {
        const val UUID = "8231e308-5c08-48c6-87a0-d6ab78f25277"
        const val ENTRY_A = "abs-entry-a"
        const val ENTRY_B = "abs-entry-b"
    }

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var books: BooksDatabaseImpl

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        databaseManager = DatabaseManager(
            userRegistry = NoProfiles,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        books = BooksDatabaseImpl(BooksSqlDelightDao(databaseManager))
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    @Test
    fun `each entry keeps its own copy of a book the other entry also has`() = inProfile {
        // Given: both entries cached the same server item, entry B last
        books.upsertBook(Book(ENTRY_A))
        books.upsertBook(Book(ENTRY_B))

        // Then
        val a = assertNotNull(books.getBookByServerAndUuid(ENTRY_A, UUID), "entry A's copy")
        assertEquals("/api/items/$UUID/file/1", a.ebook?.filepath)
        assertNotNull(books.getBookByServerAndUuid(ENTRY_B, UUID), "entry B's copy")
        assertEquals(listOf(UUID), books.getBooksByServer(ENTRY_A).map { book -> book.uuid })
        assertEquals(listOf(UUID), books.getBooksByServer(ENTRY_B).map { book -> book.uuid })
    }

    @Test
    fun `removing one entry keeps the other entry's copy and its file`() = inProfile {
        // Given
        books.upsertBook(Book(ENTRY_A))
        books.upsertBook(Book(ENTRY_B))

        // When
        books.deleteBooksByServer(ENTRY_B)

        // Then
        val a = assertNotNull(books.getBookByServerAndUuid(ENTRY_A, UUID), "entry A's copy")
        assertEquals("/api/items/$UUID/file/1", a.ebook?.filepath)
        assertEquals(ENTRY_A, books.getBookByUuid(UUID)?.serverId)
    }

    @Test
    fun `a book in one entry only is still found by its uuid`() = inProfile {
        books.upsertBook(Book(ENTRY_A))

        assertEquals(ENTRY_A, books.getBookByUuid(UUID)?.serverId)
        assertEquals(1, books.getBooksCount())
    }

    @Test
    fun `a rewrite keeps the file row and a book that lost its file loses the row`() = inProfile {
        // Given
        books.upsertBook(Book(ENTRY_A))

        // When: the other entry rewrites the item, then the server drops the file
        books.upsertBook(Book(ENTRY_B))
        assertEquals("/api/items/$UUID/file/1", books.getBookByServerAndUuid(ENTRY_A, UUID)?.ebook?.filepath)
        books.upsertBook(Book(ENTRY_B, ebook = null))

        // Then
        assertEquals(null, books.getBookByServerAndUuid(ENTRY_A, UUID)?.ebook)
    }

    @Test
    fun `upgrading keeps the cached books and lets a second entry hold the same uuid`() {
        val old = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Given: a version 47 database with one cached server book
            readResource("v28_schema.sql").split(';').map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("CREATE TABLE sqlite_sequence") }
                .forEach { statement -> old.execute(null, statement, 0) }
            AppDatabase.Schema.migrate(old, oldVersion = 28, newVersion = 47)
            old.execute(null, insertBook(ENTRY_A, "Kept"), 0)

            // When
            AppDatabase.Schema.migrate(old, oldVersion = 47, newVersion = 48)
            old.execute(null, insertBook(ENTRY_B, "Second entry"), 0)

            // Then
            assertEquals(
                listOf("$ENTRY_A Kept", "$ENTRY_B Second entry"),
                old.executeQuery(null, "SELECT server_id, title FROM books ORDER BY server_id", { cursor ->
                    val rows = mutableListOf<String>()
                    while (cursor.next().value) rows += "${cursor.getString(0)} ${cursor.getString(1)}"
                    app.cash.sqldelight.db.QueryResult.Value(rows)
                }, 0).value,
            )
        } finally {
            old.close()
        }
    }

    private fun insertBook(serverId: String, title: String) =
        "INSERT INTO books(uuid, server_id, server_type, id, title) VALUES ('$UUID', '$serverId', 'audiobookshelf', 0, '$title')"

    private fun readResource(name: String): String =
        assertNotNull(javaClass.classLoader.getResourceAsStream(name), "missing test resource $name")
            .bufferedReader().use { reader -> reader.readText() }

    private fun inProfile(test: suspend () -> Unit) = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) { test() }
    }

    private data class Book(
        override val serverId: String,
        override val uuid: String = UUID,
        override val serverType: String? = "audiobookshelf",
        override val id: Long = 0,
        override val title: String = "Pride and Prejudice",
        override val subtitle: String? = null,
        override val language: String? = null,
        override val publicationDate: String? = null,
        override val description: String? = null,
        override val rating: Float? = null,
        override val suffix: String? = null,
        override val createdAt: String? = null,
        override val updatedAt: String? = null,
        override val authors: List<PersonEntity> = emptyList(),
        override val narrators: List<PersonEntity> = emptyList(),
        override val creators: List<PersonEntity> = emptyList(),
        override val series: List<SeriesWithPositionEntity> = emptyList(),
        override val tags: List<TagEntity> = emptyList(),
        override val collections: List<CollectionEntity> = emptyList(),
        override val status: StatusEntity? = null,
        override val coverUrl: String? = null,
        override val ebook: MediaFileEntity? = Ebook(uuid),
        override val audiobook: MediaFileEntity? = null,
        override val readaloud: ReadaloudEntity? = null,
    ) : BookEntity

    private data class Ebook(override val bookUuid: String) : MediaFileEntity {
        override val uuid: String = "$bookUuid-ebook"
        override val type: String = "ebook"
        override val filepath: String = "/api/items/$bookUuid/file/1"
        override val missing: Int? = null
        override val size: Long = 23_700_000
        override val createdAt: String? = null
        override val updatedAt: String? = null
    }

    /** Never emits, so [DatabaseManager] only opens the database via [DatabaseManager.withProfile]. */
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
