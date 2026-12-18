package com.retro99.database.implementation

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.implementation.dao.cast.CastSqlDelightDao
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** QA-BUG-0649: a database at the current version that lacks tables or indexes is repaired when opened. */
class SchemaRepairTest {
    private lateinit var file: File
    private lateinit var driver: JdbcSqliteDriver
    private val log = mutableListOf<String>()

    @BeforeTest
    fun setup() {
        file = File.createTempFile("schema-repair", ".db")
        driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        AppDatabase.Schema.create(driver)
        AppDatabase(driver).upsertLibraryBookRow(book())
    }

    @AfterTest
    fun tearDown() {
        driver.close()
        file.delete()
    }

    @Test
    fun `dropped cast tables are repaired and later cast writes work`() = runBlocking {
        for (table in names("table").filter { it.startsWith("cast_") }) driver.execute(null, "DROP TABLE $table", 0)
        val manager = manager(driver)
        val cast = CastSqlDelightDao(manager)
        manager.withProfile(UserRegistry.DEFAULT_USER_ID) {
            cast.upsertCharacter(BOOK, CastCharacterEntity(1, "Alice", emptySet(), "Unknown", null, null, false))
        }
        assertEquals(listOf("Alice"), AppDatabase(driver).castQueries.selectCastCharacters(BOOK).executeAsList().map { it.name })
        manager.close()
    }

    @Test
    fun `repair keeps the rows of other tables`() {
        driver.execute(null, "DROP TABLE cast_character", 0)
        repairMissingSchemaObjects(driver, log = log::add)
        assertNotNull(AppDatabase(driver).libraryBookQueries.getLibraryBookById(BOOK).executeAsOneOrNull())
        assertTrue("cast_character" in names("table"))
    }

    @Test
    fun `a healthy database is left alone and nothing is logged`() {
        val before = names(null)
        repairMissingSchemaObjects(driver, log = log::add)
        assertEquals(before, names(null))
        assertEquals(emptyList(), log)
    }

    @Test
    fun `a dropped index is recreated and logged once by name`() {
        val index = names("index").first { !it.startsWith("sqlite_") }
        driver.execute(null, "DROP INDEX $index", 0)
        repairMissingSchemaObjects(driver, log = log::add)
        assertTrue(index in names("index"))
        assertEquals(1, log.size)
        assertTrue(index in log.single())
    }

    @Test
    fun `an extra unknown table and its rows are left alone`() {
        driver.execute(null, "CREATE TABLE zz_extra(x TEXT)", 0)
        driver.execute(null, "INSERT INTO zz_extra VALUES('keep')", 0)
        driver.execute(null, "DROP TABLE cast_quote", 0)
        repairMissingSchemaObjects(driver, log = log::add)
        val rows = driver.executeQuery(null, "SELECT x FROM zz_extra", { c ->
            val l = mutableListOf<String>()
            while (c.next().value) l += c.getString(0)!!
            QueryResult.Value(l)
        }, 0).value
        assertEquals(listOf("keep"), rows)
        assertTrue("cast_quote" in names("table"))
    }

    @Test
    fun `a repair that throws does not stop the open`() = runBlocking {
        driver.execute(null, "DROP TABLE cast_quote", 0)
        val failing = object : SqlDriver by driver {
            override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
                if (sql.trimStart().startsWith("CREATE", ignoreCase = true)) error("disk full")
                return driver.execute(identifier, sql, parameters, binders)
            }
        }
        val manager = manager(failing)
        manager.withProfile(UserRegistry.DEFAULT_USER_ID) { }
        assertTrue(manager.isDatabaseAvailable())
        manager.close()
    }

    @Test
    fun `an expected list that throws does not stop the repair call`() {
        repairMissingSchemaObjects(driver, expected = { error("recorder failed") }, log = log::add)
        assertEquals(emptyList(), log)
    }

    @Test
    fun `a query that throws a non exception Throwable is caught`() {
        val failing = object : SqlDriver by driver {
            override fun <R> executeQuery(identifier: Int?, sql: String, mapper: (app.cash.sqldelight.db.SqlCursor) -> QueryResult<R>, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<R> =
                throw JsLikeError()
        }
        repairMissingSchemaObjects(failing, log = log::add)
        assertEquals(emptyList(), log)
    }

    @Test
    fun `a create that throws a non exception Throwable is caught and named in the one line`() {
        driver.execute(null, "DROP TABLE cast_quote", 0)
        val failing = object : SqlDriver by driver {
            override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
                if (sql.trimStart().startsWith("CREATE", ignoreCase = true)) throw JsLikeError()
                return driver.execute(identifier, sql, parameters, binders)
            }
        }
        repairMissingSchemaObjects(failing, log = log::add)
        assertEquals(1, log.size)
        assertTrue("cast_quote" in log.single() && "could not repair" in log.single())
    }

    private class JsLikeError : Error("sql.js failure, not an Exception")

    private fun names(type: String?): List<String> = driver.executeQuery(
        null,
        "SELECT name FROM sqlite_master" + if (type == null) "" else " WHERE type = '$type'",
        { c ->
            val l = mutableListOf<String>()
            while (c.next().value) l += c.getString(0)!!
            QueryResult.Value(l.sorted())
        },
        0,
    ).value

    private fun book() = LibraryBookEntity(libraryBookId = BOOK, title = "Book", sourceContentHash = "h", sourceContentHashAlgorithm = "sha-256-v1", addedAt = "2026-09-30T00:00:00Z", remoteRevision = 3)

    private fun manager(d: SqlDriver) = DatabaseManager(
        userRegistry = Registry,
        driverFactory = object : SqlDriverFactory {
            override fun createDriver(userId: String): SqlDriver = d
            override fun deleteUserDatabase(userId: String): Boolean = true
        },
    )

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
        const val BOOK = "00000001-0000-4000-8000-000000000001"
    }
}
