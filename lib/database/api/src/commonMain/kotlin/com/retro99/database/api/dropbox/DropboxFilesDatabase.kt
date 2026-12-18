package com.retro99.database.api.dropbox

import com.retro99.database.api.DataClearable

enum class DropboxFileState { Present, Gone }

/**
 * What Parrot remembers about one file of a Dropbox folder, beyond the shared server-book cache.
 * [bookUuid] stays when [fileId] changes (a re-upload of the same bytes); [stale] is set when the
 * bytes under a book changed after it was downloaded.
 */
data class DropboxFileEntity(
    val bookUuid: String,
    val serverId: String,
    val fileId: String,
    val rev: String,
    val contentHash: String,
    val pathLower: String,
    val size: Long,
    val name: String,
    val state: DropboxFileState,
    val stale: Boolean,
) {
    // Names and paths are the owner's: keep them out of logs.
    override fun toString() = "DropboxFileEntity($state)"
}

interface DropboxFilesDatabase : DataClearable {
    suspend fun getAll(serverId: String): List<DropboxFileEntity>

    /** One transaction: [upserts] replace the rows of their book, [goneBookUuids] keep their row as Gone. */
    suspend fun apply(serverId: String, upserts: List<DropboxFileEntity>, goneBookUuids: List<String>)
}
