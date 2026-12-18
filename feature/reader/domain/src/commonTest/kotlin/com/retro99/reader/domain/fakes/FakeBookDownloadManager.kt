package com.retro99.reader.domain.fakes

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.BookDownloadManager
import com.retro99.reader.domain.model.DownloadKey
import com.retro99.reader.domain.model.DownloadState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** Download states a test sets by hand; starting or deleting a download is not expected. */
class FakeBookDownloadManager : BookDownloadManager {
    val downloads = MutableStateFlow<Map<DownloadKey, DownloadState>>(emptyMap())

    override fun observeDownloadState(bookUuid: String, bookType: BookType): Flow<DownloadState> =
        downloads.map { it[DownloadKey(bookUuid, bookType)] ?: DownloadState.Idle }
    override fun observeAllDownloads(): Flow<Map<DownloadKey, DownloadState>> = downloads
    override suspend fun startDownload(
        bookUuid: String,
        bookType: BookType,
        filePath: String,
        bookTitle: String,
        serverId: String,
    ) = error("not used")
    override suspend fun cancelDownload(bookUuid: String, bookType: BookType) = error("not used")
    override fun clearError(bookUuid: String, bookType: BookType) = error("not used")
    override fun getDownloadState(bookUuid: String, bookType: BookType): DownloadState =
        downloads.value[DownloadKey(bookUuid, bookType)] ?: DownloadState.Idle
    override suspend fun deleteCache(bookUuid: String, bookType: BookType): Boolean = error("not used")
}
