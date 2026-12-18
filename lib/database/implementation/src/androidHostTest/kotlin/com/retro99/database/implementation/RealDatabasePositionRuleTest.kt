package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.books.BooksDatabaseImpl
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.database.implementation.dao.links.LinkedCopyWritesDatabaseImpl
import com.retro99.database.implementation.dao.books.SyncedReadingSqlDelightDao
import com.retro99.database.implementation.dao.sync.SyncOutboxDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncOutboxSqlDelightDao
import com.retro99.sync.data.ProgressPullOutcome
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.RemoteProgressSnapshot
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ProgressSyncEngine against this module's real position and outbox code (in-memory SQLite), so the
 * dirty, generation and revision checks are the real ones: docs/position-ask-backward-spec.md.
 */
class RealDatabasePositionRuleTest {
    private companion object {
        const val BOOK = "book-1"
        const val ACCOUNT = "account-1"
        const val EARLIER = "2026-10-14T09:00:00Z"
        const val LATER = "2026-10-14T10:00:00Z"
        const val T_EARLIER = 1_791_968_400_000L
        const val T_LATER = 1_791_972_000_000L
    }

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var books: BooksDatabaseImpl
    private lateinit var outbox: SyncOutboxDatabaseImpl
    private lateinit var engine: ProgressSyncEngine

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
        books = BooksDatabaseImpl(BooksSqlDelightDao(databaseManager))
        outbox = SyncOutboxDatabaseImpl(SyncOutboxSqlDelightDao(databaseManager))
        engine = ProgressSyncEngine(outbox, books, LinkedCopyWritesDatabaseImpl(databaseManager), SyncedReadingSqlDelightDao(databaseManager))
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun <T> inProfile(block: suspend () -> T): T = runBlocking { databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID, block) }

    @Test
    fun `example 1 - an uploaded 90 percent is kept beside a later 3 percent, twice`() = inProfile {
        books.upsertPosition(Place(position = 3600, totalProgression = 0.9))

        repeat(2) {
            assertEquals(ProgressPullOutcome.PreservedLocalProgress, engine.applyRemote(ebook(120, LATER, T_LATER), ACCOUNT))
        }

        val local = books.getPositionByBookUuid(BOOK)
        assertEquals(3600, local?.position)
        assertEquals(3L, local?.localGeneration)
        assertEquals(120, books.getRemotePositionByBookUuid(BOOK)?.position)
        assertTrue(outbox.getPendingIncludingUnassigned(ACCOUNT).isEmpty())
    }

    @Test
    fun `example 16 - a car save further on is followed silently`() = inProfile {
        books.upsertPosition(carPlace(chapter = 40, offsetMs = 600_000))

        val outcome = engine.applyRemote(carSave(chapter = 41, offsetMs = 120_000), ACCOUNT)

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        val local = books.getPositionByBookUuid(BOOK)
        assertEquals("c41.xhtml", local?.locatorHref)
        assertEquals(120_000L, local?.audioTimestampMs)
        assertNull(books.getRemotePositionByBookUuid(BOOK))
    }

    @Test
    fun `example 17 - a car save 5 minutes back is kept beside`() = inProfile {
        books.upsertPosition(carPlace(chapter = 40, offsetMs = 600_000))

        engine.applyRemote(carSave(chapter = 40, offsetMs = 300_000), ACCOUNT)

        assertEquals(600_000L, books.getPositionByBookUuid(BOOK)?.audioTimestampMs)
        assertEquals(300_000L, books.getRemotePositionByBookUuid(BOOK)?.audioTimestampMs)
    }

    @Test
    fun `same place - a kept row is settled and a repeated download changes nothing`() = inProfile {
        books.upsertPosition(Place(position = 3600, totalProgression = 0.9))
        outbox.enqueue(
            SyncOutboxEntry.new(
                SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK, SyncOutboxEntry.OPERATION_UPSERT, "{}",
                cloudUserId = ACCOUNT, baseRevision = 10L, localGeneration = 3L,
            ).copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED),
        )

        repeat(2) { engine.applyRemote(ebook(3598, LATER, T_LATER, revision = "12"), ACCOUNT) }

        val local = books.getPositionByBookUuid(BOOK)
        assertEquals(3600, local?.position)
        assertEquals(3L, local?.localGeneration)
        assertEquals(12L, local?.remoteRevision)
        assertNull(books.getRemotePositionByBookUuid(BOOK))
        assertTrue(outbox.getPendingIncludingUnassigned(ACCOUNT).isEmpty())
    }

    private fun snapshot(
        observedAt: String,
        timestamp: Long,
        revision: String?,
        href: String,
        page: Int? = null,
        offsetMs: Long? = null,
        track: Int? = null,
    ) = RemoteProgressSnapshot(
        entityId = BOOK,
        remoteBookId = BOOK,
        libraryBookId = null,
        kind = ProgressKind.EBOOK,
        snapshot = ProgressSnapshot(
            timestamp = timestamp,
            createdAt = observedAt,
            updatedAt = observedAt,
            locator = ProgressLocator(href, null, null, null, null),
            audioTimestampMs = offsetMs,
            chapterIndex = track,
            progression = null,
            totalChapters = null,
            totalDurationMs = null,
            totalProgression = page?.let { it / 4000.0 },
            position = page,
        ),
        version = revision,
        observedAt = observedAt,
        marker = revision,
        sourceDevice = ProgressSourceDevice("phone-b", "Phone"),
    )

    private fun ebook(page: Int, observedAt: String, timestamp: Long, revision: String = "11") =
        snapshot(observedAt, timestamp, revision, "c40.xhtml", page = page)

    /** HeadlessPlaybackSession's save: the chapter, its place in the reading order, the offset in its audio. */
    private fun carSave(chapter: Int, offsetMs: Long) =
        snapshot(LATER, T_LATER, "11", "c$chapter.xhtml", offsetMs = offsetMs, track = chapter)

    /** This device followed A's car listening before (a car-shaped row from the cloud). */
    private fun carPlace(chapter: Int, offsetMs: Long) = Place(
        position = null, totalProgression = null, locatorHref = "c$chapter.xhtml", audioTimestampMs = offsetMs,
        chapterIndex = chapter, origin = PositionEntity.ORIGIN_REMOTE,
    )

    private data class Place(
        override val position: Int?,
        override val totalProgression: Double?,
        override val locatorHref: String? = "c40.xhtml",
        override val audioTimestampMs: Long? = null,
        override val chapterIndex: Int? = null,
        override val origin: String = PositionEntity.ORIGIN_USER,
        override val localGeneration: Long = 3L,
        override val remoteRevision: Long? = 10L,
        override val timestamp: Long? = T_EARLIER,
        override val observedAt: String? = EARLIER,
    ) : PositionEntity {
        override val bookUuid = BOOK
        override val createdAt: String? = observedAt
        override val updatedAt: String? = observedAt
        override val locatorType: String? = null
        override val locatorTitle: String? = null
        override val locatorTarget: Int? = null
        override val progression: Double? = null
        override val totalChapters: Int? = null
        override val totalDurationMs: Long? = null
        override val sourceDeviceId: String? = "phone-a"
    }

    /** Never emits, so [DatabaseManager] only opens the database via [DatabaseManager.withProfile]. */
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
