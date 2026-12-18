package com.retro99.reader.ui.audiobook

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.BookDownloadManager
import com.retro99.reader.domain.model.DownloadKey
import com.retro99.reader.domain.model.DownloadState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FetchForQueueTest {
    private class Downloads(initial: DownloadState = DownloadState.Idle) : BookDownloadManager {
        val states = MutableStateFlow<Map<DownloadKey, DownloadState>>(mapOf(DownloadKey("b", BookType.AUDIOBOOK) to initial))
        var cancelled = 0
        override fun observeDownloadState(bookUuid: String, bookType: BookType): Flow<DownloadState> =
            states.map { it[DownloadKey(bookUuid, bookType)] ?: DownloadState.Idle }
        override fun observeAllDownloads(): Flow<Map<DownloadKey, DownloadState>> = states
        override suspend fun startDownload(bookUuid: String, bookType: BookType, filePath: String, bookTitle: String, serverId: String) {
            if (getDownloadState(bookUuid, bookType) == DownloadState.Idle) {
                states.value = mapOf(DownloadKey(bookUuid, bookType) to DownloadState.Downloading())
            }
        }
        override suspend fun cancelDownload(bookUuid: String, bookType: BookType) {
            cancelled++
        }
        override fun clearError(bookUuid: String, bookType: BookType) = Unit
        override fun getDownloadState(bookUuid: String, bookType: BookType): DownloadState =
            states.value[DownloadKey(bookUuid, bookType)] ?: DownloadState.Idle
        override suspend fun deleteCache(bookUuid: String, bookType: BookType): Boolean = false
    }

    @Test
    fun `a wait that times out stops the download it started`() = runTest {
        val downloads = Downloads()
        val result = withTimeoutOrNull(1_000) { fetchForQueue(downloads, "b", "f", "T", "s") }
        assertNull(result)
        assertEquals(1, downloads.cancelled)
    }

    @Test
    fun `a wait that times out leaves the persons own running download alone`() = runTest {
        val downloads = Downloads(DownloadState.Downloading())
        withTimeoutOrNull(1_000) { fetchForQueue(downloads, "b", "f", "T", "s") }
        assertEquals(0, downloads.cancelled)
    }

    @Test
    fun `a finished download is reported and not cancelled`() = runTest {
        val downloads = Downloads()
        downloads.states.value = mapOf(DownloadKey("b", BookType.AUDIOBOOK) to DownloadState.Cached)
        assertTrue(fetchForQueue(downloads, "b", "f", "T", "s"))
        assertEquals(0, downloads.cancelled)
    }
}
