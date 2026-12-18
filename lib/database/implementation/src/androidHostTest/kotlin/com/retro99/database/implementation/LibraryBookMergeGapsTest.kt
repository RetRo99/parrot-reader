package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import com.retro99.database.implementation.dao.sync.enqueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The per-book tables the merge used to leave behind with the merged-away book's id. */
class LibraryBookMergeGapsTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AppDatabase

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
        database.upsertLibraryBookRow(LibraryBookEntity(libraryBookId = FROM, title = "From", addedAt = "2026-09-30T00:00:00Z"))
        database.upsertLibraryBookRow(LibraryBookEntity(libraryBookId = INTO, title = "Into", addedAt = "2026-09-30T00:00:00Z"))
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `merge moves the yearly goal marks`() {
        sql("INSERT INTO synced_reading(book_uuid, year, progression, reached_at) VALUES ('$FROM', 2026, 0.5, 10)")

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf(INTO), column("SELECT book_uuid FROM synced_reading"))
    }

    @Test
    fun `merge moves the recap cursor and keeps the survivor's own`() {
        sql("INSERT INTO recap_cloud_cursor(account_id, book_id, cursor) VALUES ('a', '$FROM', 7), ('b', '$FROM', 3), ('b', '$INTO', 9)")

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf("a:$INTO:7", "b:$INTO:9"), column("SELECT account_id || ':' || book_id || ':' || cursor FROM recap_cloud_cursor ORDER BY account_id"))
    }

    @Test
    fun `merge points a recap's cloud book at the survivor`() {
        sql(
            "INSERT INTO session_recap(session_id, server_id, book_uuid, status, created_at, updated_at, cloud_book_id) " +
                "VALUES ('s1', 'local', '$FROM', 'ready', 1, 1, '$FROM')",
        )

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf("$INTO:$INTO"), column("SELECT book_uuid || ':' || cloud_book_id FROM session_recap"))
    }

    @Test
    fun `merge moves prepare activity and clears its server revision`() {
        sql(
            "INSERT INTO prepare_activity(device_id, book_id, server_id, chapter_href, last_active_at, remote_revision) " +
                "VALUES ('d1', '$FROM', 'local', 'c1.xhtml', 1, 4)",
        )

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf("$INTO:null"), column("SELECT book_id || ':' || ifnull(remote_revision, 'null') FROM prepare_activity"))
    }

    @Test
    fun `merge moves the read aloud history skips jobs and the summary`() {
        sql(
            "INSERT INTO tts_device_voice_chapter_history(book_id, server_id, chapter_href, last_heard_at, last_sentence_index, " +
                "voice_kind, rate_hundredths, pitch_hundredths, sentence_count, content_fingerprint, heard_sentence_indices) " +
                "VALUES ('$FROM', 'local', 'c1', 1, 2, 'system', 100, 100, 5, 'f', '[]'), ('$INTO', 'local', 'c1', 9, 4, 'system', 100, 100, 5, 'f', '[]')",
        )
        sql("INSERT INTO tts_auto_prepare_skips(book_id, server_id, chapter_href, checkpoint_at) VALUES ('$FROM', 'local', 'c2', 1)")
        sql(
            "INSERT INTO tts_preparation_jobs(job_id, book_id, server_id, chapter_href, rate_hundredths, pitch_hundredths, " +
                "voice_kind, origin, sequence, status, extraction_version, created_at, updated_at) " +
                "VALUES ('j1', '$FROM', 'local', 'c3', 100, 100, 'system', 'manual', 1, 'queued', 1, 1, 1)",
        )
        sql("INSERT INTO tts_auto_prepare_summary(profile_id, book_id) VALUES ('p1', '$FROM')")

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf("$INTO:c1:4"), column("SELECT book_id || ':' || chapter_href || ':' || last_sentence_index FROM tts_device_voice_chapter_history"))
        assertEquals(listOf(INTO), column("SELECT book_id FROM tts_auto_prepare_skips"))
        assertEquals(listOf(INTO), column("SELECT book_id FROM tts_preparation_jobs"))
        assertEquals(listOf(INTO), column("SELECT book_id FROM tts_auto_prepare_summary"))
    }

    @Test
    fun `merge moves a measured book length only when the survivor has none`() {
        sql("INSERT INTO book_length(book_uuid, words, measured_at) VALUES ('$FROM', 100, 1)")

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf("$INTO:100"), column("SELECT book_uuid || ':' || words FROM book_length"))
    }

    @Test
    fun `merge moves a content notice`() {
        sql("INSERT INTO cloud_content_notice(id, library_book_id, outcome, created_at, revision) VALUES ('n1', '$FROM', 'x', 'now', 1)")

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf(INTO), column("SELECT library_book_id FROM cloud_content_notice"))
    }

    @Test
    fun `merge moves readwise sent marks`() {
        sql("INSERT INTO readwise_sent(highlight_id, book_key, sent_at) VALUES ('h1', 'library:$FROM', 1)")

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf("library:$INTO"), column("SELECT book_key FROM readwise_sent"))
    }

    @Test
    fun `merge points a running copy job at the survivor`() {
        sql(
            "INSERT INTO copy_job(job_id, source_key, source_server_id, source_file_path, media_type, title, local_profile_id, target_key, state, created_at, updated_at) " +
                "VALUES ('j1', 'library:$FROM', 'local', '/f', 'ebook', 'T', 'p', 'library:$FROM', 'running', 1, 1)",
        )

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf("library:$INTO:library:$INTO"), column("SELECT source_key || ':' || target_key FROM copy_job"))
    }

    @Test
    fun `merge rewrites a queued id that holds the book id inside it`() {
        database.syncOutboxQueries.enqueue(
            SyncOutboxEntry.new(
                entityType = SyncOutboxEntry.ENTITY_TYPE_USER_SHELF_BOOK,
                entityId = "shelf-1:$FROM",
                operation = SyncOutboxEntry.OPERATION_UPSERT,
                payload = """{"shelf_id":"shelf-1","book_uuid":"$FROM"}""",
            ),
        )

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(listOf("shelf-1:$INTO"), column("SELECT entity_id FROM sync_outbox"))
    }

    @Test
    fun `merge queues only the decisions Parrot Cloud accepts`() {
        sql("INSERT INTO book_link_decisions(pair_key, decision, decided_at) VALUES ('epub:x|library:$FROM', 'unlinked', '2026-10-01T00:00:00Z'), ('epub:y|library:$FROM', 'auto', '2026-10-01T00:00:00Z'), ('epub:z|library:$FROM', 'never', '2026-10-01T00:00:00Z')")

        database.mergeLibraryBookRows(FROM, INTO)

        assertEquals(
            listOf("epub:z|library:$INTO"),
            column("SELECT entity_id FROM sync_outbox WHERE entity_type = '${SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION}'"),
        )
        assertEquals(3, column("SELECT pair_key FROM book_link_decisions").size)
    }

    private fun sql(statement: String) {
        driver.execute(null, statement, 0)
    }

    private fun column(statement: String): List<String> {
        val rows = mutableListOf<String>()
        driver.executeQuery(
            identifier = null,
            sql = statement,
            mapper = { cursor ->
                while (cursor.next().value) rows += cursor.getString(0) ?: "null"
                app.cash.sqldelight.db.QueryResult.Unit
            },
            parameters = 0,
        )
        return rows
    }

    private companion object {
        const val FROM = "11111111-1111-4111-8111-111111111111"
        const val INTO = "22222222-2222-4222-8222-222222222222"
    }
}
