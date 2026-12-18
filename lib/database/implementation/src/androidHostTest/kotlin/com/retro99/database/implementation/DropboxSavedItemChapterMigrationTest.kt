package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxSavedItemChapterMigrationTest {
    @Test
    fun `the chapter cache migration keeps the original saved item note locator and revision`() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            val baseline = javaClass.classLoader!!.getResourceAsStream("v28_schema.sql")!!
                .bufferedReader().use { it.readText() }
            baseline.split(';').map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("CREATE TABLE sqlite_sequence") }
                .forEach { driver.execute(null, it, 0) }
            AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = 66)
            assertTrue(schemaOf(driver).getValue("saved_items").none { it.startsWith("column:dropbox_chapter_ref:") })
            driver.execute(
                null,
                """
                INSERT INTO saved_items (id, book_key, book_uuid, type, href, progression, note, created_at, updated_at, remote_revision)
                VALUES ('note-id', 'dropbox:book', 'book', 'highlight', 'OEBPS/chapter.xhtml', 0.4, 'my note', 't1', 't2', 3)
                """.trimIndent(),
                0,
            )

            AppDatabase.Schema.migrate(driver, oldVersion = 66, newVersion = AppDatabase.Schema.version)

            val row = AppDatabase(driver).savedItemQueries.getSavedItemById("note-id").executeAsOne()
            assertEquals("note-id", row.id)
            assertEquals("dropbox:book", row.book_key)
            assertEquals("book", row.book_uuid)
            assertEquals("OEBPS/chapter.xhtml", row.href)
            assertEquals(0.4, row.progression)
            assertEquals("my note", row.note)
            assertEquals(3L, row.remote_revision)
            assertNull(row.dropbox_chapter_ref, "a migration cannot infer a chapter ordinal from an old locator")
        }
    }
}
