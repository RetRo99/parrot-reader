package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.copy.CopyJobEntity
import com.retro99.database.implementation.dao.copy.CopyJobsSqlDelightDao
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
import kotlin.test.assertNull

/** R1: the copy job table. */
class CopyJobsDatabaseTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var copyJobs: CopyJobsSqlDelightDao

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
        copyJobs = CopyJobsSqlDelightDao(databaseManager)
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun <T> inProfile(block: suspend () -> T): T = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) { block() }
    }

    private fun job(id: String, state: String = "Queued", createdAt: String = "2026-10-16T08:00:00Z") = CopyJobEntity(
        jobId = id,
        sourceKey = "storyteller:st-1",
        sourceServerId = "server-1",
        sourceFilePath = "/books/st-1",
        mediaType = "ebook",
        title = "A Book",
        sizeBytes = null,
        localProfileId = "default",
        state = state,
        failure = null,
        stagingPath = null,
        downloadedBytes = null,
        targetKey = null,
        targetMediaType = null,
        transferId = null,
        createdAt = createdAt,
        updatedAt = createdAt,
    )

    @Test
    fun everyFieldReadsBackAndASaveReplacesTheRow() = inProfile {
        val full = job("j1").copy(
            sizeBytes = 12_345,
            state = "Failed",
            failure = "ImportFailed",
            stagingPath = "/cache/copy/j1.epub",
            downloadedBytes = 12_345,
            targetKey = "library:lib-1",
            targetMediaType = "readaloud",
            transferId = "t-1",
            updatedAt = "2026-10-16T08:05:00Z",
        )
        copyJobs.upsert(job("j1"))
        copyJobs.upsert(full)

        assertEquals(full, copyJobs.get("j1"))
        assertNull(copyJobs.get("missing"))
        assertEquals(listOf(full), copyJobs.observeAll().first())
    }

    @Test
    fun aStorytellerJobReadsBackWithItsTargetAndUpload() = inProfile {
        val storyteller = job("st").copy(
            sourceKey = "library:lib-1",
            state = "Uploading",
            stagingPath = "/cache/copy/st_0.audio",
            targetKey = "storyteller:new-uuid",
            targetSource = "storyteller",
            targetServerId = "st-server",
            authors = "[\"Ann Lee\"]",
            uploadUrl = "http://st.test/api/v2/books/upload/abc",
            uploadedBytes = 12_582_912,
            uploadedFiles = 1,
        )

        copyJobs.upsert(storyteller)

        assertEquals(storyteller, copyJobs.get("st"))
    }

    @Test
    fun unfinishedJobsComeBackOldestFirstForTheNextStart() = inProfile {
        copyJobs.upsert(job("late", state = "Downloading", createdAt = "2026-10-16T09:00:00Z"))
        copyJobs.upsert(job("early", state = "Uploading", createdAt = "2026-10-16T07:00:00Z"))
        copyJobs.upsert(job("done", state = "Done"))
        copyJobs.upsert(job("failed", state = "Failed"))
        copyJobs.upsert(job("cancelled", state = "Cancelled"))

        val unfinished = copyJobs.getUnfinished(listOf("Done", "Failed", "Cancelled"))

        assertEquals(listOf("early", "late"), unfinished.map { row -> row.jobId })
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
