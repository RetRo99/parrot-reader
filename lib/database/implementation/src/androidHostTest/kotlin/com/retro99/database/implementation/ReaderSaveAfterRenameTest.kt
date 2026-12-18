package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.books.BooksDatabaseImpl
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.database.implementation.dao.library.deleteBookFromDeviceRows
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.library.renameLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * QA-BUG-0556, reader half: a reader open on a book's old id keeps saving after the library renamed or merged the book.
 * The save follows the rename: it lands on the new id and nothing is left that names the old one.
 */
class ReaderSaveAfterRenameTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var booksDatabase: BooksDatabaseImpl
    private lateinit var database: AppDatabase

    @BeforeTest
    fun setup() {
        LibraryBookRedirects.clear()
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
        databaseManager = DatabaseManager(
            userRegistry = FakeUserRegistry,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        booksDatabase = BooksDatabaseImpl(BooksSqlDelightDao(databaseManager))
        // The profile is open before the rename, as in the app: opening it forgets redirects.
        runBlocking { databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) { } }
        database.upsertLibraryBookRow(book(FROM))
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
        LibraryBookRedirects.clear()
    }

    @Test
    fun `a save after a rename lands on the new id and nothing names the old id`() = runBlocking {
        database.renameLibraryBookRows(FROM, INTO, mutation(INTO, ENTITY_BOOK))

        save(FROM, progression = 0.6, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(listOf(INTO), positionIds())
        assertEquals(0.6, database.positionQueries.getPositionByBookUuid(INTO).executeAsOne().progression)
        assertNoOutboxNamesOldId()
        assertEquals(listOf(INTO), positionMutations().map { it.entity_id })
    }

    @Test
    fun `a save before the commit of a rename moves with the book`() = runBlocking {
        save(FROM, progression = 0.4, updatedAt = "2026-11-18T10:00:00Z")

        database.renameLibraryBookRows(FROM, INTO, mutation(INTO, ENTITY_BOOK))

        assertEquals(listOf(INTO), positionIds())
        assertNoOutboxNamesOldId()
        assertEquals(listOf(INTO), positionMutations().map { it.entity_id })
    }

    @Test
    fun `a save after a merge into an existing book is kept when it is the newer position`() = runBlocking {
        database.upsertLibraryBookRow(book(INTO))
        save(INTO, progression = 0.2, updatedAt = "2026-11-18T08:00:00Z")
        database.renameLibraryBookRows(FROM, INTO, mutation(INTO, ENTITY_BOOK))

        save(FROM, progression = 0.7, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(listOf(INTO), positionIds())
        assertEquals(0.7, database.positionQueries.getPositionByBookUuid(INTO).executeAsOne().progression)
        assertNoOutboxNamesOldId()
    }

    @Test
    fun `a save after a merge into an existing book yields to a newer position there`() = runBlocking {
        database.upsertLibraryBookRow(book(INTO))
        save(INTO, progression = 0.9, updatedAt = "2026-11-18T12:00:00Z")
        database.renameLibraryBookRows(FROM, INTO, mutation(INTO, ENTITY_BOOK))

        save(FROM, progression = 0.3, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(listOf(INTO), positionIds())
        assertEquals(0.9, database.positionQueries.getPositionByBookUuid(INTO).executeAsOne().progression)
        assertNoOutboxNamesOldId()
    }

    @Test
    fun `a save for a book that was never renamed stays where it is`() = runBlocking {
        save(FROM, progression = 0.5, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(listOf(FROM), positionIds())
        assertFalse(positionMutations().isEmpty())
    }

    @Test
    fun `a save for a book renamed to a book that was then deleted is dropped`() = runBlocking {
        database.renameLibraryBookRows(FROM, INTO, mutation(INTO, ENTITY_BOOK))
        database.libraryBookQueries.deleteLibraryBook(INTO)

        save(FROM, progression = 0.6, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(emptyList(), positionIds())
        assertTrue(positionMutations().isEmpty(), "outbox position rows: ${positionMutations().map { it.entity_id }}")
    }

    @Test
    fun `a save for a deleted book is dropped`() = runBlocking {
        database.deleteBookFromDeviceRows(FROM)

        save(FROM, progression = 0.6, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(emptyList(), positionIds())
        assertTrue(positionMutations().isEmpty(), "outbox position rows: ${positionMutations().map { it.entity_id }}")
    }

    @Test
    fun `a save for a key that never was a library book is written after a delete`() = runBlocking {
        database.deleteBookFromDeviceRows(FROM)

        save(DROPBOX_KEY, progression = 0.6, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(listOf(DROPBOX_KEY), positionIds())
        assertEquals(listOf(DROPBOX_KEY), positionMutations().map { it.entity_id })
    }

    @Test
    fun `a deleted book that comes back can be saved again`() = runBlocking {
        database.deleteBookFromDeviceRows(FROM)
        database.upsertLibraryBookRow(book(FROM))

        save(FROM, progression = 0.6, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(listOf(FROM), positionIds())
    }

    @Test
    fun `a delete that rolled back drops nothing`() = runBlocking {
        database.transaction {
            database.deleteBookFromDeviceRows(FROM)
            rollback()
        }

        save(FROM, progression = 0.6, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(listOf(FROM), positionIds())
    }

    @Test
    fun `a merge that rolled back leaves no redirect`() = runBlocking {
        database.upsertLibraryBookRow(book(INTO))

        database.transaction {
            database.mergeLibraryBookRows(FROM, INTO)
            rollback()
        }

        assertNull(LibraryBookRedirects.target(FROM))
        save(FROM, progression = 0.5, updatedAt = "2026-11-18T10:00:00Z")
        assertEquals(listOf(FROM), positionIds())
    }

    @Test
    fun `a save follows a chain of renames to the last book`() = runBlocking {
        database.renameLibraryBookRows(FROM, INTO, mutation(INTO, ENTITY_BOOK))
        database.renameLibraryBookRows(INTO, THIRD, mutation(THIRD, ENTITY_BOOK))

        save(FROM, progression = 0.6, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(listOf(THIRD), positionIds())
        assertEquals(listOf(THIRD), positionMutations().map { it.entity_id })
    }

    @Test
    fun `a cycle of redirects between two dead books ends without a write`() = runBlocking {
        database.libraryBookQueries.deleteLibraryBook(FROM)
        LibraryBookRedirects.record(FROM, INTO)
        LibraryBookRedirects.record(INTO, FROM)

        save(FROM, progression = 0.6, updatedAt = "2026-11-18T10:00:00Z")

        assertEquals(emptyList(), positionIds())
        assertTrue(positionMutations().isEmpty(), "outbox position rows: ${positionMutations().map { it.entity_id }}")
    }

    private suspend fun save(id: String, progression: Double, updatedAt: String) {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            booksDatabase.upsertPositionWithMutation(
                position = TestPosition(id, progression, updatedAt),
                mutation = SyncOutboxEntry.new(
                    entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
                    entityId = id,
                    operation = SyncOutboxEntry.OPERATION_UPSERT,
                    payload = """{"library_book_id":"$id","progression":$progression}""",
                    baseRevision = null,
                    localGeneration = 1L,
                ),
            )
        }
    }

    private fun positionIds(): List<String> = database.positionQueries.getAllPositions().executeAsList().map { it.book_uuid }

    private fun positionMutations() = database.syncOutboxQueries.getAllMutations().executeAsList()
        .filter { it.entity_type == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION }

    private fun assertNoOutboxNamesOldId() {
        val naming = database.syncOutboxQueries.getAllMutations().executeAsList()
            .filter { FROM in it.entity_id || FROM in it.payload }
        assertTrue(naming.isEmpty(), "outbox rows naming the old id: ${naming.map { it.entity_type + ":" + it.entity_id }}")
    }

    private fun mutation(id: String, type: String) = SyncOutboxEntry.new(
        entityType = type,
        entityId = id,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = "new",
        baseRevision = null,
    )

    private fun book(id: String) = LibraryBookEntity(
        libraryBookId = id,
        title = "Book",
        sourceContentHash = "hash-1",
        sourceContentHashAlgorithm = "sha-256-v1",
        addedAt = "2026-09-30T00:00:00Z",
        remoteRevision = 3,
    )

    private data class TestPosition(
        override val bookUuid: String,
        override val progression: Double?,
        override val updatedAt: String?,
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
        const val THIRD = "33333333-3333-4333-8333-333333333333"
        const val DROPBOX_KEY = "dropbox:/Books/key.epub"
        const val ENTITY_BOOK = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK
    }
}
