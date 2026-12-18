package com.retro99.cloudaccount.data

import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BookFileDeletionTransport
import com.retro99.books.domain.PreparedAudioBackupHold
import com.retro99.books.domain.PreparedAudioBackupSwitch
import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.cloudaccount.domain.CloudPreparedAudioBook
import com.retro99.cloudaccount.domain.CloudPreparedAudioRepository
import com.retro99.database.api.library.LibraryBooksDatabase
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The owner's rows the list needs, one page or one chunk at a time (PostgREST returns at most max_rows). */
internal interface PreparedAudioCloudRows {
    /** The owner's prepared-audio rows (RLS owner select) in [from]..[to], ordered by id; [bookId] narrows to one book. */
    suspend fun audioRows(from: Long, to: Long, bookId: String? = null): List<CloudFileRow>

    /** Of [bookIds], those with an available non-audio file, in [from]..[to] of the matching rows. */
    suspend fun booksWithAvailableFile(bookIds: List<String>, from: Long, to: Long): List<String>

    suspend fun titles(bookIds: List<String>): Map<String, String>
}

@Single(binds = [PreparedAudioCloudRows::class])
internal class SupabasePreparedAudioCloudRows(
    @Provided private val clientProvider: SupabaseClientProvider,
) : PreparedAudioCloudRows {
    override suspend fun audioRows(from: Long, to: Long, bookId: String?): List<CloudFileRow> =
        clientProvider.client.from("cloud_book_files")
            .select(Columns.list("id", "cloud_book_id", "media_type", "status", "size_bytes", "orphan_object_counted", "orphan_object_bytes")) {
                filter {
                    eq("media_type", PREPARED_AUDIO_MEDIA_TYPE)
                    if (bookId != null) eq("cloud_book_id", bookId)
                }
                order("id", Order.ASCENDING)
                range(from, to)
            }
            .decodeList<CloudFileRow>()

    override suspend fun booksWithAvailableFile(bookIds: List<String>, from: Long, to: Long): List<String> =
        clientProvider.client.from("cloud_book_files")
            .select(Columns.list("id", "cloud_book_id")) {
                filter {
                    neq("media_type", PREPARED_AUDIO_MEDIA_TYPE)
                    eq("status", "available")
                    isIn("cloud_book_id", bookIds)
                }
                order("id", Order.ASCENDING)
                range(from, to)
            }
            .decodeList<CloudBookIdRow>()
            .map { it.cloudBookId }

    override suspend fun titles(bookIds: List<String>): Map<String, String> =
        clientProvider.client.from("cloud_books")
            .select(Columns.list("id", "title")) { filter { isIn("id", bookIds) } }
            .decodeList<CloudBookTitleRow>()
            .associate { it.id to it.title }
}

/** Reads the owner's prepared audio under RLS (cloud_book_files and cloud_books owner-select policies). */
@Single(binds = [CloudPreparedAudioRepository::class])
internal class SupabaseCloudPreparedAudioRepository(
    private val rows: PreparedAudioCloudRows,
    @Provided private val libraryBooks: LibraryBooksDatabase,
    @Provided private val deletionTransports: List<BookFileDeletionTransport>,
    private val backupSwitch: PreparedAudioBackupSwitch,
    /** The prepared-audio backup; none where this device backs no audio up. */
    @Provided private val backupHold: PreparedAudioBackupHold? = null,
) : CloudPreparedAudioRepository {
    override suspend fun list(): List<CloudPreparedAudioBook> {
        val audio = allPages { from, to -> rows.audioRows(from, to) }
        val bookIds = audio.map { it.cloudBookId }.distinct()
        if (bookIds.isEmpty()) return emptyList()
        val chunks = bookIds.chunked(IDS_PER_REQUEST)
        val live = chunks.flatMapTo(HashSet()) { ids -> allPages { from, to -> rows.booksWithAvailableFile(ids, from, to) } }
        val titles = chunks.fold(emptyMap<String, String>()) { all, ids -> all + rows.titles(ids) }
        // The cloud book id is the library book id.
        val covers = bookIds.mapNotNull { id -> libraryBooks.getLibraryBookById(id)?.coverPath?.let { id to it } }.toMap()
        return groupPreparedAudio(audio, titles, covers, live)
    }

    override suspend fun deleteBookAudio(book: CloudPreparedAudioBook) {
        // First, and on the server: every device's backup then refuses the book's audio. If it
        // fails nothing is deleted, and the caller shows the delete as failed.
        backupSwitch.setBackupOff(book.cloudBookId, off = true)
        // Then this device's own queue, so it does not pack and send what the server would refuse.
        backupHold?.holdBook(book.cloudBookId)
        // What the server holds now, not what the screen last read: an upload that just finished
        // goes too, and ids an earlier partial delete removed are not asked again.
        val now = groupPreparedAudio(allPages { from, to -> rows.audioRows(from, to, book.cloudBookId) }, emptyMap(), emptyMap())
            .singleOrNull() ?: return
        // ParrotCloudBookFileDeletionTransport: delete_book_file, the Storage delete, complete_book_file_deletion.
        val transport = deletionTransports.first { it.serverId == PARROT_CLOUD_SERVER_ID }
        deletePreparedAudioFiles(now, transport::delete)
    }

    private companion object {
        /** supabase/config.toml max_rows; a shorter page is the last. */
        const val PAGE_SIZE = 1_000
        /** Book ids per `in` filter, which travels in the URL. */
        const val IDS_PER_REQUEST = 100

        suspend fun <T> allPages(page: suspend (from: Long, to: Long) -> List<T>): List<T> {
            val all = mutableListOf<T>()
            while (true) {
                val next = page(all.size.toLong(), all.size + PAGE_SIZE - 1L)
                all += next
                if (next.size < PAGE_SIZE) return all
            }
        }
    }
}

@Serializable
private data class CloudBookTitleRow(val id: String, val title: String)

@Serializable
private data class CloudBookIdRow(val id: String, @SerialName("cloud_book_id") val cloudBookId: String)
