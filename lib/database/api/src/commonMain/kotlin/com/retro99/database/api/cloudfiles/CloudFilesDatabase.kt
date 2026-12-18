package com.retro99.database.api.cloudfiles

import com.retro99.database.api.DataClearable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

interface CloudFilesDatabase : DataClearable {
    suspend fun upsertContentNotice(notice: CloudContentNoticeEntity) = Unit
    fun observeContentNotices(libraryBookId: String): Flow<List<CloudContentNoticeEntity>> = emptyFlow()
    suspend fun deleteContentNotice(id: String) = Unit
    /** The library books that have at least one content notice. */
    fun observeContentNoticeBookIds(): Flow<Set<String>> = flowOf(emptySet())

    suspend fun upsertFileState(file: CloudBookFileEntity)
    suspend fun getFileStates(libraryBookId: String): List<CloudBookFileEntity>
    suspend fun getFileStateById(cloudBookFileId: String): CloudBookFileEntity?
    suspend fun findFileStateByHash(algorithm: String, hash: String): CloudBookFileEntity?
    fun observeFileStates(): Flow<List<CloudBookFileEntity>>
    suspend fun deleteFileState(libraryBookId: String, mediaType: String, relativePath: String)
    /** One statement: the state goes only if its status is not [keptStatus] at the moment of the delete (QA-BUG-0559). */
    suspend fun deleteFileStateUnlessStatus(libraryBookId: String, mediaType: String, relativePath: String, keptStatus: String)

    suspend fun insertTransfer(transfer: CloudFileTransferEntity)
    suspend fun getTransfer(transferId: String): CloudFileTransferEntity?
    suspend fun updateTransfer(transfer: CloudFileTransferEntity)
    suspend fun deleteTransfer(transferId: String)
    suspend fun getTransfers(serverId: String, states: List<String>): List<CloudFileTransferEntity>
    suspend fun getTransfersForCloudFile(cloudBookFileId: String): List<CloudFileTransferEntity>
    fun observeTransfers(serverId: String, libraryBookId: String): Flow<List<CloudFileTransferEntity>>
    fun observeActiveTransfers(): Flow<List<CloudFileTransferEntity>>
    fun observeAllTransfers(): Flow<List<CloudFileTransferEntity>>
}
