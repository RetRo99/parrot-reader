package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Deleting a profile used to leave its database file on the device. */
class DatabaseManagerDeleteProfileTest {

    private val profiles = MutableStateFlow(listOf("a", "b", "c"))
    private val active = MutableStateFlow<String?>("a")
    private val deleted = Collections.synchronizedList(mutableListOf<String>())
    private val closedWhenDeleted = Collections.synchronizedList(mutableListOf<Boolean>())
    private val opened = Collections.synchronizedMap(mutableMapOf<String, SqlDriver>())

    private val driverFactory = object : SqlDriverFactory {
        override fun createDriver(userId: String): SqlDriver =
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { driver ->
                AppDatabase.Schema.create(driver)
                opened[userId] = driver
            }

        override fun deleteUserDatabase(userId: String): Boolean {
            closedWhenDeleted += runCatching { opened[userId]?.execute(null, "SELECT 1", 0) }.isFailure ||
                opened[userId] == null
            deleted += userId
            return true
        }
    }
    private val manager = DatabaseManager(userRegistry = Registry(profiles, active), driverFactory = driverFactory)

    @AfterTest
    fun tearDown() = runBlocking { manager.close() }

    @Test
    fun `deleting an inactive profile deletes only its database`() = runBlocking {
        awaitOpen("a")

        profiles.value = listOf("a", "c")
        manager.deleteProfileDatabase("b")

        withTimeout(5_000) { while (deleted.isEmpty()) delay(10) }
        assertEquals(listOf("b"), deleted.toList())
        assertEquals("a", manager.getCurrentUserId())
    }

    @Test
    fun `deleting the active profile closes its database before deleting it`() = runBlocking {
        awaitOpen("a")

        // The registry activates another profile, then removes the deleted one.
        active.value = "c"
        profiles.value = listOf("b", "c")
        manager.deleteProfileDatabase("a")

        withTimeout(5_000) { while (deleted.isEmpty()) delay(10) }
        assertEquals(listOf("a"), deleted.toList())
        assertTrue(closedWhenDeleted.single())
        withTimeout(5_000) { while (manager.getCurrentUserId() != "c") delay(10) }
    }

    @Test
    fun `a profile list that drops ids without a deletion deletes nothing`() = runBlocking {
        awaitOpen("a")

        // A reload or sync that leaves profiles out of one emission must not cost them their data.
        profiles.value = listOf("a")
        profiles.value = emptyList()
        delay(500)

        assertEquals(emptyList(), deleted.toList())
        assertEquals("a", manager.getCurrentUserId())
    }

    @Test
    fun `deleting the still active profile deletes nothing`() = runBlocking {
        awaitOpen("a")

        manager.deleteProfileDatabase("a")

        assertEquals(emptyList(), deleted.toList())
        assertTrue(manager.isDatabaseAvailable())
    }

    private suspend fun awaitOpen(profileId: String) =
        withTimeout(5_000) { while (manager.getCurrentUserId() != profileId || !manager.isDatabaseAvailable()) delay(10) }

    private class Registry(
        private val ids: MutableStateFlow<List<String>>,
        private val activeId: MutableStateFlow<String?>,
    ) : UserRegistry {
        private fun profile(id: String) = UserProfile(id = id, name = id, avatarId = null, createdAt = 0L, lastActiveAt = null)
        override fun observeAllProfiles(): Flow<List<UserProfile>> = ids.map { list -> list.map(::profile) }
        override suspend fun getAllProfiles(): List<UserProfile> = ids.value.map(::profile)
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Not used")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = profileId.takeIf { it in ids.value }?.let(::profile)
        override fun observeActiveProfile(): Flow<UserProfile?> = activeId.map { id -> id?.let(::profile) }
        override suspend fun getActiveProfile(): UserProfile? = activeId.value?.let(::profile)
        override fun getActiveProfileId(): String? = activeId.value
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = true
        override fun isProfileActive(): Boolean = activeId.value != null
    }
}
