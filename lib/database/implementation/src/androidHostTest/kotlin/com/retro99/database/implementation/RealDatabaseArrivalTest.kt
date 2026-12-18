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
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.usecase.ObserveArrivedPositionUseCase
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.KOSYNC_SOURCE_DEVICE_PREFIX
import com.retro99.sync.data.ProgressDestinationScope
import com.retro99.sync.data.ProgressPullOutcome
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.RemoteProgressSnapshot
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * docs/position-ask-backward-spec.md, "A book already open": the sync engine's writes into this module's
 * real database (in-memory SQLite), as the open reader's [ObserveArrivedPositionUseCase] hears them.
 * The 2026-10-15 device check (C3, C4) saw no bar after these syncs.
 */
class RealDatabaseArrivalTest {
    private companion object {
        const val BOOK = "book-1"
        const val ACCOUNT = "account-1"
        const val EARLIER = "2026-10-15T19:19:35Z"
        const val LATER = "2026-10-15T19:19:49Z"
        const val T_EARLIER = 1_792_091_975_000L
        const val T_LATER = 1_792_091_989_000L
    }

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var books: BooksDatabaseImpl
    private lateinit var outbox: SyncOutboxDatabaseImpl
    private lateinit var engine: ProgressSyncEngine
    private lateinit var arrivals: ObserveArrivedPositionUseCase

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
        arrivals = ObserveArrivedPositionUseCase(books, InstallationDeviceIdentity { SourceDeviceIdentity("phone-a", "Phone") })
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    @Test
    fun `C4 - a further place pulled for the open book reaches the reader`() = whileOpen(
        before = { books.upsertPosition(Place(page = 3680, observedAt = EARLIER, timestamp = T_EARLIER)) },
    ) { arrived ->
        assertEquals(ProgressPullOutcome.AppliedToLocal, engine.applyRemote(ebook(3800, LATER, T_LATER, "11"), ACCOUNT))

        assertEquals(3800, arrived()?.position)
    }

    @Test
    fun `a further place KOReader sync pulled late for the open book reaches the reader as a KOReader place`() = whileOpen(
        before = { books.upsertPosition(Place(page = 3680, observedAt = EARLIER, timestamp = T_EARLIER)) },
    ) { arrived ->
        val kosync = ebook(3800, LATER, T_LATER, "11").copy(
            version = null, sourceDevice = ProgressSourceDevice(KOSYNC_SOURCE_DEVICE_PREFIX + "kobo-1", "Kobo"),
        )
        // The destination's own scope, as KosyncProgressSyncAdapter passes it: its own queue only, its own baselines only.
        val scope = ProgressDestinationScope(countsUnassignedRows = false, ownsBaseline = { it.sourceDeviceId?.startsWith(KOSYNC_SOURCE_DEVICE_PREFIX) == true })

        assertEquals(ProgressPullOutcome.AppliedToLocal, engine.applyRemote(kosync, "kosync-1", destination = scope))

        val place = arrived()
        assertEquals(3800, place?.position)
        assertEquals(KOSYNC_SOURCE_DEVICE_PREFIX + "kobo-1", place?.sourceDeviceId)
    }

    @Test
    fun `C3 - an earlier place kept beside unsent reading here reaches the reader`() = whileOpen(
        before = { unsentReading() },
    ) { arrived ->
        assertEquals(ProgressPullOutcome.PreservedLocalProgress, engine.applyRemote(ebook(3600, EARLIER, T_EARLIER, "11"), ACCOUNT))

        assertEquals(3600, arrived()?.position)
    }

    @Test
    fun `a cloud copy already there at open is not an arrival when the same download comes again`() = whileOpen(
        before = {
            unsentReading()
            engine.applyRemote(ebook(3640, EARLIER, T_EARLIER, "11"), ACCOUNT)
        },
    ) { arrived ->
        engine.applyRemote(ebook(3640, EARLIER, T_EARLIER, "11"), ACCOUNT)

        assertNull(arrived(), "the stored cloud copy came back as an arrival")
    }

    /** This device read on offline: 92%, newer, not yet sent. */
    private suspend fun unsentReading() {
        books.upsertPosition(Place(page = 3680, observedAt = LATER, timestamp = T_LATER))
        outbox.enqueue(
            SyncOutboxEntry.new(
                SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK, SyncOutboxEntry.OPERATION_UPSERT, "{}",
                cloudUserId = ACCOUNT, baseRevision = 10L, localGeneration = 3L,
            ),
        )
    }

    /** Runs [before], opens the book (subscribes), runs [test]; `arrived()` is the next arrival, or null. */
    private fun whileOpen(
        before: suspend () -> Unit,
        test: suspend (arrived: suspend () -> PositionDomainModel?) -> Unit,
    ) = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            before()
            coroutineScope {
                val seen = Channel<PositionDomainModel>(Channel.UNLIMITED)
                val screen = launch(Dispatchers.Default) { arrivals("server", BOOK).collect { seen.send(it) } }
                // Each source's first value is what the screen opened with: wait until it is taken.
                delay(500)
                test { withTimeoutOrNull(1_000) { seen.receive() } }
                screen.cancel()
            }
        }
    }

    private fun ebook(page: Int, observedAt: String, timestamp: Long, revision: String) = RemoteProgressSnapshot(
        entityId = BOOK,
        remoteBookId = BOOK,
        libraryBookId = null,
        kind = ProgressKind.EBOOK,
        snapshot = ProgressSnapshot(
            timestamp = timestamp,
            createdAt = observedAt,
            updatedAt = observedAt,
            locator = ProgressLocator("c40.xhtml", null, null, null, null),
            audioTimestampMs = null,
            chapterIndex = null,
            progression = null,
            totalChapters = null,
            totalDurationMs = null,
            totalProgression = page / 4000.0,
            position = page,
        ),
        version = revision,
        observedAt = observedAt,
        marker = revision,
        sourceDevice = ProgressSourceDevice("phone-b", "Phone"),
    )

    private data class Place(
        val page: Int,
        override val observedAt: String?,
        override val timestamp: Long?,
    ) : PositionEntity {
        override val position: Int? = page
        override val totalProgression: Double? = page / 4000.0
        override val locatorHref: String? = "c40.xhtml"
        override val audioTimestampMs: Long? = null
        override val chapterIndex: Int? = null
        override val origin: String = PositionEntity.ORIGIN_USER
        override val localGeneration: Long = 3L
        override val remoteRevision: Long? = 10L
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
