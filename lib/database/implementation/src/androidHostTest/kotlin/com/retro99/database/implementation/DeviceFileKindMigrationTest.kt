package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The library kind migration (53.sqm): the book kind on device_files (docs/pdf-comics-plan.md K2). */
class DeviceFileKindMigrationTest {

    // The migration file's number: the version before it. A renumber changes only this and the file name.
    private val kindMigration = 53L

    @Test
    fun `existing library files read epub`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Given a database just before the migration, with an ebook and a readaloud file
            executeScript(driver, readResource("v28_schema.sql"))
            AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = kindMigration)
            executeScript(
                driver,
                """
                INSERT INTO device_files(library_book_id, media_type, file_path, file_size, added_at) VALUES ('b1', 'ebook', 'library/b1_ebook.epub', 10, 't');
                INSERT INTO device_files(library_book_id, media_type, file_path, file_size, added_at) VALUES ('b2', 'readaloud', 'library/b2_readaloud.epub', 20, 't')
                """.trimIndent(),
            )

            // When
            AppDatabase.Schema.migrate(driver, oldVersion = kindMigration, AppDatabase.Schema.version)

            // Then the files and their kind are there
            val queries = AppDatabase(driver).deviceFileQueries
            assertEquals("epub", queries.getDeviceFile("b1", "ebook").executeAsOne().kind)
            val readaloud = queries.getDeviceFile("b2", "readaloud").executeAsOne()
            assertEquals("epub", readaloud.kind)
            assertEquals("library/b2_readaloud.epub", readaloud.file_path)
        } finally {
            driver.close()
        }
    }

    @Test
    fun `an upsert without a kind keeps the stored kind, one with a kind replaces it`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            AppDatabase.Schema.create(driver)
            val queries = AppDatabase(driver).deviceFileQueries
            fun upsert(kind: String?, path: String) =
                queries.upsertDeviceFile("b1", "ebook", path, 1, null, null, "import", "t", kind)

            upsert("pdf", "b1.pdf")
            upsert(null, "moved.pdf")
            assertEquals("pdf", queries.getDeviceFile("b1", "ebook").executeAsOne().kind)

            upsert("cbz", "b1.cbz")
            assertEquals("cbz", queries.getDeviceFile("b1", "ebook").executeAsOne().kind)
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
