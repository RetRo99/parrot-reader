package com.retro99.reader.ui.align

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import com.github.michaelbull.result.getOr
import com.retro99.books.domain.FileImportManager
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.DeleteBookFromDeviceUseCase
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.epub.implementation.narration.narrationBookLanguage
import com.retro99.reader.ui.playback.NotificationPermissionHandler
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.io.File

/** The ebook of a library book as the pairing needs it. [english]: the model is English only; an unknown language counts as English. */
class PairEbook(val path: String, val title: String, val english: Boolean, val bytes: Long)

class PairAudioTrack(val path: String, val name: String, val mediaType: String, val durationMs: Long, val bytes: Long)

/** The audiobook of a library book: its files in play order. */
class PairAudio(val title: String, val tracks: List<PairAudioTrack>) {
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
    val bytes: Long get() = tracks.sumOf { it.bytes }
}

/** What the pairer reads from and does to the library. */
interface PairLibrary {
    /** The ebook file on this phone, or null when the book has none. */
    suspend fun ebook(libraryBookId: String): PairEbook?

    /** The audiobook files on this phone, or null when the book has none. */
    suspend fun audio(libraryBookId: String): PairAudio?

    /** Adds the narrated EPUB to the library (a copy; the file stays); the new book's id, or null when the import failed. */
    suspend fun importEdition(file: File): String?

    suspend fun delete(libraryBookId: String)

    suspend fun exists(libraryBookId: String): Boolean

    /** True only when the book is gone for good: no row, or a row outside the trash with no file. A book in the trash (restorable) is not gone. */
    suspend fun gone(libraryBookId: String): Boolean
}

@Single(binds = [PairLibrary::class])
class DevicePairLibrary(
    private val deviceFiles: DeviceFilesDatabase,
    private val tracks: LibraryAudioTracksDatabase,
    private val books: LibraryBooksDatabase,
    private val importer: FileImportManager,
    private val delete: DeleteBookFromDeviceUseCase,
) : PairLibrary {
    override suspend fun ebook(libraryBookId: String): PairEbook? = withContext(Dispatchers.IO) {
        val book = books.getLibraryBookById(libraryBookId)?.takeIf { it.deletedAt == null } ?: return@withContext null
        val file = deviceFiles.getDeviceFile(libraryBookId, BookType.EBOOK.value)?.let { File(it.filePath) }?.takeIf { it.isFile } ?: return@withContext null
        val language = runCatching { narrationBookLanguage(file) }.getOrNull()
        PairEbook(file.path, book.title, language == null || language.lowercase().startsWith("en"), file.length())
    }

    override suspend fun audio(libraryBookId: String): PairAudio? = withContext(Dispatchers.IO) {
        val book = books.getLibraryBookById(libraryBookId)?.takeIf { it.deletedAt == null } ?: return@withContext null
        val folder = deviceFiles.getDeviceFile(libraryBookId, BookType.AUDIOBOOK.value)?.filePath ?: return@withContext null
        val rows = tracks.getTracks(libraryBookId).sortedBy { it.trackIndex }
        val files = rows.map { File(folder, it.fileName) }
        if (rows.isEmpty() || files.any { !it.isFile }) return@withContext null
        PairAudio(
            book.title,
            rows.mapIndexed { i, row ->
                PairAudioTrack(files[i].path, row.fileName, mediaTypeOf(row.fileName), row.durationMs ?: measureMs(files[i]), files[i].length())
            },
        )
    }

    override suspend fun importEdition(file: File): String? =
        importer.importEpubFile(PlatformFile(file)).getOr(null)?.libraryBookId

    override suspend fun delete(libraryBookId: String) {
        delete(libraryBookId, libraryBookId)
    }

    override suspend fun exists(libraryBookId: String): Boolean = withContext(Dispatchers.IO) {
        val book = books.getLibraryBookById(libraryBookId)
        val file = editionFile { deviceFiles.getDeviceFile(libraryBookId, it.value)?.filePath }
        editionOnShelf(book != null, book?.deletedAt != null, file)
    }

    override suspend fun gone(libraryBookId: String): Boolean = withContext(Dispatchers.IO) {
        val book = books.getLibraryBookById(libraryBookId)
        editionLost(book != null, book?.deletedAt != null, editionFile { deviceFiles.getDeviceFile(libraryBookId, it.value)?.filePath })
    }

    private fun measureMs(file: File): Long = runCatching {
        MediaMetadataRetriever().use { it.setDataSource(file.path); it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() }
    }.getOrNull() ?: 0L
}

/** `.m4b` and `.m4a` are MP4 audio; anything else the importer let in is taken for MP3. */
internal fun mediaTypeOf(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
    "m4b", "m4a", "mp4" -> "audio/mp4"
    "ogg", "oga", "opus" -> "audio/ogg"
    "flac" -> "audio/flac"
    "wav" -> "audio/wav"
    else -> "audio/mpeg"
}

/** What the pairer asks of the phone itself. */
interface PairPlatform {
    /** Asks for the notification permission (the system dialog) and answers whether the person allowed it. */
    suspend fun askNotifications(): Boolean

    /** Starts the foreground service that keeps the job alive and shows its notification. */
    fun startService()
}

@Single(binds = [PairPlatform::class])
class AndroidPairPlatform(@Provided private val context: Context, private val permission: NotificationPermissionHandler) : PairPlatform {
    override suspend fun askNotifications(): Boolean = permission.ensurePermission()

    // A start refused for the background leaves the job running without a notification: it ends with the process.
    override fun startService() {
        runCatching { context.startForegroundService(Intent(context, AlignForegroundService::class.java)) }
    }
}

/** The file of a narrated edition: stored as a read-aloud file, an ebook file counts too. [pathOf] answers the stored path of a book type, or null. */
internal suspend fun editionFile(pathOf: suspend (BookType) -> String?): File? =
    listOf(BookType.READALOUD, BookType.EBOOK).firstNotNullOfOrNull { type -> pathOf(type) }?.let { File(it) }

/** True when the narrated edition is still a book the reader can open: known, not deleted and with its file on the phone. */
internal fun editionOnShelf(known: Boolean, deleted: Boolean, file: File?): Boolean = known && !deleted && file?.isFile == true

/** True when the pairing's record can go: no row at all, or a row that is not in the trash and has no file. A trashed book is restorable, so it stays. */
internal fun editionLost(known: Boolean, deleted: Boolean, file: File?): Boolean = !known || (!deleted && file?.isFile != true)
