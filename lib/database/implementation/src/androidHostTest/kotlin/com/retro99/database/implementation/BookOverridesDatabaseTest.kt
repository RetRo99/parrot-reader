package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.BookOverrideSyncRow
import com.retro99.database.api.overrides.CoverChange
import com.retro99.database.api.overrides.OverrideCover
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.overrides.BookOverridesSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** WP6: the reader's edited book details (49.sqm), keyed by copy key and synced (R6, 57.sqm, schema 58). */
class BookOverridesDatabaseTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var overrides: BookOverridesSqlDelightDao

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
        overrides = BookOverridesSqlDelightDao(databaseManager)
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun <T> inProfile(block: suspend () -> T): T = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) { block() }
    }

    @Test
    fun savedFieldsAndCoverReadBackAndKeepIsKeep() = inProfile {
        val cover = OverrideCover(byteArrayOf(1, 2, 3), "image/png")
        overrides.saveOverride(BookOverrideEntity(ST, title = "Mine", authors = ""), CoverChange.Set(cover))

        val row = overrides.observeOverrides().first().single()
        assertEquals("Mine", row.title)
        assertEquals("", row.authors)
        assertNull(row.seriesName)
        assertTrue(row.hasCover)
        assertContentEquals(byteArrayOf(1, 2, 3), overrides.getCover(ST)?.bytes)
        assertEquals("image/png", overrides.getCover(ST)?.mediaType)

        overrides.saveOverride(BookOverrideEntity(ST, seriesName = "S", seriesNumber = "2"), CoverChange.Keep)
        val again = overrides.observeOverrides().first().single()
        assertNull(again.title)
        assertEquals("S", again.seriesName)
        assertTrue(again.hasCover)
    }

    @Test
    fun aRowThatOverridesNothingGoesAndResetDeletesIt() = inProfile {
        overrides.saveOverride(BookOverrideEntity(ST, title = "Mine"), CoverChange.Set(OverrideCover(byteArrayOf(9), "image/jpeg")))
        overrides.saveOverride(BookOverrideEntity(ST), CoverChange.Remove)
        assertEquals(emptyList(), overrides.observeOverrides().first())
        assertNull(overrides.getCover(ST))

        overrides.saveOverride(BookOverrideEntity(ST, title = "Mine"), CoverChange.Keep)
        overrides.saveOverride(BookOverrideEntity("audiobookshelf:b1", title = "Other server"), CoverChange.Keep)
        overrides.deleteOverride(ST)
        assertEquals(listOf("audiobookshelf:b1"), overrides.observeOverrides().first().map { it.key })

        overrides.clearAllData()
        assertEquals(emptyList(), overrides.observeOverrides().first())
    }

    @Test
    fun aMergedLibraryBookKeepsItsEditsUnlessTheTargetHasItsOwn() = inProfile {
        overrides.saveOverride(BookOverrideEntity("library:from", title = "From"), CoverChange.Keep)
        databaseManager.write { mergeLibraryBookRows(fromId = "from", intoId = "into") }
        assertEquals(listOf("library:into" to "From"), overrides.observeOverrides().first().map { it.key to it.title })

        overrides.saveOverride(BookOverrideEntity("library:other", title = "Other"), CoverChange.Keep)
        databaseManager.write { mergeLibraryBookRows(fromId = "other", intoId = "into") }
        assertEquals(listOf("library:into" to "From"), overrides.observeOverrides().first().map { it.key to it.title })
    }

    @Test
    fun aSaveIsUnsentUntilParrotCloudTakesThatVersion() = inProfile {
        overrides.saveOverride(BookOverrideEntity(LIB, title = "Mine"), CoverChange.Set(OverrideCover(byteArrayOf(4), "image/webp")))
        overrides.saveOverride(BookOverrideEntity("device:opds:b1", title = "Never sent"), CoverChange.Keep)
        val sent = overrides.getUnsynced().single()
        assertEquals(LIB, sent.key)
        assertContentEquals(byteArrayOf(4), sent.cover?.bytes)

        // Changed after it was read: the older version's revision is not recorded.
        databaseManager.write { bookOverrideQueries.updateFields("Newer", null, null, null, null, sent.updatedAt + 1, LIB) }
        overrides.markSynced(sent, 3)
        assertEquals(1, overrides.getUnsynced().size)

        overrides.markSynced(overrides.getCurrent(LIB)!!, 4)
        assertEquals(emptyList(), overrides.getUnsynced())
    }

    @Test
    fun aRemoteRowAppliesWhenNewerAndNotItsOwnEcho() = inProfile {
        val remote = BookOverrideSyncRow(BookOverrideEntity(LIB, title = "Theirs", hasCover = true, updatedAt = 500), OverrideCover(byteArrayOf(7), "image/png"))
        assertTrue(overrides.applyRemote(remote, deleted = false, revision = 2))
        assertEquals("Theirs", overrides.getCurrent(LIB)?.override?.title)
        assertContentEquals(byteArrayOf(7), overrides.getCover(LIB)?.bytes)
        assertEquals(emptyList(), overrides.getUnsynced(), "a pulled row is not sent back")

        assertFalse(overrides.applyRemote(remote, deleted = false, revision = 2), "the same revision again is skipped")
        val older = BookOverrideSyncRow(BookOverrideEntity(LIB, title = "Older", updatedAt = 400), null)
        assertFalse(overrides.applyRemote(older, deleted = false, revision = 3))
        val sameTime = BookOverrideSyncRow(BookOverrideEntity(LIB, title = "Same time", updatedAt = 500), null)
        assertTrue(overrides.applyRemote(sameTime, deleted = false, revision = 3), "an equal time takes the remote row")
        assertEquals("Same time", overrides.getCurrent(LIB)?.override?.title)

        assertTrue(overrides.applyRemote(BookOverrideSyncRow(BookOverrideEntity(LIB, updatedAt = 600), null), deleted = true, revision = 4))
        assertNull(overrides.getCurrent(LIB))
    }

    @Test
    fun aResetQueuesItsDeleteForParrotCloudButADeviceKeyDoesNot() = inProfile {
        overrides.saveOverride(BookOverrideEntity(LIB, title = "Mine"), CoverChange.Keep)
        overrides.saveOverride(BookOverrideEntity("device:opds:b1", title = "Local"), CoverChange.Keep)
        overrides.deleteOverride(LIB)
        overrides.deleteOverride("device:opds:b1")
        overrides.deleteOverride(LIB) // nothing left: nothing more queued
        overrides.saveOverride(BookOverrideEntity(ST, title = "Mine"), CoverChange.Keep)
        overrides.saveOverride(BookOverrideEntity(ST), CoverChange.Keep) // emptied by a save

        val queued = databaseManager.read { syncOutboxQueries.getAllMutations().executeAsList() }
            .map { "${it.entity_type}:${it.entity_id}:${it.operation}" }
        assertEquals(listOf("book_override:$LIB:delete", "book_override:$ST:delete"), queued)
    }

    @Test
    fun migration57KeysEditsByCopyKeyAndKeepsTheLaterOfTwoEntries() {
        val old = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            executeScript(old, readResource("v28_schema.sql"))
            AppDatabase.Schema.migrate(old, oldVersion = 28, newVersion = OVERRIDE_KEY_MIGRATION)
            executeScript(
                old,
                """
                INSERT INTO books(uuid, server_id, server_type, id, title) VALUES ('s1', 'st-a', 'storyteller', 1, 'T');
                INSERT INTO books(uuid, server_id, server_type, id, title) VALUES ('a1', 'abs', 'audiobookshelf', 2, 'T');
                INSERT INTO books(uuid, server_id, server_type, id, title) VALUES ('other', 'st-b', 'storyteller', 3, 'T');
                INSERT INTO book_override(server_id, book_uuid, title, updated_at) VALUES ('local', 'lib1', 'Library', 1);
                INSERT INTO book_override(server_id, book_uuid, title, updated_at) VALUES ('parrot-cloud', 'lib2', 'Cloud', 1);
                INSERT INTO book_override(server_id, book_uuid, title, updated_at) VALUES ('st-a', 's1', 'Older entry', 1);
                INSERT INTO book_override(server_id, book_uuid, title, updated_at) VALUES ('st-b', 's1', 'Newer entry', 2);
                INSERT INTO book_override(server_id, book_uuid, title, cover, cover_type, updated_at) VALUES ('abs', 'a1', 'Abs', X'0102', 'image/png', 1);
                INSERT INTO book_override(server_id, book_uuid, title, updated_at) VALUES ('gone', 'x1', 'Unknown', 1)
                """.trimIndent(),
            )

            AppDatabase.Schema.migrate(old, oldVersion = OVERRIDE_KEY_MIGRATION, newVersion = AppDatabase.Schema.version)

            val queries = AppDatabase(old).bookOverrideQueries
            assertEquals(
                mapOf(
                    "library:lib1" to "Library",
                    "library:lib2" to "Cloud",
                    "storyteller:s1" to "Newer entry",
                    "audiobookshelf:a1" to "Abs",
                    "device:gone:x1" to "Unknown",
                ),
                queries.getAllOverrides().executeAsList().associate { it.copy_key to it.title },
            )
            assertContentEquals(byteArrayOf(1, 2), queries.getCover("audiobookshelf:a1").executeAsOne().cover)
            assertEquals(4, queries.getUnsynced().executeAsList().size, "every syncable edit goes up once")
            assertSchemaIsLatest(old)
        } finally {
            old.close()
        }
    }

    private fun readResource(name: String): String {
        val stream = javaClass.classLoader.getResourceAsStream(name)
        assertTrue(stream != null, "missing test resource $name")
        return stream.bufferedReader().use { reader -> reader.readText() }
    }

    private fun executeScript(driver: SqlDriver, script: String) {
        script.split(';')
            .map { statement -> statement.trim() }
            .filter { statement -> statement.isNotEmpty() && !statement.startsWith("CREATE TABLE sqlite_sequence") }
            .forEach { statement -> driver.execute(null, statement, 0) }
    }

    private companion object {
        // The migration file's number: the version before it. A renumber changes only this and the file name.
        const val OVERRIDE_KEY_MIGRATION = 57L
        const val ST = "storyteller:b1"
        const val LIB = "library:book-1"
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
