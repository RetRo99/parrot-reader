package com.retro99.books.ui.detail

import com.retro99.books.domain.DropboxAudioToGet
import com.retro99.books.domain.DropboxPreparedAudioAvailability
import kotlin.coroutines.cancellation.CancellationException

/** The book page's line "Prepared audio for this book is in your Dropbox." and its Download button. */
class DropboxAudioOnPage(private val port: DropboxPreparedAudioAvailability?) {
    /** Null (no line) without Dropbox on this device, and when the lookup fails: the page stays as it was. */
    suspend fun available(bookId: String, serverId: String?): DropboxAudioToGet? = try {
        port?.audioToGet(bookId, serverId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Downloads, then says what the line should still show (it stays after a failure). */
    suspend fun download(bookId: String, serverId: String?, shown: DropboxAudioToGet): DropboxAudioToGet? {
        try {
            port?.downloadAudio(bookId, serverId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return shown
        }
        return available(bookId, serverId)
    }
}
