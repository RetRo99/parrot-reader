package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.isRefusalOfDeletedBooks
import com.retro99.database.implementation.dao.sync.SyncOutboxDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncOutboxSqlDelightDao
import com.retro99.sync.data.BookReferences
import com.retro99.sync.data.BookStanding
import com.retro99.sync.data.LIBRARY_BOOK_NOT_FOUND
import com.retro99.sync.data.PayloadBookReferences
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-1122 and 1204 on the real SQLDelight outbox: which refusals a pass drops, and which stay as the "not synced" warning. */
class SyncRefusedSettleRealOutboxTest {
    private val account = "me"
    private val book = "11111111-1111-4111-8111-111111111111"

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var outbox: SyncOutboxDatabaseImpl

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
        outbox = SyncOutboxDatabaseImpl(SyncOutboxSqlDelightDao(databaseManager))
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun standing(value: BookStanding) = object : BookReferences {
        override suspend fun libraryBookOf(entry: SyncOutboxEntry) = PayloadBookReferences.libraryBookOf(entry)
        override suspend fun standingOf(libraryBookId: String) = value
    }

    private fun refusedBookUpsert(error: String) = SyncOutboxEntry.new(
        SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, book, SyncOutboxEntry.OPERATION_UPSERT, """{"library_book_id":"$book"}""", cloudUserId = account,
        localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong(),
    ).copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = error)

    private suspend fun pass(value: BookStanding) =
        SyncOutboxPreflight(outbox).selectEligible(account, 50, "2000-01-01T00:00:00Z", bookOf = standing(value))

    private suspend fun finalRefusals() = outbox.getPending(account).count { it.isFinalRefusal() }

    @Test
    fun `a later refused edit of a book already sent stays and is still counted`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            outbox.enqueue(refusedBookUpsert("invalid_metadata"))

            pass(BookStanding.SENT)

            assertEquals(1, finalRefusals())
        }
    }

    @Test
    fun `a book upload refused as not found and sent by another path is dropped`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            outbox.enqueue(refusedBookUpsert(LIBRARY_BOOK_NOT_FOUND))

            pass(BookStanding.SENT)

            assertEquals(0, finalRefusals())
        }
    }

    @Test
    fun `a refused book that is deleted takes its pending changes with it in the same pass`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            outbox.enqueue(refusedBookUpsert(LIBRARY_BOOK_NOT_FOUND))
            outbox.enqueue(
                SyncOutboxEntry.new(
                    SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, book, SyncOutboxEntry.OPERATION_UPSERT,
                    """{"library_book_id":"$book","position":{"progression":0.5}}""", cloudUserId = account,
                ),
            )

            val sent = pass(BookStanding.GONE)

            assertEquals(emptyList(), sent.map { it.entityType })
            assertEquals(emptyList(), outbox.getPending(account).map { it.entityType })
        }
    }

    private fun sessionRefusal(): SyncOutboxEntry = SyncOutboxEntry.new(
        SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, "s-1", SyncOutboxEntry.OPERATION_UPSERT,
        """{"session_id":"s-1","book_uuid":"$book"}""", cloudUserId = account, localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong(),
    ).copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = "invalid_session")

    @Test
    fun `a final session refusal of a soft deleted library book is kept as a row and not counted`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            outbox.enqueue(sessionRefusal())

            pass(BookStanding.GONE)

            assertEquals(1, finalRefusals(), "the row is never deleted")
            assertEquals(listOf(true), outbox.getPending(account).map { it.isRefusalOfDeletedBooks(outbox.getPending(account)) { true } })
        }
    }

    @Test
    fun `a final session refusal is counted again when its book is revived`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            outbox.enqueue(sessionRefusal())

            pass(BookStanding.GONE)
            pass(BookStanding.SENT)

            val rows = outbox.getPending(account)
            assertEquals(1, rows.count { it.isFinalRefusal() }, "still there after the book came back")
            assertEquals(listOf(false), rows.map { it.isRefusalOfDeletedBooks(rows) { false } })
        }
    }

    @Test
    fun `a final reading session refusal for a Dropbox style id with no library row stays and is counted`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            outbox.enqueue(
                SyncOutboxEntry.new(
                    SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, "s-2", SyncOutboxEntry.OPERATION_UPSERT,
                    """{"session_id":"s-2","book_uuid":"0123456789abcdef0123456789abcdef"}""", cloudUserId = account,
                    localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong(),
                ).copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = "invalid_session"),
            )

            pass(BookStanding.GONE)

            assertEquals(1, finalRefusals())
        }
    }

    @Test
    fun `a final link decision refusal whose ids have no library rows stays and is counted`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            outbox.enqueue(
                SyncOutboxEntry.new(
                    SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION, "audiobookshelf:abs-1|library:$book", SyncOutboxEntry.OPERATION_UPSERT,
                    """{"pair_key":"audiobookshelf:abs-1|library:$book","decision":"linked"}""", cloudUserId = account,
                    localGeneration = SyncOutboxEntry.REOPEN_LIMIT.toLong(),
                ).copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = "invalid_decision"),
            )

            pass(BookStanding.GONE)

            assertEquals(1, finalRefusals())
        }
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
