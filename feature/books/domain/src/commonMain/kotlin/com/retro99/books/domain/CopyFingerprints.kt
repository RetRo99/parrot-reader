package com.retro99.books.domain

/**
 * "This downloaded copy now has this fingerprint" (docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md, stage S3).
 * Called as a download finishes, with the library's content hash of the file just written; remembers it
 * (the row outlives the cached file) and links the copy to the library book that has the same file.
 * [fileRole] is a book type value: `ebook`, `readaloud` or `audiobook`.
 */
interface CopyFingerprints {
    suspend fun record(serverId: String, copyUuid: String, fileRole: String, algorithm: String, hash: String, size: Long)
}
