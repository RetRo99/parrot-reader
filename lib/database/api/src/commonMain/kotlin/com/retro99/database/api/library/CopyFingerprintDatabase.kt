package com.retro99.database.api.library

/**
 * The fingerprint of one file of a downloaded server copy: [fileRole] is a book type (`ebook`, `readaloud`,
 * `audiobook`), [algorithm] and [hash] the library's content hash of that file ([size] its bytes).
 */
class CopyFingerprintEntity(
    val serverId: String,
    val copyUuid: String,
    val fileRole: String,
    val algorithm: String,
    val hash: String,
    val size: Long,
    val computedAt: String,
)

/**
 * Local only, and not cleared with a cached file: a fingerprint is a fact about the bytes that were
 * downloaded, and the copy's data identity must not change because the file was deleted to free space.
 * Goes with the book when the copy's book is deleted, and with the server's books when the server is removed.
 */
interface CopyFingerprintDatabase {
    /** One row per copy and role: a new download of the same role replaces the old row. */
    suspend fun upsert(fingerprint: CopyFingerprintEntity)

    suspend fun forCopy(serverId: String, copyUuid: String): List<CopyFingerprintEntity>

    suspend fun all(): List<CopyFingerprintEntity>

    /** True while the server copy's book row is on this device. */
    suspend fun copyExists(serverId: String, copyUuid: String): Boolean

    suspend fun deleteForServer(serverId: String)
}
