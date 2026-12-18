package com.retro99.database.implementation.dao.dropbox

import com.retro99.database.api.dropbox.DropboxFileEntity
import com.retro99.database.api.dropbox.DropboxFileState
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.Dropbox_files

internal class DropboxFilesSqlDelightDao(
    private val databaseManager: DatabaseManager,
) : DropboxFilesDatabase {
    override suspend fun getAll(serverId: String): List<DropboxFileEntity> = databaseManager.write {
        dropboxFileQueries.selectDropboxFiles(serverId).executeAsList().map(Dropbox_files::toEntity)
    }

    override suspend fun apply(serverId: String, upserts: List<DropboxFileEntity>, goneBookUuids: List<String>) {
        databaseManager.write {
            transaction {
                upserts.forEach { row ->
                    dropboxFileQueries.deleteDropboxFileByFileId(serverId, row.fileId, row.bookUuid)
                    dropboxFileQueries.upsertDropboxFile(
                        row.bookUuid, serverId, row.fileId, row.rev, row.contentHash, row.pathLower,
                        row.size, row.name, row.state.name, if (row.stale) 1L else 0L,
                    )
                }
                goneBookUuids.forEach { dropboxFileQueries.markDropboxFileGone(serverId, it) }
            }
        }
    }

    override suspend fun clearAllData() {
        databaseManager.write { dropboxFileQueries.deleteAllDropboxFiles() }
    }

    override suspend fun clearDataForServer(serverId: String) {
        databaseManager.write { dropboxFileQueries.deleteDropboxFilesForServer(serverId) }
    }
}

private fun Dropbox_files.toEntity() = DropboxFileEntity(
    bookUuid = book_uuid,
    serverId = server_id,
    fileId = file_id,
    rev = rev,
    contentHash = content_hash,
    pathLower = path_lower,
    size = size,
    name = name,
    state = DropboxFileState.valueOf(state),
    stale = stale != 0L,
)
