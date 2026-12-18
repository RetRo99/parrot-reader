package com.retro99.database.implementation

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 43.sqm (schema version 43 to 44): the durable chapter-audio preparation queue.
 *
 * A new table and nothing else. Every other table has to come out of the upgrade exactly
 * as it went in, which is what the last migration's test found worth asserting and what
 * `verifySqlDelightMigration` then agrees about.
 *
 * Driven through the driver rather than the DAO, because what is under test is the schema
 * and the upgrade, not the mapping.
 */
class TtsPreparationQueueMigrationTest {

    @Test fun `a new database has the queue table and keeps a job field for field`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Given
            AppDatabase.Schema.create(driver)

            // When
            driver.execute(null, INSERT_JOB, 0)

            // Then
            assertTrue(AppDatabase.Schema.version >= 44L)
            val row = AppDatabase(driver).ttsPreparationJobQueries.getJob("j-1").executeAsOne()
            assertEquals("j-1", row.job_id)
            assertEquals("book-1", row.book_id)
            assertEquals("parrot-cloud", row.server_id)
            assertEquals("OEBPS/c6.xhtml", row.chapter_href)
            assertEquals("6. The Long Table", row.chapter_title)
            assertEquals("kokoro:heart", row.voice_id)
            assertEquals("v1", row.model_version)
            assertEquals(100L, row.rate_hundredths)
            assertEquals(120L, row.pitch_hundredths)
            assertEquals("neural", row.voice_kind)
            assertEquals(136L, row.start_sentence_index)
            assertEquals("manual", row.origin)
            assertEquals(7L, row.sequence)
            assertEquals("queued", row.status)
            assertEquals(0L, row.attempt_count)
            assertEquals(1L, row.extraction_version)
            assertEquals(1_000L, row.created_at)
            assertEquals(2_000L, row.updated_at)
        } finally {
            driver.close()
        }
    }

    @Test fun `a job with no server, voice or title is allowed, because a local book has none`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            AppDatabase.Schema.create(driver)
            driver.execute(
                null,
                """
                INSERT INTO tts_preparation_jobs(
                    job_id, book_id, server_id, chapter_href, chapter_title, voice_id,
                    model_version, rate_hundredths, pitch_hundredths, voice_kind,
                    start_sentence_index, origin, sequence, status, attempt_count,
                    extraction_version, created_at, updated_at
                ) VALUES ('j-2', 'book-2', NULL, 'c1.xhtml', NULL, NULL,
                    NULL, 100, 100, 'system', 0, 'manual', 1, 'queued', 0, 1, 1, 1)
                """.trimIndent(),
                0,
            )
            val row = AppDatabase(driver).ttsPreparationJobQueries.getJob("j-2").executeAsOne()
            assertNull(row.server_id)
            assertNull(row.voice_id)
            assertNull(row.chapter_title)
        } finally {
            driver.close()
        }
    }

    @Test fun `System voice snapshot round trips without changing job identity`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            AppDatabase.Schema.create(driver)
            val insert = """
                INSERT INTO tts_preparation_jobs(
                    job_id, book_id, server_id, chapter_href, voice_id, model_version,
                    rate_hundredths, pitch_hundredths, voice_kind, origin, sequence,
                    status, extraction_version, created_at, updated_at,
                    system_voice_engine, system_voice_name, system_voice_locale
                ) VALUES (?, 'book', 'local', 'c1.xhtml', 'voice', 'v1', 100, 100,
                    'system', 'automatic', 1, 'queued', 1, 1, 1, ?, 'en-us-x', 'en-US')
            """.trimIndent()
            driver.execute(null, insert, 0) { bindString(0, "job-1"); bindString(1, "engine.pkg") }
            val row = AppDatabase(driver).ttsPreparationJobQueries.getJob("job-1").executeAsOne()

            assertEquals("engine.pkg", row.system_voice_engine)
            assertEquals("en-us-x", row.system_voice_name)
            assertEquals("en-US", row.system_voice_locale)

            val duplicate = runCatching {
                driver.execute(null, insert, 0) { bindString(0, "job-2"); bindString(1, "other.engine") }
            }
            assertTrue(duplicate.isFailure, "validation-only voice identity changed queue de-duplication")
        } finally {
            driver.close()
        }
    }

    @Test fun `automatic skip suppression and latest run summary persist in their schema tables`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            AppDatabase.Schema.create(driver)
            val queries = AppDatabase(driver).ttsAutomaticPreparationQueries
            queries.upsertAutoPrepareSkip("book", "server", "next.xhtml", 100L)
            val skip = queries.selectAutoPrepareSkips().executeAsOne()
            assertEquals("book", skip.book_id)
            assertEquals("server", skip.server_id)
            assertEquals("next.xhtml", skip.chapter_href)
            assertEquals(100L, skip.checkpoint_at)

            queries.upsertAutoPrepareSummary("active", 500L, "2026-10-13", 2L, "book", 0L)
            val summary = queries.selectAutoPrepareSummary("active").executeAsOne()
            assertEquals(500L, summary.completed_at)
            assertEquals("2026-10-13", summary.local_night_key)
            assertEquals(2L, summary.chapter_count)
            assertEquals("book", summary.book_id)
        } finally {
            driver.close()
        }
    }

    @Test fun `the same chapter with the same settings cannot be queued twice`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Given
            AppDatabase.Schema.create(driver)
            driver.execute(null, INSERT_JOB, 0)

            // When: the same identity under a different job id.
            val again = runCatching {
                driver.execute(null, INSERT_JOB.replace("'j-1'", "'j-9'"), 0)
            }

            // Then: the de-duplication rule is the table's, not only the policy's.
            assertTrue(again.isFailure, "a duplicate identity was accepted")
        } finally {
            driver.close()
        }
    }

    @Test fun `the same chapter at a different rate is a different job`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            AppDatabase.Schema.create(driver)
            driver.execute(null, INSERT_JOB, 0)
            driver.execute(
                null,
                INSERT_JOB.replace("'j-1'", "'j-2'").replace(", 100, 120,", ", 120, 120,"),
                0,
            )
            assertEquals(2L, count(driver))
        } finally {
            driver.close()
        }
    }

    @Test fun `upgrading from version 43 adds the table and changes nothing else`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Given: a device at the version before this migration.
            executeScript(driver, readResource("v28_schema.sql"))
            AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = 43)
            val before = schemaOf(driver)
            assertTrue("tts_preparation_jobs" !in before, "the table existed before 43.sqm")

            // When
            AppDatabase.Schema.migrate(driver, oldVersion = 43, newVersion = 44)

            // Then
            val after = schemaOf(driver)
            assertTrue("tts_preparation_jobs" in after, "43.sqm did not add the table")
            before.forEach { (table, definition) ->
                assertEquals(definition, after[table], "$table is unchanged by 43.sqm")
            }
        } finally {
            driver.close()
        }
    }

    @Test fun `the upgraded queue table matches the one a new database gets`() {
        val migrated = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Given
            executeScript(migrated, readResource("v28_schema.sql"))

            // When
            AppDatabase.Schema.migrate(migrated, oldVersion = 28, newVersion = AppDatabase.Schema.version)
            AppDatabase.Schema.create(fresh)

            // Then
            assertEquals(
                schemaOf(fresh).getValue("tts_preparation_jobs"),
                schemaOf(migrated)["tts_preparation_jobs"],
            )
        } finally {
            migrated.close()
            fresh.close()
        }
    }

    private fun count(driver: SqlDriver): Long? = driver.executeQuery(
        identifier = null,
        sql = "SELECT COUNT(*) FROM tts_preparation_jobs",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
        parameters = 0,
    ).value

    private fun readResource(name: String): String {
        val stream = javaClass.classLoader!!.getResourceAsStream(name)
        assertTrue(stream != null, "missing test resource $name")
        return stream.bufferedReader().use { reader -> reader.readText() }
    }

    private fun executeScript(driver: SqlDriver, script: String) {
        script.split(';')
            .map { statement -> statement.trim() }
            .filter { statement ->
                statement.isNotEmpty() && !statement.startsWith("CREATE TABLE sqlite_sequence")
            }
            .forEach { statement -> driver.execute(null, statement, 0) }
    }

    private companion object {
        val INSERT_JOB = """
            INSERT INTO tts_preparation_jobs(
                job_id, book_id, server_id, chapter_href, chapter_title, voice_id,
                model_version, rate_hundredths, pitch_hundredths, voice_kind,
                start_sentence_index, origin, sequence, status, attempt_count,
                extraction_version, created_at, updated_at
            ) VALUES ('j-1', 'book-1', 'parrot-cloud', 'OEBPS/c6.xhtml', '6. The Long Table',
                'kokoro:heart', 'v1', 100, 120, 'neural', 136, 'manual', 7, 'queued', 0, 1,
                1000, 2000)
        """.trimIndent()
    }
}
