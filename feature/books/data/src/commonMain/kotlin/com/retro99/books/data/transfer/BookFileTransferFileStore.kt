package com.retro99.books.data.transfer

import com.retro99.books.data.calculateFileContentHash

interface BookFileTransferFileStore {
    fun stagingPath(transferId: String): String
    /** Where a device copy of [libraryBookId] in [mediaType] is stored, ending in [extension]
     *  (the book kind's value: epub, pdf, cbz). Read paths from `device_files`, never rebuild
     *  them from this (I5). */
    fun libraryFilePath(libraryBookId: String, mediaType: String, extension: String = "epub"): String
    /** The folder an audiobook's tracks live in; read paths from `device_files` like [libraryFilePath]. */
    fun libraryFolderPath(libraryBookId: String, mediaType: String): String =
        libraryFilePath(libraryBookId, mediaType, "x").removeSuffix(".x")
    /** Whether library audiobook folders can be kept here (not on the web). */
    val keepsAudiobooks: Boolean get() = true
    /** Bytes free where library files go; null when the platform cannot tell. */
    suspend fun freeSpaceBytes(): Long? = null
    suspend fun exists(path: String): Boolean
    suspend fun size(path: String): Long
    fun contentHash(path: String): String = calculateFileContentHash(path)
    /** Up to [length] bytes at [offset] (fewer at the end of the file): the tags of a track far larger than memory. */
    suspend fun readRange(path: String, offset: Long, length: Int): ByteArray =
        throw UnsupportedOperationException("Reading part of a file is not supported on this platform")
    suspend fun truncate(path: String)
    suspend fun write(path: String, offset: Long, bytes: ByteArray)
    suspend fun moveToImportedStore(stagingPath: String, destinationPath: String)

    /** As [moveToImportedStore], but the source stays where it is (a download another server still lists, QA-BUG-0246). */
    suspend fun copyToImportedStore(sourcePath: String, destinationPath: String): Unit =
        throw UnsupportedOperationException("Copying a book file is not supported on this platform")
    /** App start: `.part` copies a move that died left in the library folder (Android's folder copy). */
    suspend fun deleteStaleParts() {}
    /** Where [writeCover] puts the cover of [libraryBookId]. */
    fun coverPath(libraryBookId: String): String
    suspend fun writeCover(libraryBookId: String, bytes: ByteArray): String
    /** Deletes a file, or a folder with everything in it. */
    suspend fun delete(path: String): Boolean
}
