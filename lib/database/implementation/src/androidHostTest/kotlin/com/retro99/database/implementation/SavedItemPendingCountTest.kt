package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.saved.SavedItemsSqlDelightDao
import com.retro99.database.implementation.dao.sync.SyncOutboxDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncOutboxSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The saved items' "waiting to sync" count (it drives the Syncing state) must not count a change parked for a book that never lands. */
class SavedItemPendingCountTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var outbox: SyncOutboxDatabaseImpl
    private lateinit var savedItems: SavedItemsSqlDelightDao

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
        savedItems = SavedItemsSqlDelightDao(databaseManager)
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun entry(id: String) = SyncOutboxEntry.new(
        entityType = SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, entityId = id, operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = """{"item_id":"$id"}""", cloudUserId = "me",
    )

    @Test
    fun `a saved item change parked for a book that never lands does not count as waiting`() = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            val waiting = entry("a")
            val parked = entry("b")
            outbox.enqueue(waiting)
            outbox.enqueue(parked)
            assertEquals(2L, savedItems.observePendingSyncCount().first())

            outbox.markConflict(parked.mutationId, "library_book_never_landed")

            assertEquals(1L, savedItems.observePendingSyncCount().first(), "only the change that can still be sent waits")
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
