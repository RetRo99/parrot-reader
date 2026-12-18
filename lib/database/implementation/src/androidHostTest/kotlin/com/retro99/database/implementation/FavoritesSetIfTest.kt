package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.implementation.dao.favorites.FavoritesSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [FavoritesSqlDelightDao.setFavoriteIf]: the check and the write are one step, so a pulled row cannot undo what the person just did. */
class FavoritesSetIfTest {
    private fun <T> withDao(block: suspend (FavoritesSqlDelightDao) -> T): T {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        val manager = DatabaseManager(
            userRegistry = NoProfiles,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        return try {
            runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) { block(FavoritesSqlDelightDao(manager)) } }
        } finally {
            runBlocking { manager.close() }
            driver.close()
        }
    }

    @Test fun `it writes when the favorite is what the caller expected`() = withDao { dao ->
        assertTrue(dao.setFavoriteIf("b", expected = false, favorite = true))
        assertTrue(dao.isFavorite("b"))
        assertTrue(dao.setFavoriteIf("b", expected = true, favorite = false))
        assertFalse(dao.isFavorite("b"))
    }

    @Test fun `it says true and changes nothing when the favorite is already what was asked`() = withDao { dao ->
        dao.insertFavorite("b")
        assertTrue(dao.setFavoriteIf("b", expected = false, favorite = true))
        assertTrue(dao.isFavorite("b"))
        assertTrue(dao.setFavoriteIf("c", expected = true, favorite = false))
        assertFalse(dao.isFavorite("c"))
    }

    @Test fun `it refuses and keeps what the person did when the favorite moved since the caller read it`() = withDao { dao ->
        // The caller read "not a favorite" and wants it added, but the stored state is the other way round to what it read.
        assertFalse(dao.setFavoriteIf("b", expected = true, favorite = true))
        assertFalse(dao.isFavorite("b"))
        dao.insertFavorite("c")
        assertFalse(dao.setFavoriteIf("c", expected = false, favorite = false))
        assertTrue(dao.isFavorite("c"))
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
