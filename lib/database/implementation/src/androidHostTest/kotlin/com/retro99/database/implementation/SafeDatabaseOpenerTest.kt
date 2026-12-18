package com.retro99.database.implementation

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.assertContentEquals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

class SafeDatabaseOpenerTest {
    @Test
    fun `missing remembered version opens current database without deleting its rows`() {
        withDatabase { fileOps, preferences, analytics ->
            JdbcSqliteDriver(fileOps.url, schema = AppDatabase.Schema).use { driver ->
                driver.execute(
                    null,
                    "INSERT INTO library_books(library_book_id, title, added_at) " +
                        "VALUES ('local-book', 'Local book', '2026-10-01')",
                    0,
                )
            }

            SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps).use { driver ->
                assertEquals(1L, scalar(driver, "SELECT COUNT(*) FROM library_books"))
            }
        }
    }

    @Test
    fun `missing remembered version migrates older database and keeps its rows`() {
        withDatabase { fileOps, preferences, analytics ->
            JdbcSqliteDriver(fileOps.url).use { driver ->
                val schema = javaClass.classLoader!!.getResourceAsStream("v28_schema.sql")!!
                    .bufferedReader().use { it.readText() }
                schema.split(';').map(String::trim)
                    .filter { it.isNotEmpty() && !it.startsWith("CREATE TABLE sqlite_sequence") }
                    .forEach { driver.execute(null, it, 0) }
                driver.execute(null, "PRAGMA user_version = 28", 0)
                driver.execute(
                    null,
                    "INSERT INTO library_books(library_book_id, title, added_at) " +
                        "VALUES ('local-book', 'Local book', '2026-10-01')",
                    0,
                )
            }

            SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps).use { driver ->
                assertEquals(1L, scalar(driver, "SELECT COUNT(*) FROM library_books"))
                assertEquals(AppDatabase.Schema.version, scalar(driver, "PRAGMA user_version"))
            }
        }
    }

    @Test
    fun `newer database is moved aside byte for byte before creating current schema`() {
        withDatabase { fileOps, preferences, analytics ->
            JdbcSqliteDriver(fileOps.url, schema = AppDatabase.Schema).use { driver ->
                driver.execute(null, "INSERT INTO library_books(library_book_id, title, added_at) " +
                    "VALUES ('local-book', 'Local book', '2026-10-01')", 0)
                driver.execute(null, "PRAGMA user_version = 999", 0)
            }
            val originalBytes = Files.readAllBytes(fileOps.filePath)
            preferences.putLong(versionKey, 999)

            SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps).use { driver ->
                assertEquals(AppDatabase.Schema.version, scalar(driver, "PRAGMA user_version"))
                assertEquals(0L, scalar(driver, "SELECT COUNT(*) FROM library_books"))
            }

            val aside = Files.list(fileOps.filePath.parent).use { paths ->
                paths.filter { it.fileName.toString().startsWith(fileOps.filePath.fileName.toString() + ".recovery-") }
                    .findFirst().orElseThrow()
            }
            assertContentEquals(originalBytes, Files.readAllBytes(aside))
            assertTrue(analytics.exceptions.isNotEmpty())
        }
    }

    @Test
    fun `missing version with no database creates and records version`() {
        // Given
        withDatabase { fileOps, preferences, analytics ->
            // When
            SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps).close()

            // Then
            assertEquals(listOf("create", "force", "record"), fileOps.events.take(3))
            assertEquals(AppDatabase.Schema.version, preferences.getLong(versionKey))
            assertTrue(analytics.exceptions.isEmpty())
        }
    }

    @Test
    fun `upgrade from baseline preserves local books and advances both versions`() {
        // Given
        withDatabase { fileOps, preferences, analytics ->
            JdbcSqliteDriver(fileOps.url).use { driver ->
                val schema = javaClass.classLoader!!.getResourceAsStream("v28_schema.sql")!!
                    .bufferedReader().use { reader -> reader.readText() }
                schema.split(';').map { statement -> statement.trim() }
                    .filter { statement ->
                        statement.isNotEmpty() &&
                            !statement.startsWith("CREATE TABLE sqlite_sequence")
                    }
                    .forEach { statement -> driver.execute(null, statement, 0) }
                driver.execute(null, "PRAGMA user_version = 28", 0)
                driver.execute(
                    null,
                    "INSERT INTO library_books(library_book_id, title, added_at) " +
                        "VALUES ('local-book', 'Unsynced book', '2026-10-01')",
                    0,
                )
            }
            preferences.putLong(versionKey, 28)
            fileOps.events.clear()

            // When
            SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps).use { driver ->
                // Then
                assertEquals(1L, scalar(driver, "SELECT COUNT(*) FROM library_books"))
                assertEquals(AppDatabase.Schema.version, scalar(driver, "PRAGMA user_version"))
            }
            assertEquals(AppDatabase.Schema.version, preferences.getLong(versionKey))
            assertTrue(analytics.exceptions.isEmpty())
        }
    }

    @Test
    fun `failed forced open closes driver and recreates once`() {
        // Given
        withDatabase { fileOps, preferences, analytics ->
            preferences.putLong(versionKey, 28)
            fileOps.events.clear()
            fileOps.failForcedOpens = 1

            // When
            SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps).close()

            // Then
            assertEquals(1, fileOps.archives.size)
            assertEquals(
                listOf("create", "force", "close", "preserve", "create", "force", "record"),
                fileOps.events.take(7),
            )
            assertSame(fileOps.failure, analytics.exceptions.single().first)
            assertEquals(
                "moved_aside",
                analytics.exceptions.single().second,
            )
            assertEquals(AppDatabase.Schema.version, preferences.getLong(versionKey))
        }
    }

    @Test
    fun `failed driver construction also recreates once`() {
        // Given
        withDatabase { fileOps, preferences, analytics ->
            preferences.putLong(versionKey, 28)
            fileOps.failCreations = 1

            // When
            SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps).close()

            // Then
            assertEquals(1, fileOps.archives.size)
            assertEquals(2, fileOps.creations)
            assertSame(fileOps.failure, analytics.exceptions.single().first)
        }
    }

    @Test
    fun `failed recovery closes driver and does not record current version`() {
        // Given
        withDatabase { fileOps, preferences, analytics ->
            preferences.putLong(versionKey, 28)
            fileOps.events.clear()
            fileOps.failForcedOpens = 2

            // When
            val failure = assertFailsWith<IllegalStateException> {
                SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps)
            }

            // Then
            assertSame(fileOps.failure, failure)
            assertEquals(28L, preferences.getLong(versionKey))
            assertEquals(2, fileOps.events.count { event -> event == "close" })
            assertEquals(1, fileOps.archives.size)
            assertEquals(1, analytics.exceptions.size)
            assertTrue("record" !in fileOps.events)
        }
    }

    @Test
    fun `stored version newer than app preserves file and recreates database`() {
        // Given
        withDatabase { fileOps, preferences, analytics ->
            preferences.putLong(versionKey, 99)

            // When
            SafeDatabaseOpener(preferences, analytics).open(USER_ID, fileOps).close()

            // Then
            assertEquals(1, fileOps.archives.size)
            assertEquals(AppDatabase.Schema.version, preferences.getLong(versionKey))
        }
    }

    private fun withDatabase(
        test: (FileOps, FakePreferences, RecordingAnalytics) -> Unit,
    ) {
        val path = Files.createTempFile("database-opener", ".db")
        val events = mutableListOf<String>()
        try {
            test(FileOps(path.toFile(), events), FakePreferences(events), RecordingAnalytics())
        } finally {
            Files.list(path.parent).use { paths ->
                paths.filter { it.fileName.toString().startsWith(path.fileName.toString()) }
                    .forEach(Files::deleteIfExists)
            }
        }
    }

    private fun scalar(driver: SqlDriver, sql: String): Long = driver.executeQuery(
        null,
        sql,
        { cursor ->
            cursor.next()
            QueryResult.Value(cursor.getLong(0)!!)
        },
        0,
    ).value

    private class FileOps(
        private val file: java.io.File,
        val events: MutableList<String>,
    ) : DatabaseFileOps {
        val filePath get() = file.toPath()
        val url = "jdbc:sqlite:${file.absolutePath}"
        val archives = mutableListOf<java.nio.file.Path>()
        val failure = IllegalStateException("migration failure")
        var creations = 0
        var failForcedOpens = 0
        var failCreations = 0

        override fun preserveDatabaseFile(): String? {
            events += "preserve"
            if (!file.exists()) return null
            val aside = file.toPath().resolveSibling("${file.name}.recovery-${System.currentTimeMillis()}")
            Files.move(file.toPath(), aside)
            archives.add(aside)
            return aside.toString()
        }

        override fun createDriver(): SqlDriver {
            events += "create"
            creations++
            if (failCreations-- > 0) throw failure
            val driver = JdbcSqliteDriver(url, schema = AppDatabase.Schema)
            return object : SqlDriver by driver {
                override fun execute(
                    identifier: Int?,
                    sql: String,
                    parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<Long> {
                    // Android execute uses executeUpdateDelete, not a row-returning query API.
                    check(!sql.startsWith("PRAGMA") && !sql.startsWith("SELECT"))
                    return driver.execute(identifier, sql, parameters, binders)
                }

                override fun <R> executeQuery(
                    identifier: Int?,
                    sql: String,
                    mapper: (SqlCursor) -> QueryResult<R>,
                    parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<R> {
                    events += "force"
                    if (failForcedOpens-- > 0) throw failure
                    return driver.executeQuery(identifier, sql, mapper, parameters, binders)
                }

                override fun close() {
                    events += "close"
                    driver.close()
                }
            }
        }
    }

    private class FakePreferences(private val events: MutableList<String>) : Preferences {
        private val values = mutableMapOf<PreferencesKey, Long>()
        override fun getLong(key: PreferencesKey, defaultValue: Long): Long =
            values[key] ?: defaultValue

        override fun putLong(key: PreferencesKey, value: Long) {
            events += "record"
            values[key] = value
        }

        override fun getStringOrNull(key: PreferencesKey): String? = null
        override fun putString(key: PreferencesKey, value: String) = Unit
        override fun observeStringOrNull(key: PreferencesKey): Flow<String?> = flowOf(null)
        override fun getBoolean(key: PreferencesKey, defaultValue: Boolean): Boolean = defaultValue
        override fun putBoolean(key: PreferencesKey, value: Boolean) = Unit
        override fun observeBoolean(key: PreferencesKey, defaultValue: Boolean): Flow<Boolean> =
            flowOf(defaultValue)

        override fun remove(key: PreferencesKey) {
            values.remove(key)
        }
    }

    private class RecordingAnalytics : Analytics {
        val exceptions = mutableListOf<Pair<Throwable, String?>>()
        override fun logException(throwable: Throwable, message: String?) {
            exceptions += throwable to message
        }

        override fun logException(throwable: Throwable, context: DiagnosticContext) {
            exceptions += throwable to context.outcome
        }

        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    private companion object {
        const val USER_ID = "local-profile"
        val versionKey = PreferencesKey.UserScoped(USER_ID, "DatabaseSchemaVersion")
    }
}
