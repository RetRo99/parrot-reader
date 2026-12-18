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
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.tts.TtsPreparationJobEntity
import com.retro99.database.implementation.dao.books.BooksDatabaseImpl
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.database.implementation.dao.library.LibraryBooksDatabaseImpl
import com.retro99.database.implementation.dao.library.LibraryBooksSqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsPreparationJobDatabaseImpl
import com.retro99.database.implementation.dao.tts.TtsPreparationJobSqlDelightDao
import com.retro99.reader.domain.tts.queuedBookOnDevice
import com.retro99.reader.domain.tts.queuedBooksGone
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * RA-42 round 2: the app-start sweep's presence check against the real tables. Queue rows
 * carry the reader's book uuid; a server book's lives in `books`, not `library_books`.
 */
class QueuedBookPresenceTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var books: BooksDatabaseImpl
    private lateinit var library: LibraryBooksDatabaseImpl
    private lateinit var jobs: TtsPreparationJobDatabaseImpl

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        databaseManager = manager(driver)
        books = BooksDatabaseImpl(BooksSqlDelightDao(databaseManager))
        library = LibraryBooksDatabaseImpl(LibraryBooksSqlDelightDao(databaseManager))
        jobs = TtsPreparationJobDatabaseImpl(TtsPreparationJobSqlDelightDao(databaseManager))
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun <T> inProfile(block: suspend () -> T): T =
        runBlocking { databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID, block) }

    private suspend fun sweep(): Set<String> =
        queuedBooksGone(jobs) { bookId, serverId -> queuedBookOnDevice(library, books, bookId, serverId) }

    @Test
    fun `a server book's rows survive the sweep, a soft-deleted and a removed library book's go`() = inProfile {
        library.upsertLibraryBook(libraryBook("kept-library"))
        library.upsertLibraryBook(libraryBook("soft-deleted"))
        books.upsertBook(ServerBook(serverId = "storyteller-1", uuid = "server-book"))
        listOf(
            job("kept-library", "local"),
            job("cloud-library", "parrot-cloud"), // its library row is gone: removed
            job("soft-deleted", "parrot-cloud"),
            job("server-book", "storyteller-1"),
        ).forEach { row -> jobs.add(row, limit = 10) }
        // Soft-deleted after its job was queued: a job added for a deleted book is dropped now (QA-BUG-1117).
        library.upsertLibraryBook(libraryBook("soft-deleted", deletedAt = "2026-10-18T10:00:00Z"))

        assertEquals(setOf("cloud-library", "soft-deleted"), sweep())
    }

    @Test
    fun `a removed server's books' rows go at the next start`() = inProfile {
        books.upsertBook(ServerBook(serverId = "storyteller-1", uuid = "server-book"))
        jobs.add(job("server-book", "storyteller-1"), limit = 10)
        assertEquals(emptySet(), sweep(), "while the server is there")

        books.deleteBooksByServer("storyteller-1")

        assertEquals(setOf("server-book"), sweep())
    }

    @Test
    fun `nothing goes while the books cannot be read`() = inProfile {
        jobs.add(job("cloud-library", "parrot-cloud"), limit = 10)

        val gone = queuedBooksGone(jobs) { bookId, serverId ->
            // Outside the open profile, as at an app start before a profile is active: reads throw.
            runBlocking { queuedBookOnDevice(library, books, bookId, serverId) }
        }

        assertEquals(emptySet(), gone)
    }

    private fun manager(driver: SqlDriver) = DatabaseManager(
        userRegistry = NoProfiles,
        driverFactory = object : SqlDriverFactory {
            override fun createDriver(userId: String): SqlDriver = driver
            override fun deleteUserDatabase(userId: String): Boolean = true
        },
    )

    private fun libraryBook(id: String, deletedAt: String? = null) = LibraryBookEntity(
        libraryBookId = id,
        title = "A public-domain book",
        addedAt = "2026-10-18T09:00:00Z",
        deletedAt = deletedAt,
    )

    private fun job(bookId: String, serverId: String) = TtsPreparationJobEntity(
        jobId = "job-$bookId",
        bookId = bookId,
        serverId = serverId,
        chapterHref = "chapter-1.xhtml",
        chapterTitle = "Chapter 1",
        voiceId = "kokoro:heart",
        modelVersion = "v1",
        rateHundredths = 100,
        pitchHundredths = 100,
        voiceKind = "neural",
        startSentenceIndex = 0,
        origin = "manual",
        sequence = 0,
        status = "queued",
        attemptCount = 0,
        extractionVersion = 1,
        createdAtMs = 1L,
        updatedAtMs = 1L,
    )

    private data class ServerBook(
        override val serverId: String,
        override val uuid: String,
        override val serverType: String? = "storyteller",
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
        override val ebook: MediaFileEntity? = null,
        override val audiobook: MediaFileEntity? = null,
        override val readaloud: ReadaloudEntity? = null,
    ) : BookEntity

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
