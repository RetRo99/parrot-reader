package com.retro99.database.implementation

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every column that can hold a library book id, read from the real schema. A new one fails here until
 * someone decides how a merge or rename of a book treats it, so a book-keyed table is never forgotten
 * (design `docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md`, risk 1).
 */
class BookKeyedTablesTest {

    private lateinit var driver: JdbcSqliteDriver

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `every column that can hold a book id is handled by the merge or named as not applicable`() {
        val found = bookColumns().sorted()

        val unhandled = found - HANDLED.keys
        val stale = (HANDLED.keys - found.toSet()).toList()

        assertEquals(emptyList<String>(), unhandled, "New book column: add it to mergeLibraryBookRows (and a test) or to HANDLED with a reason")
        assertEquals(emptyList<String>(), stale, "HANDLED names a column that no longer exists")
    }

    private fun bookColumns(): List<String> {
        val columns = mutableListOf<String>()
        driver.executeQuery(
            identifier = null,
            sql = "SELECT m.name, p.name FROM sqlite_master m, pragma_table_info(m.name) p WHERE m.type = 'table' AND m.name NOT LIKE 'sqlite_%'",
            mapper = { cursor ->
                while (cursor.next().value) {
                    val table = cursor.getString(0).orEmpty()
                    val column = cursor.getString(1).orEmpty()
                    if (BOOK_COLUMN.containsMatchIn(column)) columns += "$table.$column"
                }
                QueryResult.Unit
            },
            parameters = 0,
        )
        return columns
    }

    private companion object {
        val BOOK_COLUMN = Regex("book|library|copy_key|target_key|source_key|member_key|pair_key")

        private const val MERGE = "moved by mergeLibraryBookRows"
        private const val SERVER_ROW = "a server's own book row, not a library row"
        private const val NOT_AN_ID = "not a book id"

        /** Column to why it needs no more work, or how the merge handles it (each has a test in LibraryBookMergeTest or LibraryBookMergeGapsTest). */
        val HANDLED: Map<String, String> = mapOf(
            "book_authors.book_uuid" to SERVER_ROW,
            "book_collections.book_uuid" to SERVER_ROW,
            "book_creators.book_uuid" to SERVER_ROW,
            "book_narrators.book_uuid" to SERVER_ROW,
            "book_series.book_uuid" to SERVER_ROW,
            "book_tags.book_uuid" to SERVER_ROW,
            "dropbox_files.book_uuid" to SERVER_ROW,
            "media_files.book_uuid" to SERVER_ROW,
            "readalouds.book_uuid" to SERVER_ROW,
            "book_length.book_uuid" to MERGE,
            "book_link_decisions.pair_key" to MERGE + " (mergeLibraryCopyLinks)",
            "book_link_members.member_key" to MERGE + " (mergeLibraryCopyLinks)",
            "book_override.copy_key" to MERGE,
            "cast_chapter.book_id" to MERGE + " (mergeCastRows)",
            "cast_character.book_id" to MERGE + " (mergeCastRows)",
            "cast_quote.book_id" to MERGE + " (mergeCastRows)",
            "catalogue_acquisitions.library_book_id" to MERGE,
            "catalogue_book_sources.library_book_id" to MERGE,
            "cloud_book_file_state.cloud_book_file_id" to NOT_AN_ID,
            "cloud_book_file_state.library_book_id" to MERGE + " (dropped, rebuilt by sync)",
            "cloud_content_notice.library_book_id" to MERGE,
            "cloud_file_transfers.cloud_book_file_id" to NOT_AN_ID,
            "cloud_file_transfers.library_book_id" to MERGE,
            "copy_job.source_key" to MERGE,
            "copy_job.target_key" to MERGE,
            "device_files.library_book_id" to MERGE,
            "favorites.book_uuid" to MERGE,
            "library_audio_tracks.library_book_id" to MERGE,
            "library_books.library_book_id" to "the book itself: renamed by renameLibraryBookRows",
            "library_import_journal.library_book_id" to "an import in progress: a rename and a merge take LibraryImportLock, so none runs inside an import (QA-BUG-0556)",
            "library_import_journal.library_path" to NOT_AN_ID,
            "linked_copy_writes.source_key" to MERGE,
            "linked_copy_writes.target_book_uuid" to MERGE,
            "linked_copy_writes.target_key" to MERGE,
            "pen_strokes.book_uuid" to MERGE,
            "position.book_time_ms" to NOT_AN_ID,
            "position.book_uuid" to MERGE,
            "position.ebook_location_raw" to NOT_AN_ID,
            "position.library_book_id" to MERGE,
            "prepare_activity.book_id" to MERGE,
            "reading_session.book_title" to NOT_AN_ID,
            "reading_session.book_type" to NOT_AN_ID,
            "reading_session.book_uuid" to MERGE,
            "readwise_sent.book_key" to MERGE,
            "recap_cloud_cursor.book_id" to MERGE,
            "remote_position.book_time_ms" to NOT_AN_ID,
            "remote_position.book_uuid" to MERGE,
            "remote_position.ebook_location_raw" to NOT_AN_ID,
            "remote_position.library_book_id" to MERGE,
            "saved_items.book_author" to NOT_AN_ID,
            "saved_items.book_key" to MERGE,
            "saved_items.book_title" to NOT_AN_ID,
            "saved_items.book_uuid" to MERGE,
            "session_recap.book_uuid" to MERGE,
            "session_recap.cloud_book_id" to MERGE,
            "synced_reading.book_uuid" to MERGE,
            "tts_auto_prepare_skips.book_id" to MERGE,
            "tts_auto_prepare_summary.book_id" to MERGE,
            "tts_device_voice_chapter_history.book_id" to MERGE,
            "tts_preparation_jobs.book_id" to MERGE,
            "user_book_tag.book_uuid" to MERGE,
            "user_shelf_book.book_uuid" to MERGE,
        )
    }
}
