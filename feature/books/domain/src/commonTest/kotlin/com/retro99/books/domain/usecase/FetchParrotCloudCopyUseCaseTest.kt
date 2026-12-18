package com.retro99.books.domain.usecase

import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.UploadRightsAttestation
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FetchParrotCloudCopyUseCaseTest {

    @Test
    fun `a download that completes is fetched`() = runTest {
        val manager = Manager(listOf(transfer("pending"), transfer("transferring"), transfer("completed")))

        assertTrue(FetchParrotCloudCopyUseCase(manager).fetch("b1", "ebook"))
        assertEquals(listOf("b1/ebook"), manager.enqueued)
    }

    @Test
    fun `a download that fails for good is not fetched`() = runTest {
        val manager = Manager(listOf(transfer("failed", willRetry = true), transfer("failed")))

        assertFalse(FetchParrotCloudCopyUseCase(manager).fetch("b1", "ebook"))
    }

    @Test
    fun `a download that stays pending stops the wait after the no-progress limit`() = runTest {
        val manager = Manager(listOf(transfer("pending", willRetry = true)), stalls = true)

        assertFalse(FetchParrotCloudCopyUseCase(manager).fetch("b1", "ebook"))
        assertEquals(FetchParrotCloudCopyUseCase.NO_PROGRESS_LIMIT.inWholeMilliseconds, currentTime)
        assertEquals(emptyList(), manager.cancelled)
    }

    @Test
    fun `a download that keeps moving is waited for past the no-progress limit`() = runTest {
        val manager = Manager(
            listOf(transfer("transferring", bytes = 1), transfer("transferring", bytes = 2), transfer("completed")),
            stepMillis = FetchParrotCloudCopyUseCase.NO_PROGRESS_LIMIT.inWholeMilliseconds - 1,
        )

        assertTrue(FetchParrotCloudCopyUseCase(manager).fetch("b1", "ebook"))
    }

    @Test
    fun `a download that keeps retrying with no bytes stops the wait after the no-progress limit`() = runTest {
        val manager = Manager(emptyList(), retries = true)

        assertFalse(FetchParrotCloudCopyUseCase(manager).fetch("b1", "ebook"))
        assertEquals(FetchParrotCloudCopyUseCase.NO_PROGRESS_LIMIT.inWholeMilliseconds, currentTime)
    }

    @Test
    fun `a download that fails for good after retries with no bytes ends at once`() = runTest {
        val manager = Manager(
            listOf(transfer("pending"), transfer("failed", willRetry = true), transfer("failed")),
            stepMillis = 1_000,
        )

        assertFalse(FetchParrotCloudCopyUseCase(manager).fetch("b1", "ebook"))
        assertEquals(2_000, currentTime)
    }

    @Test
    fun `a caller's own timeout is not turned into a failed fetch`() = runTest {
        val manager = Manager(listOf(transfer("pending", willRetry = true)), stalls = true)
        var returned = false

        val result = withTimeoutOrNull(10.seconds) {
            FetchParrotCloudCopyUseCase(manager).fetch("b1", "ebook")
            returned = true
        }

        assertNull(result)
        assertFalse(returned)
    }

    @Test
    fun `nothing is fetched where downloads are not supported`() = runTest {
        val manager = Manager(emptyList(), downloads = false)

        assertFalse(FetchParrotCloudCopyUseCase(manager).fetch("b1", "ebook"))
        assertEquals(emptyList(), manager.enqueued)
    }

    private fun transfer(state: String, willRetry: Boolean = false, bytes: Long = 0, attempt: Int = 1) = BookFileTransfer(
        transferId = "t1", serverId = "parrot", libraryBookId = "b1", direction = "download",
        mediaType = "ebook", state = state, bytesTransferred = bytes, totalBytes = 1, attemptCount = attempt,
        lastError = null, willRetry = willRetry,
    )

    private inner class Manager(
        private val states: List<BookFileTransfer>,
        private val downloads: Boolean = true,
        private val stalls: Boolean = false,
        private val stepMillis: Long = 0,
        private val retries: Boolean = false,
    ) : BookFileTransferManager {
        val enqueued = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        override fun supportsUpload(serverId: String) = false
        override fun supportsDownload(serverId: String) = downloads
        override fun supportsDeletion(serverId: String) = false
        override suspend fun enqueueUpload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            rightsAttestation: UploadRightsAttestation,
        ): String = error("Unused")
        override suspend fun backupAll(serverId: String, rightsAttestation: UploadRightsAttestation): BackupAllResult =
            error("Unused")
        override suspend fun enqueueDownload(serverId: String, libraryBookId: String, mediaType: String): String {
            enqueued += "$libraryBookId/$mediaType"
            return "t1"
        }
        override suspend fun removeDownload(serverId: String, libraryBookId: String, mediaType: String) = error("Unused")
        override suspend fun deleteRemoteBackup(serverId: String, libraryBookId: String, mediaType: String) = error("Unused")
        override suspend fun invalidateCloudFile(cloudBookFileId: String) = error("Unused")
        override suspend fun cancel(serverId: String, libraryBookId: String) { cancelled += libraryBookId }
        override suspend fun cancelTransfer(transferId: String) { cancelled += transferId }
        override suspend fun retry(transferId: String) = error("Unused")
        override fun observeForBook(serverId: String, libraryBookId: String): Flow<List<BookFileTransfer>> =
            if (retries) {
                // Pending, failed with a retry, pending again: a new state every 5 s, never a byte.
                flow {
                    var attempt = 1
                    while (true) {
                        emit(listOf(transfer("pending", attempt = attempt)))
                        delay(5_000)
                        emit(listOf(transfer("failed", willRetry = true, attempt = attempt)))
                        delay(5_000)
                        attempt++
                    }
                }
            } else if (stalls || stepMillis > 0) {
                flow {
                    states.forEachIndexed { index, state ->
                        if (index > 0) delay(stepMillis)
                        emit(listOf(state))
                    }
                    if (stalls) awaitCancellation()
                }
            } else {
                flowOf(*states.map { state -> listOf(state) }.toTypedArray())
            }
    }
}
