package com.retro99.books.domain

import io.github.vinceglb.filekit.PlatformFile

/** The audio formats Parrot's players open (the app's AudioFormat list plus the M4A, AAC, Opus and AIFF spellings). */
val AUDIO_EXTENSIONS: List<String> =
    listOf("mp3", "m4b", "m4a", "mp4", "aac", "opus", "ogg", "oga", "flac", "wav", "aiff", "aif")

val AUDIOBOOK_MEDIA_TYPES = mapOf(
    "mp3" to "audio/mpeg",
    "m4b" to "audio/mp4",
    "m4a" to "audio/mp4",
    "mp4" to "audio/mp4",
    "aac" to "audio/aac",
    "opus" to "audio/ogg",
    "ogg" to "audio/ogg",
    "oga" to "audio/ogg",
    "flac" to "audio/flac",
    "wav" to "audio/wav",
    "aiff" to "audio/aiff",
    "aif" to "audio/aiff",
)

fun isAudioFileName(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS

/** One audiobook an import would add: shown on the confirm sheet before anything is copied. */
data class AudiobookDraft(
    val title: String,
    /** The tracks, in the order they play. */
    val files: List<PlatformFile>,
    val totalBytes: Long,
    /** Each file's path inside the book ("CD 1/01.mp3"), the order when no track has a track number; empty = the file names. */
    val trackPaths: List<String> = emptyList(),
    /** A folder.jpg or cover.jpg beside the tracks, used when no track has art of its own. */
    val coverFile: PlatformFile? = null,
)

/** How far an import is: [bookTitle] is being copied, [doneBytes] of [totalBytes] over all the books. */
data class AudiobookImportProgress(
    val bookTitle: String,
    val doneBytes: Long,
    val totalBytes: Long,
    val bookIndex: Int,
    val bookCount: Int,
    /** All the bytes are copied; the book is being read, hashed and filed, which has no byte count. */
    val finishing: Boolean = false,
)

/** What a folder pick would add; [leftOut] when it was too big to read whole (the rest was skipped). */
data class AudiobookFolderPlan(val drafts: List<AudiobookDraft>, val leftOut: Boolean = false)

sealed interface AudiobookImportOutcome {
    val title: String

    data class Added(override val title: String, val libraryBookId: String) : AudiobookImportOutcome

    /** The same tracks were already in the library. */
    data class AlreadyOnShelf(override val title: String, val libraryBookId: String) : AudiobookImportOutcome
    data class Failed(override val title: String, val noSpace: Boolean = false) : AudiobookImportOutcome
}

/** Adds the user's own audio files and folders to the library as audiobooks. */
interface AudiobookImportManager {
    /** The books [files] (picked together) become: one, or one per album when each file names a different one. */
    suspend fun planPickedFiles(files: List<PlatformFile>): List<AudiobookDraft>

    /** The books in [folder]: its tracks as one, each subfolder with tracks as one more. Nothing is copied. */
    suspend fun planFolder(folder: PlatformFile): AudiobookFolderPlan

    /** Copies each draft in, one after another; one that fails does not stop the others. */
    suspend fun import(drafts: List<AudiobookDraft>, onProgress: (AudiobookImportProgress) -> Unit): List<AudiobookImportOutcome>
}
