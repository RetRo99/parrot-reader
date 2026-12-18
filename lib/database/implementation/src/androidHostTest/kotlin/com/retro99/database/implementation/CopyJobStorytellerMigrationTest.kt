package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Storyteller copy target (56.sqm): copy_job learns its target and the tus upload. */
class CopyJobStorytellerMigrationTest {

    // The migration file's number: the version before it. A renumber changes only this and the file name.
    private val storytellerMigration = 56L

    @Test
    fun `a copy into Parrot Cloud from before reads as one, with no upload`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Given a database just before the migration, with an R1 copy job
            executeScript(driver, readResource("v28_schema.sql"))
            AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = storytellerMigration)
            executeScript(
                driver,
                """
                INSERT INTO copy_job(job_id, source_key, source_server_id, source_file_path, media_type, title, local_profile_id, state, created_at, updated_at)
                VALUES ('j1', 'storyteller:st-1', 'server-1', '/books/st-1', 'ebook', 'A Book', 'p', 'Downloading', 't', 't')
                """.trimIndent(),
            )

            // When
            AppDatabase.Schema.migrate(driver, oldVersion = storytellerMigration, AppDatabase.Schema.version)

            // Then
            val row = AppDatabase(driver).copyJobQueries.getJob("j1").executeAsOne()
            assertEquals("library", row.target_source)
            assertNull(row.target_server_id)
            assertNull(row.authors)
            assertNull(row.upload_url)
            assertNull(row.uploaded_bytes)
            assertEquals(0L, row.uploaded_files)
            assertEquals("Downloading", row.state)
            assertSchemaIsLatest(driver)
        } finally {
            driver.close()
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
}
