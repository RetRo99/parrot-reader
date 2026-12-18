package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.sync.SyncOutboxDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncOutboxSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-1060: a mutation the server refused for a missing book goes again under a new id, in one write, keeping its place. */
class SyncOutboxRenewMutationIdTest {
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

    private fun entry(id: String, operation: String = SyncOutboxEntry.OPERATION_UPSERT) = SyncOutboxEntry.new(
        entityType = SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, entityId = id, operation = operation,
        payload = """{"item_id":"$id"}""", cloudUserId = "me",
    ).copy(mutationId = "old-$id-$operation")

    @Test
    fun `a renewed mutation keeps its place its attempts and its retry time and starts clean`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            val first = entry("a")
            val second = entry("a", SyncOutboxEntry.OPERATION_DELETE)
            outbox.enqueue(first)
            outbox.markDispatched(first.mutationId)
            // Queuing another mutation of the row drops a pending one, so the first had to be sent (dispatched) by then.
            outbox.enqueue(second)
            outbox.recordFailure(first.mutationId, "2026-11-18T12:00:00Z", "library_book_not_found")
            outbox.recordFailure(first.mutationId, "2026-11-18T12:00:02Z", "library_book_not_found")

            outbox.renewMutationId(first.mutationId, "fresh")

            val rows = outbox.getPending("me")
            assertEquals(listOf("fresh", second.mutationId), rows.map { it.mutationId }, "the order of the row's mutations: $rows")
            val renewed = rows.first()
            assertEquals(2, renewed.attemptCount, "backoff is not reset")
            assertEquals("2026-11-18T12:00:02Z", renewed.nextAttemptAt)
            assertEquals(SyncOutboxEntry.STATE_PENDING, renewed.state)
            assertEquals(null, renewed.lastError)
            assertEquals(first.payload, renewed.payload)
        }
    }

    @Test
    fun `renewing an id that is not queued changes nothing`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            val only = entry("b")
            outbox.enqueue(only)

            outbox.renewMutationId("gone", "fresh")

            assertEquals(listOf(only.mutationId), outbox.getPending("me").map { it.mutationId })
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
