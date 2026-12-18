package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The kind migration (51.sqm): the book kind on media_files (docs/pdf-comics-plan.md section 2). */
class MediaFileKindMigrationTest {

    // The migration file's number: the version before it. A renumber changes only this and the file name.
    private val kindMigration = 51L

    @Test
    fun `existing ebook and readaloud rows read epub, audiobook rows read null`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Given a database just before the kind migration
            executeScript(driver, readResource("v28_schema.sql"))
            AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = kindMigration)
            executeScript(
                driver,
                """
                INSERT INTO media_files(uuid, book_uuid, type, filepath) VALUES ('b1-ebook', 'b1', 'ebook', 'b1.epub');
                INSERT INTO media_files(uuid, book_uuid, type, filepath) VALUES ('b2-readaloud', 'b2', 'readaloud', 'b2.epub');
                INSERT INTO media_files(uuid, book_uuid, type, filepath) VALUES ('b2-audiobook', 'b2', 'audiobook', 'b2.m4b')
                """.trimIndent(),
            )

            // When
            AppDatabase.Schema.migrate(driver, oldVersion = kindMigration, AppDatabase.Schema.version)

            // Then
            val queries = AppDatabase(driver).mediaFileQueries
            assertEquals("epub", queries.getMediaFileByBookAndType("b1", "ebook").executeAsOne().kind)
            assertEquals("epub", queries.getMediaFileByBookAndType("b2", "readaloud").executeAsOne().kind)
            assertNull(queries.getMediaFileByBookAndType("b2", "audiobook").executeAsOne().kind)
        } finally {
            driver.close()
        }
    }

    @Test
    fun `an upsert without a kind keeps the stored kind, one with a kind replaces it`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            AppDatabase.Schema.create(driver)
            val queries = AppDatabase(driver).mediaFileQueries
            fun upsert(kind: String?, path: String) =
                queries.upsertMediaFile("b1-ebook", "b1", "ebook", path, null, null, null, null, kind)

            upsert("pdf", "b1.pdf")
            upsert(null, "refreshed.pdf") // a server refresh does not know the kind
            assertEquals("pdf", queries.getMediaFileByBookAndType("b1", "ebook").executeAsOne().kind)

            upsert("cbz", "b1.cbz")
            assertEquals("cbz", queries.getMediaFileByBookAndType("b1", "ebook").executeAsOne().kind)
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
