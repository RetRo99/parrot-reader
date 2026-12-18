package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.books.SyncedReadingEntity
import com.retro99.database.implementation.dao.books.SyncedReadingSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Places other devices reached, per copy and local year (migration 60): every reading no other row
 * is both as far and as late as, so the latest reading past any finish line is kept.
 */
class SyncedReadingDatabaseTest {

    private fun <T> withDatabase(block: suspend (SyncedReadingSqlDelightDao) -> T): T {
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
            runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) { block(SyncedReadingSqlDelightDao(manager)) } }
        } finally {
            runBlocking { manager.close() }
            driver.close()
        }
    }

    // Mid-year, so the local year is the same in every zone.
    private fun at(year: Int, month: Int) = LocalDateTime(year, month, 15, 12, 0).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    @Test
    fun recordKeepsTheFurthestPlaceEachYear() = withDatabase { readings ->
        readings.record("book", 0.4, at(2026, 3))
        readings.record("book", 1.0, at(2026, 5))
        readings.record("book", 0.1, at(2026, 8)) // a reread from the start: the finish stays
        readings.record("book", 0.2, at(2026, 9)) // further in the reread: replaces 0.1
        readings.record("book", 0.3, at(2025, 6))
        assertEquals(
            setOf(
                SyncedReadingEntity("book", 2026, 1.0, at(2026, 5)),
                SyncedReadingEntity("book", 2026, 0.2, at(2026, 9)),
                SyncedReadingEntity("book", 2025, 0.3, at(2025, 6)),
            ),
            readings.observeAll().first().toSet(),
        )
    }

    @Test
    fun aLaterFinishALittleLowerIsKeptBesideTheFurthest() = withDatabase { readings ->
        // March 0.997, then (after a May "Mark as unread" here) a September finish elsewhere at 0.993.
        readings.record("book", 0.997, at(2026, 3))
        readings.record("book", 0.993, at(2026, 9))
        assertEquals(
            setOf(SyncedReadingEntity("book", 2026, 0.997, at(2026, 3)), SyncedReadingEntity("book", 2026, 0.993, at(2026, 9))),
            readings.observeAll().first().toSet(),
        )
    }

    @Test
    fun atTheSameProgressionTheLaterTimeIsKept() = withDatabase { readings ->
        readings.record("book", 1.0, at(2026, 5))
        readings.record("book", 1.0, at(2026, 9))
        readings.record("book", 1.0, at(2026, 2))
        assertEquals(listOf(SyncedReadingEntity("book", 2026, 1.0, at(2026, 9))), readings.observeAll().first())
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
