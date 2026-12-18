package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.dropbox.DropboxFileEntity
import com.retro99.database.api.dropbox.DropboxFileState
import com.retro99.database.implementation.dao.dropbox.DropboxFilesSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** The `dropbox_files` table (migration 61): what the shared server-book cache has no column for. */
class DropboxFilesDatabaseTest {

    private fun <T> withDatabase(block: suspend (DropboxFilesSqlDelightDao) -> T): T {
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
            runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) { block(DropboxFilesSqlDelightDao(manager)) } }
        } finally {
            runBlocking { manager.close() }
            driver.close()
        }
    }

    private fun row(
        uuid: String,
        file: String = "id:$uuid",
        server: String = "s1",
        hash: String = "h-$uuid",
        state: DropboxFileState = DropboxFileState.Present,
        stale: Boolean = false,
    ) = DropboxFileEntity(uuid, server, file, "rev-$uuid", hash, "/books/$uuid.epub", 100L, "$uuid.epub", state, stale)

    @Test
    fun rowsRoundTripPerServer() = withDatabase { files ->
        files.apply("s1", listOf(row("a"), row("b", stale = true)), emptyList())
        files.apply("s2", listOf(row("c", server = "s2")), emptyList())
        assertEquals(listOf(row("a"), row("b", stale = true)), files.getAll("s1").sortedBy { it.bookUuid })
        assertEquals(listOf(row("c", server = "s2")), files.getAll("s2"))
    }

    @Test
    fun applyMarksGoneAndKeepsTheRow() = withDatabase { files ->
        files.apply("s1", listOf(row("a"), row("b")), emptyList())
        files.apply("s1", emptyList(), listOf("a"))
        assertEquals(DropboxFileState.Gone, files.getAll("s1").first { it.bookUuid == "a" }.state)
        assertEquals("/books/a.epub", files.getAll("s1").first { it.bookUuid == "a" }.pathLower)
        assertEquals(DropboxFileState.Present, files.getAll("s1").first { it.bookUuid == "b" }.state)
    }

    @Test
    fun aRowKeepsItsBookUuidWhenItsFileIdChanges() = withDatabase { files ->
        files.apply("s1", listOf(row("a", file = "id:old")), emptyList())
        files.apply("s1", listOf(row("a", file = "id:new")), emptyList())
        assertEquals(listOf("id:new"), files.getAll("s1").map { it.fileId })
    }

    @Test
    fun clearForOneServerLeavesTheOthers() = withDatabase { files ->
        files.apply("s1", listOf(row("a")), emptyList())
        files.apply("s2", listOf(row("c", server = "s2")), emptyList())
        files.clearDataForServer("s1")
        assertEquals(emptyList(), files.getAll("s1"))
        assertEquals(1, files.getAll("s2").size)
        files.clearAllData()
        assertEquals(emptyList(), files.getAll("s2"))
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
