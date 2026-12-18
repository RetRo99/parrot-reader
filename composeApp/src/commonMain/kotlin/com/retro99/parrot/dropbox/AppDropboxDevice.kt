package com.retro99.parrot.dropbox

import com.github.michaelbull.result.get
import com.retro99.books.data.EpubMetadataExtractor
import com.retro99.books.data.fileTitle
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.linkedCopyIds
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.usecase.ForgetReadAloudPlaceUseCase
import com.retro99.base.result.AppResult
import com.retro99.reader.data.source.EbookFileDownloader
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.server.dropbox.DropboxDevice
import com.retro99.server.dropbox.DropboxFileMetadata
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The Dropbox shelf's view of this device, over the reader's own files: a Dropbox book is downloaded
 * like any server ebook, under its uuid, so its copy is whatever the reader cache holds for that uuid.
 */
// Every dependency is Lazy: the downloader needs the network clients, whose Dropbox factory needs this
// shelf's tokens, and none of the rest should be built (or need an Android Context) until a book is used.
@Single(binds = [DropboxDevice::class])
class AppDropboxDevice(
    @Provided downloaderSource: Lazy<EbookFileDownloader>,
    @Provided extractorSource: Lazy<EpubMetadataExtractor>,
    @Provided coversSource: Lazy<BookFileTransferFileStore>,
    @Provided preparedAudioSource: Lazy<PreparedAudioStorage>,
    @Provided forgetSource: Lazy<ForgetReadAloudPlaceUseCase>,
    @Provided linksSource: Lazy<BookLinksRepository>,
) : DropboxDevice {
    private val downloader by downloaderSource
    private val extractor by extractorSource
    private val covers by coversSource
    private val preparedAudio by preparedAudioSource
    private val forgetReadAloudPlace by forgetSource
    private val bookLinks by linksSource

    override fun copyPath(bookUuid: String): String? = downloader.getCachedEbookPath(bookUuid, BookType.EBOOK)

    // Not through BookDownloadManager: it does nothing for a book that is already cached. The downloader
    // writes beside the copy and moves over it only when whole, so a failed update keeps the old file.
    override suspend fun fetch(serverId: String, bookUuid: String, filePath: String): AppResult<String> =
        downloader.downloadEbook(filePath, bookUuid, BookType.EBOOK, serverId)

    // The update saved the new file under its own kind's name (.pdf over .epub): the old file would be found first.
    override suspend fun discardCopyFile(path: String) {
        runCatching { deleteFile(path) }
    }

    override suspend fun metadata(bookUuid: String, path: String): DropboxFileMetadata? {
        val meta = extractor.extractMetadata(path).get() ?: return null
        val cover = meta.coverBytes?.let { bytes -> runCatching { covers.writeCover(bookUuid, bytes) }.getOrNull() }
        return DropboxFileMetadata(
            // A file that names no title (most PDFs) keeps the book's file-name title.
            title = fileTitle(meta.title, path),
            authors = listOfNotNull(meta.author?.takeIf { it.isNotBlank() }),
            description = meta.description?.takeIf { it.isNotBlank() },
            coverUrl = cover?.let(::dropboxCoverAddress),
        )
    }

    override suspend fun forgetPreparedAudio(bookUuid: String) {
        preparedAudio.stopPreparing(bookUuid)
        preparedAudio.deleteBook(bookUuid)
        val copyIds = bookLinks.linkedCopyIds(CopyKey(CopySource.Storyteller, bookUuid))
        forgetReadAloudPlace(bookUuid, copyIds = copyIds)
    }

    override suspend fun saveCover(bookUuid: String, bytes: ByteArray): String? =
        runCatching { keepCoverPicture(covers, bookUuid, bytes) }.getOrNull()?.let(::dropboxCoverAddress)

    override suspend fun removeCover(bookUuid: String) {
        runCatching { deleteFile(covers.coverPath(bookUuid)) }
    }

    override suspend fun removeCopy(bookUuid: String) {
        // The cover a Range read or a download saved belongs to the Dropbox data too.
        removeCover(bookUuid)
        copyPath(bookUuid)?.let { deleteFile(it) }
        preparedAudio.stopPreparing(bookUuid)
        preparedAudio.deleteBook(bookUuid)
    }
}

/** The address the shelf loads a saved cover by: a phone's file path becomes a file:// address; the web's address (it has a scheme) stays. */
internal fun dropboxCoverAddress(path: String): String = if ("://" in path) path else "file://$path"
