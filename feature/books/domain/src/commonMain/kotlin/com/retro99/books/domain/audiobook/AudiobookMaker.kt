package com.retro99.books.domain.audiobook

import kotlinx.coroutines.flow.StateFlow

/**
 * "Turn this book into an audiobook": reads the whole ebook with the selected read-aloud voice into one
 * `.m4b`. Android implements it; where there is none (web, iPhone for now) the book page hides the control.
 */
interface AudiobookMaker {
    val progress: StateFlow<AudiobookMakeProgress>

    /** Null when the book's file is not on this device. */
    suspend fun estimate(bookId: String, serverId: String?): AudiobookEstimate?

    /** The folders of the server's book libraries; null when the server cannot be asked. */
    suspend fun uploadFolders(serverId: String): List<AudiobookUploadFolder>?

    /** False when the account has no upload permission (said plainly), null when the server cannot tell. */
    suspend fun mayUpload(serverId: String): Boolean?

    fun start(request: AudiobookMakeRequest)

    /** Takes up a job for [bookId] that a kill interrupted, if there is one; false when there is none. */
    fun resumePending(bookId: String): Boolean

    fun cancel()
}

data class AudiobookEstimate(
    val chapters: Int,
    val audioMs: Long,
    val sizeBytes: Long,
    val workMs: Long?,
    val voiceName: String?,
    val voiceReady: Boolean = true,
    /** Free space on the device; the file is built there before it goes anywhere, so [enoughSpace] wants twice its size. */
    val freeBytes: Long = Long.MAX_VALUE,
) {
    val enoughSpace: Boolean get() = freeBytes >= sizeBytes * 2
}

data class AudiobookUploadFolder(val libraryId: String, val folderId: String, val folderPath: String, val libraryName: String)

sealed interface AudiobookOutput {
    data object SaveToDevice : AudiobookOutput
    data object Share : AudiobookOutput
    data class Upload(val serverId: String, val folder: AudiobookUploadFolder) : AudiobookOutput
}

data class AudiobookMakeRequest(
    val bookId: String,
    val serverId: String?,
    val title: String,
    val authors: List<String>,
    val coverUrl: String?,
    val output: AudiobookOutput,
)

enum class AudiobookStep { Preparing, Joining, Saving, Uploading }

enum class AudiobookFailure { BookNotOnDevice, NoAudio, NoUploadPermission, ServerUnreachable, Failed }

sealed interface AudiobookMakeProgress {
    data object Idle : AudiobookMakeProgress

    /** [done] of [total] chapters, or bytes while uploading. */
    data class Working(val bookId: String, val step: AudiobookStep, val done: Long, val total: Long) : AudiobookMakeProgress

    /** [where] says where it went: a path under Downloads, or the server's name. */
    data class Done(val bookId: String, val output: AudiobookOutput, val where: String) : AudiobookMakeProgress

    data class Failed(val bookId: String, val reason: AudiobookFailure) : AudiobookMakeProgress
}
