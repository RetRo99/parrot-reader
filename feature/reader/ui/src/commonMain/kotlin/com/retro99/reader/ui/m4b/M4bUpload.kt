package com.retro99.reader.ui.m4b

import com.retro99.books.domain.audiobook.AudiobookFailure
import com.retro99.server.api.AudiobookshelfBookUploader
import com.retro99.server.api.AudiobookshelfUploadFailure
import com.retro99.server.api.AudiobookshelfUploadFile
import com.retro99.server.api.AudiobookshelfUploadFolder
import com.retro99.server.api.DetailsEditPermission

/**
 * Sends the finished file to Audiobookshelf's `POST /api/upload`. Asks the account's upload permission first and
 * refuses (nothing sent) when it is missing, so the person is told why instead of getting a 403 at the end.
 * Null is success.
 */
suspend fun uploadM4b(
    uploader: AudiobookshelfBookUploader,
    serverId: String,
    folder: AudiobookshelfUploadFolder,
    title: String,
    authors: List<String>,
    path: String,
    onProgress: suspend (sentBytes: Long) -> Unit,
): AudiobookFailure? {
    if (m4bUploadRefused(uploader.addPermission(serverId))) return AudiobookFailure.NoUploadPermission
    val failure = uploader.upload(
        serverId, folder, title, authors, AudiobookshelfUploadFile(path, m4bFileName(title)), maxBodyBytes = null, onProgress,
    )
    return when (failure) {
        null -> null
        AudiobookshelfUploadFailure.NoPermission -> AudiobookFailure.NoUploadPermission
        AudiobookshelfUploadFailure.Offline -> AudiobookFailure.ServerUnreachable
        else -> AudiobookFailure.Failed
    }
}

/** `Title.m4b`, with what a file name cannot hold taken out. */
fun m4bFileName(title: String): String =
    title.replace(Regex("""[/\\:*?"<>|\u0000-\u001f]"""), " ").replace(Regex("\\s+"), " ").trim().ifEmpty { "Audiobook" }.take(120).trim() + ".m4b"
