package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LibrarySummaryQueriesTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AppDatabase

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `an empty library has no books and no media`() {
        assertEquals(0L, count())
        assertEquals(emptySet(), mediaTypes())
    }

    @Test
    fun `library and server books count and deleted ones do not`() {
        libraryBook("lib-1", deleted = false)
        libraryBook("lib-2", deleted = true)
        sql("INSERT INTO device_files (library_book_id, media_type, file_path, file_size, added_at) VALUES ('lib-1', 'ebook', '/a.epub', 1, 'now')")
        sql("INSERT INTO device_files (library_book_id, media_type, file_path, file_size, added_at) VALUES ('lib-2', 'audiobook', '/b', 1, 'now')")
        sql("INSERT INTO books (uuid, server_id, id, title) VALUES ('s-1', 'server-1', 1, 'A')")
        sql("INSERT INTO media_files (uuid, book_uuid, type) VALUES ('m-1', 's-1', 'readaloud')")

        assertEquals(2L, count())
        assertEquals(setOf("ebook", "readaloud"), mediaTypes())
    }

    @Test
    fun `a book only in Parrot Cloud brings its media type`() {
        libraryBook("lib-1", deleted = false)
        sql(
            "INSERT INTO cloud_book_file_state (library_book_id, cloud_book_file_id, media_type, file_name, status, " +
                "size_bytes, content_hash, content_hash_algorithm, remote_revision, updated_at) " +
                "VALUES ('lib-1', 'f-1', 'audiobook', 'x', 'remote', 1, 'h', 'sha256', 1, 'now')",
        )
        assertEquals(setOf("audiobook"), mediaTypes())
    }

    @Test
    fun `every media type a catalogue holds is reported once`() {
        sql("INSERT INTO books (uuid, server_id, id, title) VALUES ('s-1', 'server-1', 1, 'A')")
        sql("INSERT INTO books (uuid, server_id, id, title) VALUES ('s-2', 'server-1', 2, 'B')")
        sql("INSERT INTO media_files (uuid, book_uuid, type) VALUES ('m-1', 's-1', 'ebook')")
        sql("INSERT INTO media_files (uuid, book_uuid, type) VALUES ('m-2', 's-1', 'audiobook')")
        sql("INSERT INTO media_files (uuid, book_uuid, type) VALUES ('m-3', 's-2', 'ebook')")
        sql("INSERT INTO media_files (uuid, book_uuid, type) VALUES ('m-4', 's-2', 'audiobook')")

        val rows = database.librarySummaryQueries.libraryMediaTypes().executeAsList()
        assertEquals(listOf("audiobook", "ebook"), rows.sorted())

        sql("INSERT INTO media_files (uuid, book_uuid, type) VALUES ('m-5', 's-2', 'readaloud')")
        assertEquals(setOf("ebook", "audiobook", "readaloud"), mediaTypes())
    }

    private fun count() =database.librarySummaryQueries.libraryBookCount().executeAsOne()

    private fun mediaTypes() = database.librarySummaryQueries.libraryMediaTypes().executeAsList().toSet()

    private fun libraryBook(id: String, deleted: Boolean) = sql(
        "INSERT INTO library_books (library_book_id, title, added_at, deleted_at) " +
            "VALUES ('$id', 'Title', 'now', ${if (deleted) "'now'" else "NULL"})",
    )

    private fun sql(statement: String) {
        driver.execute(null, statement, 0)
    }
}
