package com.retro99.cloudaccount.data

import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BookFileDeletionTransport
import com.retro99.books.domain.PreparedAudioBackupHold
import com.retro99.books.domain.PreparedAudioBackupSwitch
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SupabaseCloudPreparedAudioRepositoryTest {
    /** The server as PostgREST shows it: at most [MAX_ROWS] rows per request, whatever range is asked. */
    private class FakeRows(private val files: List<CloudFileRow>) : PreparedAudioCloudRows {
        var audioPages = 0
        var livenessRequests = 0
        val askedBooks = mutableListOf<String?>()

        override suspend fun audioRows(from: Long, to: Long, bookId: String?): List<CloudFileRow> {
            audioPages++
            askedBooks += bookId
            return files.filter { it.mediaType == PREPARED_AUDIO_MEDIA_TYPE && (bookId == null || it.cloudBookId == bookId) }
                .sortedBy { it.id }.page(from, to)
        }

        override suspend fun booksWithAvailableFile(bookIds: List<String>, from: Long, to: Long): List<String> {
            livenessRequests++
            check(bookIds.size <= 100) { "one request names ${bookIds.size} books" }
            return files.filter { it.mediaType != PREPARED_AUDIO_MEDIA_TYPE && it.status == "available" && it.cloudBookId in bookIds }
                .sortedBy { it.id }.page(from, to).map { it.cloudBookId }
        }

        override suspend fun titles(bookIds: List<String>): Map<String, String> {
            check(bookIds.size <= 100) { "one request names ${bookIds.size} books" }
            return bookIds.associateWith { "Title $it" }
        }

        private fun <T> List<T>.page(from: Long, to: Long): List<T> =
            drop(from.toInt()).take(minOf(to - from + 1, MAX_ROWS.toLong()).toInt())
    }

    private class RecordingTransport(private val log: MutableList<String>) : BookFileDeletionTransport {
        override val serverId = PARROT_CLOUD_SERVER_ID
        override suspend fun delete(cloudBookFileId: String) { log += "delete:$cloudBookFileId" }
    }

    private class RecordingHold(private val log: MutableList<String>) : PreparedAudioBackupHold {
        override suspend fun holdBook(libraryBookId: String) { log += "hold:$libraryBookId" }
    }

    private class RecordingSwitch(private val log: MutableList<String>, private val fails: Boolean = false) : PreparedAudioBackupSwitch {
        override suspend fun setBackupOff(cloudBookId: String, off: Boolean): Boolean {
            if (fails) error("offline")
            log += "backupOff:$cloudBookId:$off"
            return false
        }
    }

    private object NoBooks : LibraryBooksDatabase {
        override suspend fun upsertLibraryBook(book: LibraryBookEntity) = error("unused")
        override fun observeLibraryBooks(): Flow<List<LibraryBookEntity>> = error("unused")
        override suspend fun getLibraryBookById(libraryBookId: String): LibraryBookEntity? = null
        override suspend fun findLibraryBookBySourceHash(algorithm: String, hash: String): LibraryBookEntity? = null
        override suspend fun countLibraryBooksWithDeviceFiles() = 0
        override suspend fun updateLastOpenedAt(libraryBookId: String, lastOpenedAt: String) = Unit
        override suspend fun insertImportedBook(book: LibraryBookEntity, file: DeviceFileEntity, outboxEntry: SyncOutboxEntry) = Unit
        override suspend fun deleteBookFromDevice(libraryBookId: String) = Unit
    }

    private fun audio(id: String, book: String, bytes: Long, status: String = "available") =
        CloudFileRow(id, book, PREPARED_AUDIO_MEDIA_TYPE, status, bytes)

    private fun epub(book: String) = CloudFileRow("epub-$book", book, "epub", "available", 1_000)

    private fun repository(rows: PreparedAudioCloudRows, log: MutableList<String> = mutableListOf(), switchFails: Boolean = false) =
        SupabaseCloudPreparedAudioRepository(rows, NoBooks, listOf(RecordingTransport(log)), RecordingSwitch(log, switchFails), RecordingHold(log))

    @Test
    fun `the list reads every page and keeps the totals right`() = runTest {
        // 2500 chapters over 150 books: three pages of audio, and liveness asked in chunks.
        val files = (0 until 2_500).map { audio("a${it.toString().padStart(5, '0')}", "book-${it % 150}", 10) } +
            (0 until 150).filter { it % 2 == 0 }.map { epub("book-$it") }
        val rows = FakeRows(files)

        val books = repository(rows).list()

        assertEquals(150, books.size)
        assertEquals(25_000, books.sumOf { it.bytes })
        assertEquals(2_500, books.sumOf { it.chapterCount })
        assertEquals(75, books.count { it.bookInCloud })
        assertTrue(rows.audioPages >= 3, "audio pages read: ${rows.audioPages}")
        assertTrue(rows.livenessRequests >= 2, "liveness requests: ${rows.livenessRequests}")
        assertEquals("Title book-0", books.first { it.cloudBookId == "book-0" }.title)
    }

    @Test
    fun `deleteBookAudio holds the backup and then hands exactly the book's deletable ids to the transport`() = runTest {
        val rows = FakeRows(
            listOf(
                epub("b"), audio("b1", "b", 10), audio("b2", "b", 20), audio("b3", "b", 5, status = "deleting"),
                audio("b4", "b", 5, status = "upload_failed"), epub("other"), audio("o1", "other", 10),
            ),
        )
        val log = mutableListOf<String>()
        val repository = repository(rows, log)
        val book = repository.list().first { it.cloudBookId == "b" }

        repository.deleteBookAudio(book)

        assertEquals(listOf("backupOff:b:true", "hold:b", "delete:b1", "delete:b2"), log)
    }

    @Test
    fun `deleteBookAudio deletes what the server holds now and not what the screen last read`() = runTest {
        // The screen read b1 and b2; since then b1 went (an earlier partial delete) and b5 finished uploading.
        val book = com.retro99.cloudaccount.domain.CloudPreparedAudioBook("b", "B", null, 2, 30, true, listOf("b1", "b2"), 30)
        val rows = FakeRows(listOf(epub("b"), audio("b2", "b", 20), audio("b5", "b", 7)))
        val log = mutableListOf<String>()

        repository(rows, log).deleteBookAudio(book)

        assertEquals(listOf("backupOff:b:true", "hold:b", "delete:b2", "delete:b5"), log)
        assertEquals(listOf<String?>("b"), rows.askedBooks)
    }

    @Test
    fun `deleteBookAudio deletes nothing when the server flag cannot be set`() = runTest {
        val rows = FakeRows(listOf(epub("b"), audio("b1", "b", 10)))
        val log = mutableListOf<String>()
        val repository = repository(rows, log, switchFails = true)
        val book = repository.list().first()

        assertFailsWith<IllegalStateException> { repository.deleteBookAudio(book) }

        assertEquals(emptyList(), log)
    }

    private companion object {
        const val MAX_ROWS = 1_000
    }
}
