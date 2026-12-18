package com.retro99.reader.data.source

import com.retro99.books.domain.ServerDownload
import com.retro99.books.domain.ServerDownloadFiles
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.audio.audioTrackFileOrder
import com.retro99.reader.domain.tts.PreparedAudioStorage
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The reader cache's downloads, for keeping them when their server is removed (QA-BUG-0187). */
@Single(binds = [ServerDownloadFiles::class])
internal class ReaderServerDownloadFiles(
    @Provided private val files: EbookFileDownloader,
    @Provided private val preparedAudioSource: Lazy<PreparedAudioStorage>,
) : ServerDownloadFiles {
    override fun delete(bookUuid: String, type: BookType): Boolean = files.deleteEbookCache(bookUuid, type)

    override suspend fun deletePreparedAudio(bookUuid: String) {
        // As a Dropbox copy's removal does (AppDropboxDevice.removeCopy).
        preparedAudioSource.value.stopPreparing(bookUuid)
        preparedAudioSource.value.deleteBook(bookUuid)
    }

    override fun downloaded(bookUuid: String, type: BookType, downloadRecord: String?): ServerDownload? {
        val path = files.getCachedEbookPath(bookUuid, type) ?: return null
        if (type != BookType.AUDIOBOOK) return ServerDownload(path)
        // The player's own order, so track 1 here is track 1 there.
        return ServerDownload(path, listTrackNames(path).sortedWith(audioTrackFileOrder), expectedTrackCount(downloadRecord))
    }
}

/** How many files a download record names: one per track for a multi-file audiobook; null when it names one file (a zip). */
internal fun expectedTrackCount(downloadRecord: String?): Int? =
    downloadRecord?.takeIf { it.isMultiFileDownload() }?.multiFilePaths()?.size

/** The file names in an audiobook's download folder. */
internal expect fun listTrackNames(folder: String): List<String>
