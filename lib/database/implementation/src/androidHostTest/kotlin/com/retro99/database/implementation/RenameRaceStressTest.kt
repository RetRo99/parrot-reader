package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.cast.CastSqlDelightDao
import com.retro99.database.implementation.dao.library.renameLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-1117, the commit window: a rename commits while writers under the old id run on other threads, against a real file
 * database. Whatever the interleaving, nothing may be left under the old id (a write before the rename is moved by the merge,
 * one after it follows the redirect).
 */
class RenameRaceStressTest {
    private lateinit var file: File
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var manager: DatabaseManager
    private lateinit var database: AppDatabase

    @BeforeTest
    fun setup() {
        LibraryBookRedirects.clear()
        file = File.createTempFile("rename-race", ".db")
        driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
        manager = DatabaseManager(
            userRegistry = Registry,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) { } }
    }

    @AfterTest
    fun tearDown() {
        runBlocking { manager.close() }
        LibraryBookRedirects.clear()
        file.delete()
    }

    @Test
    fun `writes under the old id during a rename never stay under it over 500 rounds`() = runBlocking {
        val cast = CastSqlDelightDao(manager)
        val stranded = mutableListOf<Int>()
        val lost = mutableListOf<Int>()
        repeat(ROUNDS) { n ->
            val from = id(n, 1)
            val into = id(n, 2)
            database.upsertLibraryBookRow(LibraryBookEntity(libraryBookId = from, title = "Book", sourceContentHash = "h-$n", sourceContentHashAlgorithm = "sha-256-v1", addedAt = "2026-09-30T00:00:00Z", remoteRevision = 3))
            val work = List(WRITERS) { w ->
                async(Dispatchers.IO) {
                    manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
                        repeat(3) { cast.upsertCharacter(from, CastCharacterEntity((w * 3 + it).toLong(), "N", emptySet(), "Unknown", null, null, false)) }
                    }
                }
            } + async(Dispatchers.IO) {
                manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
                    database.renameLibraryBookRows(from, into, SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, into, SyncOutboxEntry.OPERATION_UPSERT, "new"))
                }
            }
            work.awaitAll()
            if (database.castQueries.selectCastCharacters(from).executeAsList().isNotEmpty()) stranded += n
            // Every write must survive the rename, not just leave the old id empty.
            if (database.castQueries.selectCastCharacters(into).executeAsList().size != WRITERS * 3) lost += n
        }
        assertEquals(emptyList(), stranded, "rounds that left rows under the renamed-away id")
        assertEquals(emptyList(), lost, "rounds where a write did not arrive under the new id")
    }

    private fun id(n: Int, kind: Int) = "%08d-0000-4000-8000-%012d".format(n, kind)

    private object Registry : UserRegistry {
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
        const val ROUNDS = 500
        const val WRITERS = 4
    }
}
