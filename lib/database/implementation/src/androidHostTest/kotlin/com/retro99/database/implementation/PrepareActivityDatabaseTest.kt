package com.retro99.database.implementation

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.database.implementation.dao.tts.PrepareActivityDatabaseImpl
import com.retro99.database.implementation.dao.tts.PrepareActivitySqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsAutomaticPreparationDatabaseImpl
import com.retro99.database.implementation.dao.tts.TtsAutomaticPreparationSqlDelightDao
import kotlinx.coroutines.flow.first
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrepareActivityDatabaseTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var activity: PrepareActivityDatabaseImpl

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
        activity = PrepareActivityDatabaseImpl(PrepareActivitySqlDelightDao(databaseManager))
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun <T> inProfile(block: suspend () -> T): T = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) { block() }
    }

    @Test
    fun aRowRoundTripsWithItsEntriesAndVoice() = inProfile {
        val row = row(lastActiveAtMs = 5_000L).copy(
            lastListenedAtMs = 4_000L,
            deviceKind = "tablet",
            voiceKind = "neural",
            voiceId = "voice",
            modelVersion = "v1",
            rateHundredths = 110,
            pitchHundredths = 95,
            entered = listOf(PrepareActivityEntry("OEBPS/c2.xhtml", 1_000L), PrepareActivityEntry("OEBPS/c3.xhtml", 3_000L)),
        )

        activity.upsert(row)

        assertEquals(row, activity.get("device-a", "book-1", "local"))
        assertEquals(listOf(row), activity.getAll())
    }

    @Test
    fun upsertIfNewerKeepsANewerStoredRow() = inProfile {
        activity.upsert(row(lastActiveAtMs = 5_000L))

        assertFalse(activity.upsertIfNewer(row(lastActiveAtMs = 4_000L, chapter = "OEBPS/old.xhtml")))
        assertFalse(activity.upsertIfNewer(row(lastActiveAtMs = 5_000L, chapter = "OEBPS/same.xhtml")))
        assertEquals("OEBPS/c1.xhtml", activity.get("device-a", "book-1", "local")?.chapterHref)

        assertTrue(activity.upsertIfNewer(row(lastActiveAtMs = 6_000L, chapter = "OEBPS/new.xhtml")))
        assertEquals("OEBPS/new.xhtml", activity.get("device-a", "book-1", "local")?.chapterHref)
        assertTrue(activity.upsertIfNewer(row(lastActiveAtMs = 1L, device = "device-b")))
    }

    @Test
    fun remoteRevisionIsSetOnItsRowOnly() = inProfile {
        activity.upsert(row(lastActiveAtMs = 5_000L))
        activity.upsert(row(lastActiveAtMs = 5_000L, device = "device-b"))

        activity.setRemoteRevision("device-a", "book-1", "local", 7L)

        assertEquals(7L, activity.get("device-a", "book-1", "local")?.remoteRevision)
        assertNull(activity.get("device-b", "book-1", "local")?.remoteRevision)
    }

    @Test
    fun purgeDropsRowsOlderThanTheCutoffOfEveryDevice() = inProfile {
        activity.upsert(row(lastActiveAtMs = 1_000L))
        activity.upsert(row(lastActiveAtMs = 1_000L, device = "device-b"))
        activity.upsert(row(lastActiveAtMs = 9_000L, book = "book-2"))

        activity.purgeOlderThan(cutoffMs = 5_000L)

        assertEquals(listOf("book-2"), activity.getAll().map { it.bookId })
    }

    @Test
    fun theSummaryHasACloudCountThatStartsAtZero() = inProfile {
        AppDatabase(driver).ttsAutomaticPreparationQueries
            .upsertAutoPrepareSummary("profile", 1L, "night", 2L, "book-1", 0L)

        val cloudCount = driver.executeQuery(
            null,
            "SELECT cloud_count FROM tts_auto_prepare_summary WHERE profile_id = 'profile'",
            { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
            0,
        ).value
        assertEquals(0L, cloudCount)
    }

    @Test
    fun theSummaryCountsChaptersInstalledFromTheCloudWithinOneNight() = inProfile {
        val summary = TtsAutomaticPreparationDatabaseImpl(TtsAutomaticPreparationSqlDelightDao(databaseManager))
        summary.recordSuccessfulChapter(1L, "night-1", "book-1", fromCloud = true)
        summary.recordSuccessfulChapter(2L, "night-1", "book-1", fromCloud = false)
        summary.recordSuccessfulChapter(3L, "night-1", "book-1", fromCloud = true)
        assertEquals(3 to 2, summary.observeSummary().first()!!.let { it.chapterCount to it.cloudCount })

        summary.recordSuccessfulChapter(4L, "night-2", "book-1", fromCloud = false)
        assertEquals(1 to 0, summary.observeSummary().first()!!.let { it.chapterCount to it.cloudCount })
        summary.recordSuccessfulChapter(5L, "night-3", "book-1", fromCloud = true)
        assertEquals(1 to 1, summary.observeSummary().first()!!.let { it.chapterCount to it.cloudCount })
    }

    private fun row(
        lastActiveAtMs: Long,
        device: String = "device-a",
        book: String = "book-1",
        chapter: String = "OEBPS/c1.xhtml",
    ) = PrepareActivityEntity(
        deviceId = device,
        bookId = book,
        serverId = "local",
        chapterHref = chapter,
        lastActiveAtMs = lastActiveAtMs,
    )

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
