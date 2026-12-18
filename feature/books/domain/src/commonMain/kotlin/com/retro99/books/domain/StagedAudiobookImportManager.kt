package com.retro99.books.domain

import com.retro99.base.result.AppResult

/**
 * Adds one staged audio file (an m4b, an mp3...) to the library as an audiobook of its own, the way a
 * catalogue download of a single-file audiobook ends. The file is moved in; the library names the book
 * by its tracks, so the same file again is the same book.
 */
interface StagedAudiobookImportManager {
    /** The exact book and whether it was already on the shelf. [extension] is the file's own: mp3, m4b, ogg, flac. */
    suspend fun importStagedAudiobook(path: String, extension: String, title: String): AppResult<ImportedBookFile>

    /**
     * An audiobook of several staged files ([paths], in play order; each file's extension is its path's). All of them
     * are moved in as the tracks of one book. Like a single file, they are refused when the library's disk is too full.
     */
    suspend fun importStagedAudiobookTracks(paths: List<String>, title: String): AppResult<ImportedBookFile>

    /** The hash the library keeps for an audiobook of these tracks, in play order: the same tracks imported give this hash. */
    fun contentHashOf(tracks: List<StagedTrackFingerprint>): String

    /** The library book holding an audiobook whose hash is [contentHash] (see [contentHashOf]), or null. */
    suspend fun findAudiobookOnDevice(contentHash: String): String?
}

/** One checked track of an audiobook: its own extension, size and SHA-256 (lower-case hex). */
data class StagedTrackFingerprint(val extension: String, val sizeBytes: Long, val sha256: String)
