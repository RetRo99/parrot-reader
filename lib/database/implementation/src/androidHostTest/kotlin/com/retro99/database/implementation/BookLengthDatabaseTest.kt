package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.books.BookLengthEntity
import com.retro99.database.implementation.dao.books.BookLengthSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The counted length of each copy, kept on this device for "finished" (migration 59). */
class BookLengthDatabaseTest {

    private fun <T> withDatabase(file: File, create: Boolean, block: suspend (BookLengthSqlDelightDao) -> T): T {
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        if (create) AppDatabase.Schema.create(driver)
        val manager = DatabaseManager(
            userRegistry = NoProfiles,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        return try {
            runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) { block(BookLengthSqlDelightDao(manager)) } }
        } finally {
            runBlocking { manager.close() }
            driver.close()
        }
    }

    @Test
    fun aSavedLengthSurvivesARestartAndALaterCountReplacesIt() {
        val file = File.createTempFile("book-length", ".db").apply { deleteOnExit() }
        withDatabase(file, create = true) { lengths ->
            lengths.upsert(BookLengthEntity("epub", words = 566_794, backMatterWords = 2_909, pages = null, measuredAtMillis = 10))
            lengths.upsert(BookLengthEntity("pdf", words = null, backMatterWords = 0, pages = 300, measuredAtMillis = 11))
        }
        withDatabase(file, create = false) { lengths ->
            assertEquals(
                setOf(
                    BookLengthEntity("epub", words = 566_794, backMatterWords = 2_909, pages = null, measuredAtMillis = 10),
                    BookLengthEntity("pdf", words = null, backMatterWords = 0, pages = 300, measuredAtMillis = 11),
                ),
                lengths.observeAll().first().toSet(),
            )
            lengths.setPositions("epub", 357, 13)
            assertEquals(357, lengths.observeAll().first().single { it.bookUuid == "epub" }.positions)
            lengths.upsert(BookLengthEntity("epub", words = 1_000, backMatterWords = 0, pages = null, measuredAtMillis = 12))
            assertEquals(1_000L, lengths.observeAll().first().single { it.bookUuid == "epub" }.words)
            // A count that comes back empty removes the row (fix round 1).
            lengths.delete("epub")
            assertEquals(listOf("pdf"), lengths.observeAll().first().map { it.bookUuid })
        }
    }

    @Test
    fun aWordsSaveBuiltFromAStaleReadDoesNotWipeTheReadersPageCount() {
        val file = File.createTempFile("book-length-race", ".db").apply { deleteOnExit() }
        withDatabase(file, create = true) { lengths ->
            lengths.upsert(BookLengthEntity("epub", words = 5_000, backMatterWords = 0, pages = null, measuredAtMillis = 1))
            // The words save reads the row, then the reader's positions save lands, then the words save writes.
            val stale = lengths.observeAll().first().single { it.bookUuid == "epub" }
            lengths.setPositions("epub", 357, 2)
            lengths.upsert(stale.copy(measuredAtMillis = 3))
            assertEquals(357, lengths.observeAll().first().single { it.bookUuid == "epub" }.positions)
            // Other words mean the file changed: the page count goes, in the same statement.
            lengths.upsert(stale.copy(words = 6_000, measuredAtMillis = 4))
            assertEquals(null, lengths.observeAll().first().single { it.bookUuid == "epub" }.positions)
            // A copy not counted yet gets a row from the positions save; its words are filled in later.
            lengths.setPositions("fresh", 90, 5)
            lengths.upsert(BookLengthEntity("fresh", words = 2_000, backMatterWords = 0, pages = null, measuredAtMillis = 6))
            assertEquals(90, lengths.observeAll().first().single { it.bookUuid == "fresh" }.positions)
        }
    }

    @Test
    fun aPositionsOnlyMeasurementReplacesStaleTextLength() {
        val file = File.createTempFile("book-length-without-text", ".db").apply { deleteOnExit() }
        withDatabase(file, create = true) { lengths ->
            lengths.upsert(BookLengthEntity("epub", words = 5_000, backMatterWords = 100, pages = null, measuredAtMillis = 1))
            lengths.setPositions("epub", 35, 2)

            val measurement = BookLengthEntity(
                "epub", words = null, backMatterWords = 0, pages = null, measuredAtMillis = 3, positions = 24,
            )
            lengths.upsert(measurement)
            assertEquals(measurement, lengths.observeAll().first().single())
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
