package com.retro99.books.data.transfer

import com.retro99.cloudaccount.domain.CLOUD_BOOK_STORAGE_OFF
import com.retro99.cloudaccount.domain.CloudBookStorage

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.domain.BookFileTransferTransport
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.ProductAnalyticsEvent
import com.retro99.analytics.api.ProductOutcome
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.BookFileTransferSessionExpiredException
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileDownloadRequest
import com.retro99.books.domain.BookFileDownloadTransport
import com.retro99.books.domain.BookFileDeletionTransport
import com.retro99.books.domain.BookFileUploadRequest
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.TransferResumeMode
import com.retro99.books.domain.TransferTransportCapabilities
import com.retro99.books.domain.UploadReservation
import com.retro99.books.domain.UploadReservationResult
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.books.domain.UploadSessionResult
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.epub.api.EpubFileCheck
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.FakeDeviceFilesDatabase
import com.retro99.books.data.FakeEpubFileChecker
import com.retro99.books.data.FakeLibraryBooksDatabase
import com.retro99.books.data.InMemoryFileStore
import com.retro99.books.data.testDeviceFile
import com.retro99.books.data.testLibraryBook
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import com.retro99.sync.domain.SyncPhase
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class BookFileTransferEngineTest {
    @Test
    fun `refreshing cloud files replaces stale rows with the current book listing`() = runTest {
        val stale = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "stale-file",
            mediaType = "tts_prepared_audio",
            relativePath = "stale.zip",
            fileName = "stale.zip",
            status = "available",
            sizeBytes = 1,
            contentHash = "stale",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
            updatedAt = "before",
        )
        val fresh = CloudBookFileRecord(
            cloudBookFileId = "fresh-file",
            mediaType = "tts_prepared_audio",
            relativePath = "fresh.zip",
            fileName = "fresh.zip",
            status = "available",
            sizeBytes = 2,
            contentHash = "fresh",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 2,
        )
        val database = FakeCloudFilesDatabase(initialFileState = stale)
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(),
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = listOf(
                UploadPathTransport(
                    payload = byteArrayOf(1),
                    file = fresh,
                    listedCloudFiles = listOf(fresh),
                    serverId = PARROT_CLOUD_SERVER_ID,
                ),
            ),
        )

        assertTrue(engine.refreshCloudFilesFor(LIBRARY_BOOK_ID))
        assertEquals(listOf(fresh), engine.cloudFilesFor(LIBRARY_BOOK_ID))
    }

    @Test
    fun backupAnalyticsReportRealTransferCompletionWithoutPrivateData() = runTest {
        val bytes = "private book contents".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(hash, bytes.size.toLong())
        val analytics = RecordingAnalytics()
        val fixture = uploadFixture(transfer, uploadSource(hash, bytes.size.toLong()),
            UploadPathTransport(bytes, uploadedFile(hash, bytes.size.toLong())), analytics = analytics)

        fixture.engine.processTransfer(transfer.transferId)
        fixture.engine.processTransfer(transfer.transferId)

        val events = analytics.events.filterIsInstance<ProductAnalyticsEvent.BookBackupOperation>()
        assertEquals(listOf(ProductOutcome.Started, ProductOutcome.Succeeded), events.map { it.outcome })
        assertTrue(events.all { it.stage == "transfer" && !it.bulk })
        assertTrue(events.all { event -> event.parameters.keys.none { it in setOf("book_uuid", "file_name", "server_url", "content_hash", "error_message") } })
    }

    @Test
    fun backupAnalyticsFailureDoesNotChangeTransferSuccess() = runTest {
        val bytes = "book".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(hash, bytes.size.toLong())
        val fixture = uploadFixture(transfer, uploadSource(hash, bytes.size.toLong()),
            UploadPathTransport(bytes, uploadedFile(hash, bytes.size.toLong())),
            analytics = object : Analytics {
                override fun logEvent(event: AnalyticsEvent): Unit = error("provider unavailable")
                override fun logException(throwable: Throwable, message: String?) = Unit
                override fun setUserId(userId: String?) = Unit
            })

        fixture.engine.processTransfer(transfer.transferId)
        assertEquals("completed", fixture.database.getTransfer(transfer.transferId)?.state)
    }

    @Test
    fun rejectedBackupReportsFailureWithoutSendingServerReason() = runTest {
        val bytes = "book".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(hash, bytes.size.toLong())
        val analytics = RecordingAnalytics()
        val fixture = uploadFixture(transfer, uploadSource(hash, bytes.size.toLong()),
            UploadPathTransport(bytes, uploadedFile(hash, bytes.size.toLong()),
                reserveException = BookFileTransferRejectedException("private_server_reason")), analytics = analytics)

        fixture.engine.processTransfer(transfer.transferId)

        val events = analytics.events.filterIsInstance<ProductAnalyticsEvent.BookBackupOperation>()
        assertEquals(listOf(ProductOutcome.Started, ProductOutcome.Failed), events.map { it.outcome })
        assertTrue(events.flatMap { it.parameters.values }.none { it.toString().contains("private_server_reason") })
    }

    @Test
    fun downloadResumesFromDurablePartAndFinalizesReplica() = runTest {
        val state = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "ebook",
            relativePath = "",
            fileName = "book.epub",
            status = "available",
            sizeBytes = 6,
            contentHash = "expected-hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
            updatedAt = "now",
        )
        val database = FakeCloudFilesDatabase(activeTransfer().copy(
            direction = "download",
            state = "failed",
            stagingPath = "/staging/transfer.part",
            sizeBytes = 6,
            bytesTransferred = 2,
            contentHash = "expected-hash",
            contentHashAlgorithm = "sha-256-v1",
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
        ), state)
        val fileStore = InMemoryFileStore().apply { files["/staging/transfer.part"] = "ab".encodeToByteArray() }
        val transport = ResumingDownloadTransport()
        val finalized = CompletableDeferred<Unit>()
        val finalizer = object : DownloadTransferFinalizer {
            override suspend fun finalize(
                transfer: CloudFileTransferEntity,
                request: BookFileDownloadRequest,
            ): CloudFileTransferEntity {
                assertEquals("abcdef", fileStore.files.getValue("/staging/transfer.part").decodeToString())
                val completed = transfer.copy(state = "completed", stagingPath = null, bytesTransferred = 6)
                database.updateTransfer(completed)
                finalized.complete(Unit)
                return completed
            }
        }
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(),
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            downloadTransports = listOf(transport),
            downloadFinalizer = finalizer,
            fileStore = fileStore,
        )

        val transferId = engine.enqueueDownload(SERVER_ID, LIBRARY_BOOK_ID, "ebook")
        finalized.await()

        val result = database.getTransfer(transferId)
        assertEquals("completed", result?.state)
        assertEquals(2L, transport.requestedOffset)
        assertEquals("abcdef", fileStore.files.getValue("/staging/transfer.part").decodeToString())
        assertTrue(database.fileStates.any { it.status == "available" })
    }

    @Test
    fun `remove download deletes only that media type's device copy`() = runTest {
        // Given
        val ebook = testDeviceFile(LIBRARY_BOOK_ID, mediaType = "ebook")
        val readAloud = testDeviceFile(LIBRARY_BOOK_ID, mediaType = "readaloud")
        val deviceFiles = FakeDeviceFilesDatabase(ebook, readAloud)
        val fileStore = InMemoryFileStore().apply {
            files[ebook.filePath] = byteArrayOf(1)
            files[readAloud.filePath] = byteArrayOf(2)
        }
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = FakeCloudFilesDatabase(),
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = emptyList(),
            fileStore = fileStore,
        )

        // When
        engine.removeDownload(SERVER_ID, LIBRARY_BOOK_ID, "ebook")

        // Then
        assertEquals(listOf(readAloud), deviceFiles.files.value)
        assertTrue(ebook.filePath !in fileStore.files)
        assertTrue(readAloud.filePath in fileStore.files)
    }

    private suspend fun conditionalRemoval(deviceHash: String, cloudHash: String): Triple<Boolean, FakeDeviceFilesDatabase, InMemoryFileStore> {
        val ebook = testDeviceFile(LIBRARY_BOOK_ID, mediaType = "ebook", contentHash = deviceHash)
        val deviceFiles = FakeDeviceFilesDatabase(ebook)
        val fileStore = InMemoryFileStore().apply { files[ebook.filePath] = byteArrayOf(1) }
        val cloud = FakeCloudFilesDatabase(
            initialFileState = CloudBookFileEntity(
                libraryBookId = LIBRARY_BOOK_ID, cloudBookFileId = "c", mediaType = "ebook", relativePath = "",
                fileName = "b.epub", status = "available", sizeBytes = 1, contentHash = cloudHash,
                contentHashAlgorithm = "sha-256-v1", remoteRevision = 1, updatedAt = "now",
            ),
        )
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = cloud,
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = emptyList(),
            fileStore = fileStore,
        )
        val removed = engine.removeDownloadIfUnchanged(SERVER_ID, LIBRARY_BOOK_ID, "ebook", expectedHash = "checked")
        return Triple(removed, deviceFiles, fileStore)
    }

    @Test
    fun `conditional removal deletes a copy that still matches the checked hash`() = runTest {
        val (removed, deviceFiles, fileStore) = conditionalRemoval(deviceHash = "checked", cloudHash = "checked")

        assertTrue(removed)
        assertTrue(deviceFiles.files.value.isEmpty())
        assertTrue(fileStore.files.isEmpty())
    }

    @Test
    fun `conditional removal skips a copy replaced after the check`() = runTest {
        val (removed, deviceFiles, fileStore) = conditionalRemoval(deviceHash = "replaced", cloudHash = "checked")

        assertTrue(!removed)
        assertEquals(1, deviceFiles.files.value.size)
        assertEquals(1, fileStore.files.size)
    }

    @Test
    fun `conditional removal skips a copy whose cloud file changed`() = runTest {
        val (removed, deviceFiles, _) = conditionalRemoval(deviceHash = "checked", cloudHash = "other")

        assertTrue(!removed)
        assertEquals(1, deviceFiles.files.value.size)
    }

    @Test
    fun cancelPersistsLocalTerminalStateBeforeBestEffortRemoteCleanup() = runTest {
        val transfer = activeTransfer()
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "uploading",
            sizeBytes = 512,
            contentHash = "hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 0,
            updatedAt = "before",
        )
        val filesDatabase = FakeCloudFilesDatabase(transfer, fileState)
        val transport = CheckingCancelTransport(filesDatabase)
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = filesDatabase,
            deviceFilesDatabase = FakeDeviceFilesDatabase(),
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = listOf(transport),
        )

        engine.cancel(SERVER_ID, LIBRARY_BOOK_ID)

        assertNull(filesDatabase.getTransfer(transfer.transferId))
        assertNull(filesDatabase.fileStates.singleOrNull())
        assertEquals("reservation-1", transport.cancelledReservationId)
    }

    @Test
    fun deleteRemoteBackupRemovesItsRestoredReplicaAndLocalTransferState() = runTest {
        val transfer = activeTransfer().copy(
            direction = "download",
            state = "completed",
            stagingPath = null,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
        )
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "available",
            sizeBytes = 512,
            contentHash = "hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
            updatedAt = "before",
        )
        val database = FakeCloudFilesDatabase(transfer, fileState)
        val fileStore = InMemoryFileStore().apply {
            files["/library/restored.epub"] = "restored".encodeToByteArray()
        }
        val deviceFiles = FakeDeviceFilesDatabase(
            testDeviceFile(
                libraryBookId = LIBRARY_BOOK_ID,
                filePath = "/library/restored.epub",
                origin = DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD,
            ),
        )
        val deletionTransport = RecordingDeletionTransport()
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            deletionTransports = listOf(deletionTransport),
            fileStore = fileStore,
        )

        assertTrue(engine.supportsDeletion(SERVER_ID))
        engine.deleteRemoteBackup(SERVER_ID, LIBRARY_BOOK_ID, "ebook")
        engine.deleteRemoteBackup(SERVER_ID, LIBRARY_BOOK_ID, "ebook")

        assertEquals("cloud-file", deletionTransport.deletedFileId)
        assertNull(database.getTransfer(TRANSFER_ID))
        assertTrue(database.fileStates.isEmpty())
        assertTrue("/library/restored.epub" !in fileStore.files)
        assertTrue(deviceFiles.files.value.isEmpty())
    }

    @Test
    fun deleteRemoteBackupCanClearAnUploadFailedFileState() = runTest {
        val transfer = activeTransfer().copy(
            state = "failed",
            lastError = "file_exists",
        )
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "upload_failed",
            sizeBytes = 512,
            contentHash = "previous-hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 0,
            updatedAt = "before",
        )
        val database = FakeCloudFilesDatabase(transfer, fileState)
        val deletionTransport = RecordingDeletionTransport()
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(),
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            deletionTransports = listOf(deletionTransport),
            fileStore = InMemoryFileStore(),
        )

        engine.deleteRemoteBackup(SERVER_ID, LIBRARY_BOOK_ID, "ebook")
        engine.deleteRemoteBackup(SERVER_ID, LIBRARY_BOOK_ID, "ebook")

        assertEquals("cloud-file", deletionTransport.deletedFileId)
        assertTrue(database.fileStates.isEmpty())
        assertEquals("failed", database.getTransfer(TRANSFER_ID)?.state)
    }

    @Test
    fun retryCanForceAPendingTransferThroughItsBackoff() = runTest {
        val transfer = activeTransfer().copy(
            direction = "download",
            state = "pending",
            stagingPath = "/staging/transfer.part",
            sizeBytes = 6,
            bytesTransferred = 2,
            contentHash = "expected-hash",
            contentHashAlgorithm = "sha-256-v1",
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            attemptCount = 7,
            nextAttemptAt = "2999-01-01T00:00:00Z",
            lastError = "network unavailable",
        )
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "available",
            sizeBytes = 6,
            contentHash = "expected-hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
            updatedAt = "before",
        )
        val database = FakeCloudFilesDatabase(transfer, fileState)
        val fileStore = InMemoryFileStore().apply {
            files["/staging/transfer.part"] = "ab".encodeToByteArray()
        }
        val transport = ResumingDownloadTransport()
        val finalized = CompletableDeferred<Unit>()
        val finalizer = object : DownloadTransferFinalizer {
            override suspend fun finalize(
                transfer: CloudFileTransferEntity,
                request: BookFileDownloadRequest,
            ): CloudFileTransferEntity {
                val completed = transfer.copy(
                    state = "completed",
                    stagingPath = null,
                    bytesTransferred = request.sizeBytes,
                )
                database.updateTransfer(completed)
                finalized.complete(Unit)
                return completed
            }
        }
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(),
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            downloadTransports = listOf(transport),
            downloadFinalizer = finalizer,
            fileStore = fileStore,
        )

        assertEquals(TRANSFER_ID, engine.enqueueDownload(SERVER_ID, LIBRARY_BOOK_ID, "ebook"))
        // A second open of the same book (the reader's Resume) reuses the waiting transfer.
        assertEquals(TRANSFER_ID, engine.enqueueDownload(SERVER_ID, LIBRARY_BOOK_ID, "ebook"))
        assertTrue(database.insertedTransfers.isEmpty())
        assertEquals("2999-01-01T00:00:00Z", database.getTransfer(TRANSFER_ID)?.nextAttemptAt)
        assertNull(transport.requestedOffset)

        engine.retry(TRANSFER_ID)
        finalized.await()

        val retried = database.getTransfer(TRANSFER_ID)
        assertEquals(2L, transport.requestedOffset)
        assertEquals("completed", retried?.state)
        assertEquals(0, retried?.attemptCount)
        assertNull(retried?.nextAttemptAt)
    }

    @Test
    fun transientFailuresBecomeFailedAfterTheAttemptLimit() = runTest {
        val transfer = activeTransfer().copy(
            direction = "download",
            state = "pending",
            stagingPath = "/staging/transfer.part",
            sizeBytes = 6,
            bytesTransferred = 0,
            contentHash = "expected-hash",
            contentHashAlgorithm = "sha-256-v1",
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            attemptCount = 9,
        )
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "available",
            sizeBytes = 6,
            contentHash = "expected-hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
            updatedAt = "before",
        )
        val database = FakeCloudFilesDatabase(transfer, fileState)
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(),
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            downloadTransports = listOf(FailingDownloadTransport()),
            downloadFinalizer = object : DownloadTransferFinalizer {
                override suspend fun finalize(
                    transfer: CloudFileTransferEntity,
                    request: BookFileDownloadRequest,
                ): CloudFileTransferEntity = error("Finalization is not expected after a failed download")
            },
            fileStore = InMemoryFileStore(),
        )

        engine.recoverPendingTransfers()
        val failed = database.failedTransfer.await()

        assertEquals("failed", failed.state)
        assertEquals(10, failed.attemptCount)
        assertEquals("network unavailable", failed.lastError)
        assertNull(failed.nextAttemptAt)
    }

    @Test
    fun localBackoffStartsAtOneSecond() = runTest {
        val transfer = activeTransfer().copy(
            direction = "download",
            state = "pending",
            stagingPath = "/staging/transfer.part",
            sizeBytes = 6,
            bytesTransferred = 0,
            contentHash = "expected-hash",
            contentHashAlgorithm = "sha-256-v1",
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
        )
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "available",
            sizeBytes = 6,
            contentHash = "expected-hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
            updatedAt = "before",
        )
        val database = FakeCloudFilesDatabase(transfer, fileState)
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(),
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            downloadTransports = listOf(FailingDownloadTransport()),
            downloadFinalizer = object : DownloadTransferFinalizer {
                override suspend fun finalize(
                    transfer: CloudFileTransferEntity,
                    request: BookFileDownloadRequest,
                ): CloudFileTransferEntity = error("Finalization is not expected after a failed download")
            },
            fileStore = InMemoryFileStore(),
        )

        val beforeRetry = Clock.System.now().toEpochMilliseconds()
        engine.processTransfer(TRANSFER_ID)
        val pending = requireNotNull(database.getTransfer(TRANSFER_ID))
        val afterRetry = Clock.System.now().toEpochMilliseconds()
        val scheduledAt = Instant.parse(requireNotNull(pending.nextAttemptAt)).toEpochMilliseconds()

        assertEquals("pending", pending.state)
        assertEquals(1, pending.attemptCount)
        assertEquals("network unavailable", pending.lastError)
        assertTrue(scheduledAt in (beforeRetry + 1_000L)..(afterRetry + 1_000L))
    }

    @Test
    fun quotaRejectionUsesServerRetryAfter() = runTest {
        val transfer = activeTransfer().copy(
            state = "pending",
            bytesTransferred = 0,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            rightsAttestation = """{"attested_at":"2026-09-24T00:00:00Z","tos_version":"parrot-cloud-backup-tos-2026-09-24.1","attestation_version":"attest-rights-v1"}""",
        )
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "upload_pending",
            sizeBytes = 512,
            contentHash = "hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 0,
            updatedAt = "before",
        )
        val database = FakeCloudFilesDatabase(transfer, fileState)
        val deviceFiles = FakeDeviceFilesDatabase(testDeviceFile(LIBRARY_BOOK_ID, mediaType = "EBOOK"))
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = listOf(
                ReservationRetryTransport(
                    UploadReservationResult.Rejected(
                        reason = "quota_exceeded",
                        usedBytes = 1_000,
                        quotaBytes = 1_000,
                        retryAfterMillis = 5_000,
                    ),
                ),
            ),
        )

        val beforeRetry = Clock.System.now().toEpochMilliseconds()
        engine.processTransfer(TRANSFER_ID)
        val pending = requireNotNull(database.getTransfer(TRANSFER_ID))
        val afterRetry = Clock.System.now().toEpochMilliseconds()
        val scheduledAt = Instant.parse(requireNotNull(pending.nextAttemptAt)).toEpochMilliseconds()

        assertEquals("pending", pending.state)
        assertEquals(1, pending.attemptCount)
        assertEquals("quota_exceeded", pending.lastError)
        assertTrue(scheduledAt in (beforeRetry + 5_000L)..(afterRetry + 5_000L))
    }

    @Test
    fun uploadHashMismatchFailsPermanently() = runTest {
        val transfer = activeTransfer().copy(
            state = "pending",
            bytesTransferred = 0,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            rightsAttestation = """{"attested_at":"2026-09-24T00:00:00Z","tos_version":"parrot-cloud-backup-tos-2026-09-24.1","attestation_version":"attest-rights-v1"}""",
        )
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "upload_pending",
            sizeBytes = 512,
            contentHash = "hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 0,
            updatedAt = "before",
        )
        val database = FakeCloudFilesDatabase(transfer, fileState)
        val deviceFiles = FakeDeviceFilesDatabase(testDeviceFile(LIBRARY_BOOK_ID, mediaType = "EBOOK"))
        val transport = HashMismatchedUploadTransport()
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = listOf(transport),
        )

        assertTrue(engine.supportsUpload(SERVER_ID))
        assertEquals(listOf(transfer), database.getTransfers(SERVER_ID, listOf("pending")))
        engine.processTransfer(TRANSFER_ID)
        val result = requireNotNull(database.getTransfer(TRANSFER_ID))

        assertEquals("failed", result.state, "lastError=${result.lastError}")
        assertEquals("verify_failed", result.lastError)
        assertEquals(0, result.attemptCount)
        assertNull(result.nextAttemptAt)
    }

    @Test
    fun invalidatingCloudFileDoesNotDeleteAnImportedOriginal() = runTest {
        val transfer = activeTransfer().copy(
            direction = "download",
            state = "completed",
            stagingPath = null,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
        )
        val database = FakeCloudFilesDatabase(transfer, CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "deleting",
            sizeBytes = 512,
            contentHash = "hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 2,
            updatedAt = "before",
        ))
        val original = testDeviceFile(LIBRARY_BOOK_ID, filePath = "/library/original.epub")
        val deviceFiles = FakeDeviceFilesDatabase(original)
        val fileStore = InMemoryFileStore().apply {
            files[original.filePath] = "original".encodeToByteArray()
        }
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            fileStore = fileStore,
        )

        engine.invalidateCloudFile("cloud-file")

        assertTrue(original.filePath in fileStore.files)
        assertEquals(listOf(original), deviceFiles.files.value)
        assertNull(database.getTransfer(TRANSFER_ID))
    }

    @Test
    fun invalidatingCloudFileDeletesOnlyItsCloudDownloadedReplica() = runTest {
        val transfer = activeTransfer().copy(
            direction = "download",
            state = "completed",
            stagingPath = null,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
        )
        val database = FakeCloudFilesDatabase(transfer, CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            relativePath = "",
            fileName = "book.epub",
            status = "deleting",
            sizeBytes = 8,
            contentHash = "hash",
            contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
            remoteRevision = 2,
            updatedAt = "before",
        ))
        val restored = testDeviceFile(
            libraryBookId = LIBRARY_BOOK_ID,
            filePath = "/library/restored.epub",
            fileSize = 8,
            origin = DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD,
        )
        val deviceFiles = FakeDeviceFilesDatabase(restored)
        val fileStore = InMemoryFileStore().apply {
            files[restored.filePath] = "bookdata".encodeToByteArray()
        }
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            fileStore = fileStore,
        )

        engine.invalidateCloudFile("cloud-file")

        assertTrue(deviceFiles.files.value.isEmpty())
        assertTrue(restored.filePath !in fileStore.files)
        assertNull(database.getTransfer(TRANSFER_ID))
    }

    @Test
    fun uploadHappyPathCommitsAvailableFileAfterHashVerification() = runTest {
        val bytes = "uploaded epub bytes".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(contentHash, bytes.size.toLong())
        val transport = UploadPathTransport(bytes, uploadedFile(contentHash, bytes.size.toLong()))
        val fixture = uploadFixture(transfer, uploadSource(contentHash, bytes.size.toLong()), transport)

        fixture.engine.processTransfer(transfer.transferId)

        val completed = requireNotNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals("completed", completed.state)
        assertEquals(bytes.size.toLong(), completed.bytesTransferred)
        assertEquals(1, transport.reserveCalls)
        assertEquals(1, transport.uploadCalls)
        assertEquals(1, transport.finalizeCalls)
        assertEquals("available", fixture.database.fileStates.single().status)
        assertEquals("uploaded-file", fixture.database.fileStates.single().cloudBookFileId)
    }

    @Test
    fun repeatedUploadEnqueueKeepsFutureBackoffUntilExplicitRetry() = runTest {
        val bytes = "enqueue retry source".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val importedBook = uploadSource(contentHash, bytes.size.toLong())
        val transfer = uploadTransfer(contentHash, bytes.size.toLong()).copy(
            attemptCount = 2,
            nextAttemptAt = "2999-01-01T00:00:00Z",
            lastError = "network unavailable",
        )
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(contentHash, bytes.size.toLong()),
        )
        val fileStore = InMemoryFileStore().apply { files[importedBook.filePath] = bytes }
        val fixture = uploadFixture(transfer, importedBook, transport, fileStore)

        assertEquals(transfer.transferId, fixture.engine.enqueueUpload(SERVER_ID, importedBook.libraryBookId, importedBook.mediaType,
            UploadRightsAttestation("now", "terms", "rights"),
        ))
        assertEquals("2999-01-01T00:00:00Z", fixture.database.getTransfer(transfer.transferId)?.nextAttemptAt)
        assertEquals(0, transport.reserveCalls)

        fixture.engine.retry(transfer.transferId)
        fixture.database.completedTransfer.await()

        assertEquals(1, transport.reserveCalls)
        assertEquals("completed", fixture.database.getTransfer(transfer.transferId)?.state)
    }

    @Test
    fun retryOnAPermanentlyFailedUploadMakesItWaitAgain() = runTest {
        // QA-BUG-0295: a failed upload is not "waiting" (the book row says Failed, with Retry); Retry puts it back in the count.
        val bytes = "failed then retried".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val importedBook = uploadSource(contentHash, bytes.size.toLong())
        val failed = uploadTransfer(contentHash, bytes.size.toLong()).copy(
            state = "failed",
            attemptCount = 3,
            lastError = "file_too_large",
        )
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(contentHash, bytes.size.toLong()),
        )
        val fileStore = InMemoryFileStore().apply { files[importedBook.filePath] = bytes }
        val fixture = uploadFixture(failed, importedBook, transport, fileStore)

        fixture.engine.retry(failed.transferId)

        val afterRetry = requireNotNull(fixture.database.getTransfer(failed.transferId))
        assertNotEquals("failed", afterRetry.state)
        assertNull(afterRetry.lastError)
        assertEquals(0, afterRetry.attemptCount)
        fixture.database.completedTransfer.await()
        assertEquals("completed", fixture.database.getTransfer(failed.transferId)?.state)
    }

    @Test
    fun concurrentEnqueueUploadCallsCreateOneTransferRow() = runTest {
        val bytes = "double tap source".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val importedBook = uploadSource(contentHash, bytes.size.toLong())
        val database = FakeCloudFilesDatabase()
        val fileStore = InMemoryFileStore().apply { files[importedBook.filePath] = bytes }
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(contentHash, bytes.size.toLong()),
        )
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(importedBook),
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = listOf(transport),
            fileStore = fileStore,
        )

        val ids = coroutineScope {
            listOf(
                async { engine.enqueueUpload(SERVER_ID, importedBook.libraryBookId, importedBook.mediaType, UploadRightsAttestation("now", "terms", "rights")) },
                async { engine.enqueueUpload(SERVER_ID, importedBook.libraryBookId, importedBook.mediaType, UploadRightsAttestation("now", "terms", "rights")) },
            ).map { deferred -> deferred.await() }
        }
        database.completedTransfer.await()

        assertEquals(ids.first(), ids.last())
        assertEquals(1, database.insertedTransfers.size)
    }

    @Test
    fun backupAllSkipsCloudDownloadedReplicasAndCountsPerBookFailures() = runTest {
        val uploadBytes = "imported original".encodeToByteArray()
        val uploadHash = sha256(uploadBytes).toHexString()
        val missingBytes = "not linked yet".encodeToByteArray()
        val missingHash = sha256(missingBytes).toHexString()
        val uploadGate = CompletableDeferred<Unit>()
        val uploadedBook = uploadSource(
            uploadHash,
            uploadBytes.size.toLong(),
            filePath = "/library/imported.epub",
        )
        val cloudReplica = uploadSource(
            uploadHash,
            uploadBytes.size.toLong(),
            libraryBookId = RESTORED_BOOK_ID,
            filePath = "/library/restored.epub",
            origin = DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD,
        )
        val unlinkedImport = uploadSource(
            missingHash,
            missingBytes.size.toLong(),
            libraryBookId = UNSYNCED_BOOK_ID,
            filePath = "/library/unsynced.epub",
        )
        val deviceFiles = FakeDeviceFilesDatabase(uploadedBook, cloudReplica, unlinkedImport)
        // The unsynced book has no remote revision yet, so it can't be uploaded.
        val libraryDatabase = FakeLibraryBooksDatabase(
            testLibraryBook(LIBRARY_BOOK_ID),
            testLibraryBook(RESTORED_BOOK_ID),
            testLibraryBook(UNSYNCED_BOOK_ID, remoteRevision = null),
        )
        val fileStore = InMemoryFileStore().apply {
            files[uploadedBook.filePath] = uploadBytes
            files[cloudReplica.filePath] = uploadBytes
            files[unlinkedImport.filePath] = missingBytes
        }
        val transport = UploadPathTransport(
            payload = uploadBytes,
            file = uploadedFile(uploadHash, uploadBytes.size.toLong()),
            uploadGate = uploadGate,
        )
        val database = FakeCloudFilesDatabase()
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = libraryDatabase,
            transports = listOf(transport),
            fileStore = fileStore,
        )

        val result = engine.backupAll(
            SERVER_ID,
            UploadRightsAttestation("now", "terms", "rights"),
        )
        uploadGate.complete(Unit)
        database.completedTransfer.await()

        assertEquals(BackupAllResult(queuedCount = 1, failedCount = 1), result)
        assertEquals(
            listOf(LIBRARY_BOOK_ID),
            database.insertedTransfers.map { transfer -> transfer.libraryBookId },
        )
    }

    @Test
    fun backupAllNeverUploadsCatalogueDownloads() = runTest {
        val bytes = "catalogue download".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val catalogueFile = uploadSource(
            contentHash,
            bytes.size.toLong(),
            origin = DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD,
        )
        val database = FakeCloudFilesDatabase()
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(contentHash, bytes.size.toLong()))
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(catalogueFile),
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = listOf(transport),
            fileStore = InMemoryFileStore().apply { files[catalogueFile.filePath] = bytes },
        )

        val result = engine.backupAll(SERVER_ID, UploadRightsAttestation("now", "terms", "rights"))

        assertEquals(BackupAllResult(queuedCount = 0, failedCount = 0), result)
        assertTrue(database.insertedTransfers.isEmpty())
        assertEquals(0, transport.reserveCalls)
    }

    /** Owner, 2026-11-13 ("Phone only"): a book kept from a removed server is never backed up by itself (QA-BUG-0187). */
    @Test
    fun backupAllNeverUploadsBooksKeptFromARemovedServer() = runTest {
        val bytes = "server download".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val keptFile = uploadSource(
            contentHash,
            bytes.size.toLong(),
            origin = DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD,
        )
        val database = FakeCloudFilesDatabase()
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(contentHash, bytes.size.toLong()))
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(keptFile),
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = listOf(transport),
            fileStore = InMemoryFileStore().apply { files[keptFile.filePath] = bytes },
        )

        val result = engine.backupAll(SERVER_ID, UploadRightsAttestation("now", "terms", "rights"))

        assertEquals(BackupAllResult(queuedCount = 0, failedCount = 0), result)
        assertTrue(database.insertedTransfers.isEmpty())
        assertEquals(0, transport.reserveCalls)
    }

    /** Owner, 2026-11-13 ("Phone only"): not even the person's own "Back up" sends a kept server book (QA-BUG-0187). */
    @Test
    fun explicitBackupOfABookKeptFromARemovedServerIsRefused() = runTest {
        val bytes = "server download".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val keptFile = uploadSource(contentHash, bytes.size.toLong(), origin = DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD)
        val database = FakeCloudFilesDatabase()
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(contentHash, bytes.size.toLong()))
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(keptFile),
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = listOf(transport),
            fileStore = InMemoryFileStore().apply { files[keptFile.filePath] = bytes },
        )

        assertFailsWith<BookFileTransferRejectedException> {
            engine.enqueueUpload(SERVER_ID, keptFile.libraryBookId, keptFile.mediaType, UploadRightsAttestation("now", "terms", "rights"))
        }
        assertTrue(database.insertedTransfers.isEmpty())
        assertEquals(0, transport.reserveCalls)
    }

    @Test
    fun explicitBackupOfACatalogueDownloadCarriesTheRightsAttestation() = runTest {
        val bytes = "catalogue download".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val catalogueFile = uploadSource(
            contentHash,
            bytes.size.toLong(),
            origin = DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD,
        )
        val database = FakeCloudFilesDatabase()
        val deviceFiles = FakeDeviceFilesDatabase(catalogueFile)
        val checker = FakeEpubFileChecker(EpubFileCheck.Valid)
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = listOf(
                UploadPathTransport(payload = bytes, file = uploadedFile(contentHash, bytes.size.toLong())),
            ),
            fileStore = InMemoryFileStore().apply { files[catalogueFile.filePath] = bytes },
            epubFileChecker = checker,
        )

        val transferId = engine.enqueueUpload(
            SERVER_ID,
            catalogueFile.libraryBookId,
            catalogueFile.mediaType,
            UploadRightsAttestation("now", "terms", "rights"),
        )
        database.completedTransfer.await()

        val queued = database.insertedTransfers.single()
        assertEquals(transferId, queued.transferId)
        assertEquals("upload", queued.direction)
        assertTrue("rights" in queued.rightsAttestation.orEmpty(), queued.rightsAttestation)
        assertEquals("catalogue_download", deviceFiles.files.value.single().origin)
        assertEquals(listOf(catalogueFile.filePath), checker.checkedPaths)
    }

    @Test
    fun explicitBackupOfACatalogueDownloadIsRefusedUntilItsMetadataHasSynced() = runTest {
        val bytes = "catalogue download".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val catalogueFile = uploadSource(
            contentHash,
            bytes.size.toLong(),
            origin = DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD,
        )
        val database = FakeCloudFilesDatabase()
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(catalogueFile),
            // Its details have not reached Parrot Cloud yet, so the book has no remote revision.
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID, remoteRevision = null)),
            transports = listOf(
                UploadPathTransport(payload = bytes, file = uploadedFile(contentHash, bytes.size.toLong())),
            ),
            fileStore = InMemoryFileStore().apply { files[catalogueFile.filePath] = bytes },
        )

        assertFailsWith<IllegalStateException> {
            engine.enqueueUpload(
                SERVER_ID,
                catalogueFile.libraryBookId,
                catalogueFile.mediaType,
                UploadRightsAttestation("now", "terms", "rights"),
            )
        }
        assertTrue(database.insertedTransfers.isEmpty())
    }

    @Test
    fun narratedEpubIsRejectedBeforeCloudNetworkCalls() = runTest {
        val bytes = "narrated EPUB".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val database = FakeCloudFilesDatabase()
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(source),
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = listOf(transport),
            fileStore = InMemoryFileStore().apply { files[source.filePath] = bytes },
        )

        val exception = assertFailsWith<BookFileTransferRejectedException> {
            engine.enqueueUpload(SERVER_ID, source.libraryBookId, source.mediaType, UploadRightsAttestation("now", "terms", "rights"))
        }

        assertEquals("narrated_edition", exception.reason)
        assertEquals(0, transport.reserveCalls)
        assertTrue(database.insertedTransfers.isEmpty())
    }

    @Test
    fun retryOfAnExistingNarratedUploadRowIsRefusedAndNothingUploads() = runTest {
        val bytes = "narrated retry".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transfer = uploadTransfer(hash, bytes.size.toLong()).copy(mediaType = "readaloud", state = "failed", lastError = "network")
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val fixture = uploadFixture(transfer, source, transport, InMemoryFileStore().apply { files[source.filePath] = bytes })

        assertFailsWith<BookFileTransferRejectedException> { fixture.engine.retry(transfer.transferId) }

        withContext(Dispatchers.Default) { withTimeoutOrNull(300) { fixture.database.completedTransfer.await() } }
        assertEquals(0, transport.reserveCalls)
        assertNull(fixture.database.getTransfer(transfer.transferId))
    }

    @Test
    fun resumedNarratedUploadRowIsCancelledWithoutUploading() = runTest {
        val bytes = "narrated resume".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transfer = uploadTransfer(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val fixture = uploadFixture(transfer, source, transport, InMemoryFileStore().apply { files[source.filePath] = bytes })

        fixture.engine.recoverPendingTransfers()

        withContext(Dispatchers.Default) { withTimeoutOrNull(300) { fixture.database.completedTransfer.await() } }
        assertEquals(0, transport.reserveCalls)
        assertNull(fixture.database.getTransfer(transfer.transferId))
    }

    @Test
    fun aNarratedUploadRowDoesNotEraseAnAvailableCloudFileState() = runTest {
        // QA-BUG-0559: a book uploaded before the narrated rule keeps its AVAILABLE copy when the stale row is dropped.
        val bytes = "narrated legacy".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transfer = uploadTransfer(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val fixture = uploadFixture(transfer, source, transport, InMemoryFileStore().apply { files[source.filePath] = bytes })
        fixture.database.markAllAvailable()

        fixture.engine.recoverPendingTransfers()

        withContext(Dispatchers.Default) { withTimeoutOrNull(300) { fixture.database.completedTransfer.await() } }
        assertNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals(listOf("available"), fixture.database.fileStates.map { state -> state.status })
    }

    @Test
    fun anAvailableStateThatAppearsAfterTheCheckSurvivesARecoveredNarratedRow() = runTest {
        // QA-BUG-0559 round 2: a concurrent update between the AVAILABLE check and the delete must not lose the state.
        val bytes = "narrated race".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transfer = uploadTransfer(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val fixture = uploadFixture(transfer, source, transport, InMemoryFileStore().apply { files[source.filePath] = bytes })
        fixture.database.beforeFileStateDelete = { fixture.database.markAllAvailable() }

        fixture.engine.recoverPendingTransfers()

        assertNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals(listOf("available"), fixture.database.fileStates.map { state -> state.status })
    }

    @Test
    fun anAvailableStateThatAppearsAfterTheCheckSurvivesARetriedNarratedRow() = runTest {
        val bytes = "narrated race retry".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transfer = uploadTransfer(hash, bytes.size.toLong()).copy(mediaType = "readaloud", state = "failed", lastError = "network")
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val fixture = uploadFixture(transfer, source, transport, InMemoryFileStore().apply { files[source.filePath] = bytes })
        fixture.database.beforeFileStateDelete = { fixture.database.markAllAvailable() }

        assertFailsWith<BookFileTransferRejectedException> { fixture.engine.retry(transfer.transferId) }

        assertNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals(listOf("available"), fixture.database.fileStates.map { state -> state.status })
    }

    @Test
    fun aNarratedUploadRowThatLeftAPendingFileStateTakesItAway() = runTest {
        val bytes = "narrated pending".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val transfer = uploadTransfer(hash, bytes.size.toLong()).copy(mediaType = "readaloud", state = "failed", lastError = "network")
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val fixture = uploadFixture(transfer, source, transport, InMemoryFileStore().apply { files[source.filePath] = bytes })

        fixture.engine.recoverPendingTransfers()

        assertNull(fixture.database.getTransfer(transfer.transferId))
        assertTrue(fixture.database.fileStates.isEmpty())
    }

    @Test
    fun aFailedNormalUploadRowIsKeptByRecovery() = runTest {
        val bytes = "normal failed".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong())
        val transfer = uploadTransfer(hash, bytes.size.toLong()).copy(state = "failed", lastError = "network")
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val fixture = uploadFixture(transfer, source, transport, InMemoryFileStore().apply { files[source.filePath] = bytes })

        fixture.engine.recoverPendingTransfers()

        assertEquals("failed", fixture.database.getTransfer(transfer.transferId)?.state)
        assertEquals(1, fixture.database.fileStates.size)
        assertEquals(0, transport.reserveCalls)
    }

    @Test
    fun backupAllSkipsNarratedEpubsWithoutCountingThem() = runTest {
        val bytes = "narrated bulk".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong()).copy(mediaType = "readaloud")
        val database = FakeCloudFilesDatabase()
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(source),
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = listOf(transport),
            fileStore = InMemoryFileStore().apply { files[source.filePath] = bytes },
        )

        val result = engine.backupAll(SERVER_ID, UploadRightsAttestation("now", "terms", "rights"))

        assertEquals(BackupAllResult(queuedCount = 0, failedCount = 0), result)
        assertEquals(0, transport.reserveCalls)
    }

    @Test
    fun protectedEpubIsRejectedBeforeCloudNetworkCalls() = runTest {
        val bytes = "protected EPUB".encodeToByteArray()
        val hash = sha256(bytes).toHexString()
        val source = uploadSource(hash, bytes.size.toLong())
        val database = FakeCloudFilesDatabase()
        val transport = UploadPathTransport(payload = bytes, file = uploadedFile(hash, bytes.size.toLong()))
        val checker = FakeEpubFileChecker(EpubFileCheck.Protected)
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(source),
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(LIBRARY_BOOK_ID)),
            transports = listOf(transport),
            fileStore = InMemoryFileStore().apply { files[source.filePath] = bytes },
            epubFileChecker = checker,
        )

        val exception = assertFailsWith<BookFileTransferRejectedException> {
            engine.enqueueUpload(SERVER_ID, source.libraryBookId, source.mediaType, UploadRightsAttestation("now", "terms", "rights"))
        }

        assertEquals("protected_file", exception.reason)
        assertEquals(listOf(source.filePath), checker.checkedPaths)
        assertEquals(0, transport.reserveCalls)
        assertTrue(database.insertedTransfers.isEmpty())
    }

    @Test
    fun invalidatingACloudFileKeepsACatalogueDownloadWithTheSameBytes() = runTest {
        val fileState = CloudBookFileEntity(
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "ebook",
            relativePath = "",
            fileName = "book.epub",
            status = "available",
            sizeBytes = 512,
            contentHash = "hash",
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
            updatedAt = "before",
        )
        val catalogueFile = testDeviceFile(
            libraryBookId = LIBRARY_BOOK_ID,
            filePath = "/library/catalogue.epub",
            origin = DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD,
        )
        val deviceFiles = FakeDeviceFilesDatabase(catalogueFile)
        val fileStore = InMemoryFileStore().apply { files[catalogueFile.filePath] = byteArrayOf(1) }
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = FakeCloudFilesDatabase(initialFileState = fileState),
            deviceFilesDatabase = deviceFiles,
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = emptyList(),
            fileStore = fileStore,
        )

        engine.invalidateCloudFile("cloud-file")

        assertEquals(listOf(catalogueFile), deviceFiles.files.value)
        assertTrue(catalogueFile.filePath in fileStore.files)
    }

    @Test
    fun aggregateReportsMixedDirectionsAndIgnoresTerminalFailures() = runTest {
        val upload = activeTransfer().copy(state = "transferring", direction = "upload")
        val database = FakeCloudFilesDatabase(upload)
        database.insertTransfer(
            upload.copy(
                transferId = "download-transfer",
                direction = "download",
                state = "pending",
                bytesTransferred = 12,
                sizeBytes = 64,
            ),
        )
        database.insertTransfer(upload.copy(transferId = "failed-transfer", state = "failed", lastError = "file_exists"))
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(),
            libraryBooksDatabase = FakeLibraryBooksDatabase(),
            transports = listOf(ReservationRetryTransport(UploadReservationResult.Rejected("unused"))),
            downloadTransports = listOf(FailingDownloadTransport()),
        )

        val status = requireNotNull(engine.observe().first())

        assertEquals(SyncPhase.TRANSFERRING_FILES, status.phase)
        assertEquals(2, status.activeItems)
        assertEquals(2, status.totalItems)
        assertNull(status.error)
        assertEquals(false, status.canRetry)
    }

    @Test
    fun serverDedupeCompletesWithoutStartingAnUpload() = runTest {
        val bytes = "deduplicated epub".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val existingFile = uploadedFile(contentHash, bytes.size.toLong(), "deduped-file")
        val transfer = uploadTransfer(contentHash, bytes.size.toLong())
        val transport = UploadPathTransport(
            payload = bytes,
            file = existingFile,
            reservationResult = UploadReservationResult.AlreadyAvailable(existingFile),
        )
        val fixture = uploadFixture(transfer, uploadSource(contentHash, bytes.size.toLong()), transport)

        fixture.engine.processTransfer(transfer.transferId)

        assertEquals("completed", fixture.database.getTransfer(transfer.transferId)?.state)
        assertEquals(1, transport.reserveCalls)
        assertEquals(0, transport.uploadCalls)
        assertEquals(0, transport.finalizeCalls)
        assertEquals("deduped-file", fixture.database.fileStates.single().cloudBookFileId)
    }

    @Test
    fun theServersBookStorageOffRefusalEndsTheTransferWithoutAMessage() = runTest {
        val bytes = "sync only epub".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(contentHash, bytes.size.toLong())
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(contentHash, bytes.size.toLong()),
            reservationResult = UploadReservationResult.Rejected(CLOUD_BOOK_STORAGE_OFF),
        )
        val storage = RefreshCountingBookStorage()
        val fixture = uploadFixture(
            transfer, uploadSource(contentHash, bytes.size.toLong()), transport, cloudBookStorage = storage,
        )

        fixture.engine.processTransfer(transfer.transferId)

        // No failed row for the user to see, no retry timer, nothing uploaded; the flag is read again.
        assertNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals(0, transport.uploadCalls)
        assertEquals(1, storage.refreshes)
    }

    private class RefreshCountingBookStorage : CloudBookStorage {
        var refreshes = 0
        override val enabled = MutableStateFlow(false)
        override suspend fun refresh() {
            refreshes++
        }
    }

    @Test
    fun permanentReservationRejectionIsMappedToFailedWithoutBackoff() = runTest {
        val bytes = "rejected epub".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(contentHash, bytes.size.toLong())
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(contentHash, bytes.size.toLong()),
            reservationResult = UploadReservationResult.Rejected("content_blocked"),
        )
        val fixture = uploadFixture(transfer, uploadSource(contentHash, bytes.size.toLong()), transport)

        fixture.engine.processTransfer(transfer.transferId)

        val failed = requireNotNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals("failed", failed.state)
        assertEquals("content_blocked", failed.lastError)
        assertEquals(0, failed.attemptCount)
        assertNull(failed.nextAttemptAt)
        assertEquals(0, transport.uploadCalls)
    }

    @Test
    fun chapterAudioTheCloudAlreadyHoldsFailsOnceWithoutFailingSync() = runTest {
        // The same chapter and settings packed again is a new zip (fresh entry times),
        // so the server holds a different hash at the same path and answers file_exists.
        val bytes = "prepared chapter zip".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val path = "tts-prepared/${"a".repeat(64)}/${"b".repeat(64)}.zip"
        val transfer = uploadTransfer(contentHash, bytes.size.toLong()).copy(
            mediaType = PREPARED_AUDIO_MEDIA_TYPE,
            relativePath = path,
            sourcePath = "/outbox/b.zip",
        )
        val occupant = uploadedFile("c".repeat(64), 99, "occupant").copy(
            mediaType = PREPARED_AUDIO_MEDIA_TYPE,
            relativePath = path,
        )
        val transport = UploadPathTransport(
            payload = bytes,
            file = occupant,
            reservationResult = UploadReservationResult.Rejected("file_exists", existing = occupant),
        )
        val fixture = uploadFixture(transfer, uploadSource(contentHash, bytes.size.toLong()), transport)

        fixture.engine.processTransfer(transfer.transferId)

        val failed = requireNotNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals("failed", failed.state)
        assertEquals("file_exists", failed.lastError)
        assertNull(failed.nextAttemptAt)
        assertEquals(0, transport.uploadCalls)
        // The chapter reads as in the cloud, and the sync status is not an error.
        assertTrue(fixture.database.fileStates.any { it.relativePath == path && it.status == "available" })
        assertNull(fixture.engine.observe().first())

        // A book file that failed the same way still shows on the sync status.
        fixture.database.insertTransfer(transfer.copy(transferId = "book", mediaType = "EBOOK", relativePath = ""))
        fixture.database.updateTransfer(
            requireNotNull(fixture.database.getTransfer("book")).copy(state = "failed", lastError = "file_exists"),
        )
        assertEquals("file_exists", fixture.engine.observe().first()?.error)
    }

    @Test
    fun suspendedAccountFailsTheUploadWithoutRetry() = runTest {
        val bytes = "suspended epub".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(contentHash, bytes.size.toLong())
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(contentHash, bytes.size.toLong()),
            // How supabase-kt words a P0001 refusal: the Postgres message first, then code and request details.
            reserveException = IllegalStateException("cloud_account_suspended\nCode: P0001\nHint: null"),
        )
        val fixture = uploadFixture(transfer, uploadSource(contentHash, bytes.size.toLong()), transport)

        fixture.engine.processTransfer(transfer.transferId)

        val failed = requireNotNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals("failed", failed.state)
        assertEquals("cloud_account_suspended", failed.lastError)
        assertNull(failed.nextAttemptAt)
        assertEquals(0, transport.uploadCalls)
    }

    @Test
    fun localUploadBackoffUsesEveryCappedExponent() = runTest {
        val bytes = "retry epub".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val expectedDelays = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 64_000L, 64_000L)

        expectedDelays.forEachIndexed { attemptCount, expectedDelay ->
            val transfer = uploadTransfer(contentHash, bytes.size.toLong()).copy(attemptCount = attemptCount)
            val transport = UploadPathTransport(
                payload = bytes,
                file = uploadedFile(contentHash, bytes.size.toLong()),
                reserveException = IllegalStateException("network unavailable"),
            )
            val fixture = uploadFixture(transfer, uploadSource(contentHash, bytes.size.toLong()), transport)
            val beforeRetry = Clock.System.now().toEpochMilliseconds()

            fixture.engine.processTransfer(transfer.transferId)

            val pending = requireNotNull(fixture.database.getTransfer(transfer.transferId))
            val afterRetry = Clock.System.now().toEpochMilliseconds()
            val scheduledAt = Instant.parse(requireNotNull(pending.nextAttemptAt)).toEpochMilliseconds()
            assertEquals("pending", pending.state)
            assertEquals(attemptCount + 1, pending.attemptCount)
            assertTrue(
                scheduledAt in (beforeRetry + expectedDelay)..(afterRetry + expectedDelay),
                "attempt $attemptCount expected $expectedDelay ms, got ${scheduledAt - beforeRetry} ms",
            )
        }
    }

    @Test
    fun expiredPersistedUploadSessionIsClearedThenRecreatedOnRetry() = runTest {
        val bytes = "expired epub".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(contentHash, bytes.size.toLong()).copy(
            state = "transferring",
            cloudBookFileId = "old-cloud-file",
            uploadId = "old-reservation",
            storagePath = "old-storage-path",
            tusUploadUrl = "https://cloud.example/expired-session",
            tusExpiresAt = "yesterday",
            bytesTransferred = 4,
        )
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(contentHash, bytes.size.toLong()),
            finalizeFailureFirst = "upload_expired",
            expireWhenResuming = true,
        )
        val fixture = uploadFixture(transfer, uploadSource(contentHash, bytes.size.toLong()), transport)

        fixture.engine.processTransfer(transfer.transferId)

        val retryable = requireNotNull(fixture.database.getTransfer(transfer.transferId))
        assertEquals("pending", retryable.state)
        assertEquals(1, retryable.attemptCount)
        assertNull(retryable.tusUploadUrl)
        assertNull(retryable.tusExpiresAt)
        assertEquals(0L, retryable.bytesTransferred)

        fixture.engine.retry(transfer.transferId)
        fixture.database.completedTransfer.await()

        assertEquals(listOf("https://cloud.example/expired-session", null), transport.resumeUrls)
        assertEquals("completed", fixture.database.getTransfer(transfer.transferId)?.state)
        assertEquals(2, transport.reserveCalls)
        assertEquals(2, transport.uploadCalls)
    }

    @Test
    fun recoveryUsesPersistedReservationSessionAndOffsetAfterProcessRestart() = runTest {
        val bytes = "recovered upload".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        val transfer = uploadTransfer(contentHash, bytes.size.toLong()).copy(
            state = "transferring",
            cloudBookFileId = "persisted-cloud-file",
            uploadId = "persisted-reservation",
            storagePath = "persisted-storage-path",
            tusUploadUrl = "https://cloud.example/persisted-session",
            bytesTransferred = 5,
        )
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(contentHash, bytes.size.toLong()),
            finalizeFailureFirst = "upload_incomplete",
        )
        val fixture = uploadFixture(transfer, uploadSource(contentHash, bytes.size.toLong()), transport)

        fixture.engine.recoverPendingTransfers()
        fixture.database.completedTransfer.await()

        assertEquals(listOf<String?>("https://cloud.example/persisted-session"), transport.resumeUrls)
        assertEquals(listOf(5L), transport.resumeOffsets)
        assertEquals("completed", fixture.database.getTransfer(transfer.transferId)?.state)
    }

    private class FlagBookStorage(val flag: MutableStateFlow<Boolean>) : CloudBookStorage {
        override val enabled = flag
        override suspend fun refresh() = Unit
    }

    private fun pendingRecoveredUpload(): Triple<CloudFileTransferEntity, DeviceFileEntity, ByteArray> {
        val bytes = "queued while off".encodeToByteArray()
        val contentHash = sha256(bytes).toHexString()
        return Triple(
            uploadTransfer(contentHash, bytes.size.toLong()),
            uploadSource(contentHash, bytes.size.toLong()),
            bytes,
        )
    }

    @Test
    fun anInterruptedUploadResumesWhenBookStorageTurnsOnAfterLaunch() = runTest {
        val (transfer, source, bytes) = pendingRecoveredUpload()
        val flag = MutableStateFlow(false)
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(transfer.contentHash.orEmpty(), bytes.size.toLong()),
            uploadsEnabled = { flag.value },
        )
        val fixture = uploadFixture(transfer, source, transport, cloudBookStorage = FlagBookStorage(flag))

        backgroundScope.launch { fixture.engine.recoverPendingTransfersAndFollowBookStorage() }
        withContext(Dispatchers.Default) { delay(200) }
        assertEquals(0, transport.uploadCalls)
        flag.value = true

        withContext(Dispatchers.Default) { withTimeout(5_000) { fixture.database.completedTransfer.await() } }
        assertEquals("completed", fixture.database.getTransfer(transfer.transferId)?.state)
    }

    @Test
    fun anInterruptedUploadStaysQueuedWhileBookStorageStaysOff() = runTest {
        val (transfer, source, bytes) = pendingRecoveredUpload()
        val flag = MutableStateFlow(false)
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(transfer.contentHash.orEmpty(), bytes.size.toLong()),
            uploadsEnabled = { flag.value },
        )
        val fixture = uploadFixture(transfer, source, transport, cloudBookStorage = FlagBookStorage(flag))

        backgroundScope.launch { fixture.engine.recoverPendingTransfersAndFollowBookStorage() }
        withContext(Dispatchers.Default) { delay(300) }

        assertEquals(0, transport.uploadCalls)
        assertEquals("pending", fixture.database.getTransfer(transfer.transferId)?.state)
    }

    @Test
    fun queuedUploadsDoNotShowAsSyncStatusWhileBookStorageIsOffButResumeWhenOn() = runTest {
        val (transfer, source, bytes) = pendingRecoveredUpload()
        val flag = MutableStateFlow(false)
        val transport = UploadPathTransport(
            payload = bytes,
            file = uploadedFile(transfer.contentHash.orEmpty(), bytes.size.toLong()),
            uploadsEnabled = { flag.value },
        )
        val fixture = uploadFixture(transfer, source, transport, cloudBookStorage = FlagBookStorage(flag))

        assertNull(fixture.engine.observe().first())
        assertEquals("pending", fixture.database.getTransfer(transfer.transferId)?.state)

        flag.value = true
        assertEquals(SyncPhase.UPLOADING_FILES, fixture.engine.observe().first()?.phase)
    }

    private fun uploadFixture(
        transfer: CloudFileTransferEntity,
        source: DeviceFileEntity,
        transport: UploadPathTransport,
        fileStore: InMemoryFileStore = InMemoryFileStore(),
        analytics: Analytics? = null,
        cloudBookStorage: CloudBookStorage? = null,
    ): UploadFixture {
        val fileState = CloudBookFileEntity(
            libraryBookId = transfer.libraryBookId,
            cloudBookFileId = transfer.cloudBookFileId ?: "pending-file",
            mediaType = transfer.mediaType,
            relativePath = "",
            fileName = "book.epub",
            status = "upload_pending",
            sizeBytes = transfer.sizeBytes,
            contentHash = transfer.contentHash.orEmpty(),
            contentHashAlgorithm = transfer.contentHashAlgorithm.orEmpty(),
            remoteRevision = 0,
            updatedAt = "before",
        )
        val database = FakeCloudFilesDatabase(transfer, fileState)
        val engine = BookFileTransferEngine(
            cloudFilesDatabase = database,
            deviceFilesDatabase = FakeDeviceFilesDatabase(source),
            libraryBooksDatabase = FakeLibraryBooksDatabase(testLibraryBook(transfer.libraryBookId)),
            transports = listOf(transport),
            fileStore = fileStore,
            analytics = analytics,
            cloudBookStorage = cloudBookStorage,
        )
        return UploadFixture(engine, database)
    }

    private fun uploadSource(
        contentHash: String,
        sizeBytes: Long,
        libraryBookId: String = LIBRARY_BOOK_ID,
        filePath: String = "/library/book.epub",
        origin: String = DeviceFileEntity.ORIGIN_IMPORT,
    ) = testDeviceFile(
        libraryBookId = libraryBookId,
        mediaType = "EBOOK",
        filePath = filePath,
        contentHash = contentHash,
        fileSize = sizeBytes,
        origin = origin,
    )

    private data class UploadFixture(
        val engine: BookFileTransferEngine,
        val database: FakeCloudFilesDatabase,
    )

    private fun uploadTransfer(contentHash: String, sizeBytes: Long) = activeTransfer().copy(
        direction = "upload",
        libraryBookId = LIBRARY_BOOK_ID,
        cloudBookFileId = null,
        sizeBytes = sizeBytes,
        bytesTransferred = 0,
        contentHash = contentHash,
        contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
        uploadId = null,
        storagePath = null,
        tusUploadUrl = null,
        tusExpiresAt = null,
        rightsAttestation = """{"attested_at":"2026-09-24T00:00:00Z","tos_version":"test","attestation_version":"test"}""",
        state = "pending",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
    )

    private fun uploadedFile(
        contentHash: String,
        sizeBytes: Long,
        cloudBookFileId: String = "uploaded-file",
    ) = CloudBookFileRecord(
        cloudBookFileId = cloudBookFileId,
        mediaType = "EBOOK",
        relativePath = "",
        fileName = "book.epub",
        status = "available",
        sizeBytes = sizeBytes,
        contentHash = contentHash,
        contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
        remoteRevision = 1,
    )

    private class UploadPathTransport(
        private val payload: ByteArray,
        private val file: CloudBookFileRecord,
        private val reservationResult: UploadReservationResult = UploadReservationResult.Reserved(
            UploadReservation(
                uploadId = "new-reservation",
                cloudBookFileId = file.cloudBookFileId,
                storagePath = "users/test/books/book/file.epub",
                uploadEndpoint = "https://cloud.example/upload",
            ),
        ),
        private val reserveException: Exception? = null,
        private val finalizeFailureFirst: String? = null,
        private val expireWhenResuming: Boolean = false,
        private val uploadGate: CompletableDeferred<Unit>? = null,
        private val listedCloudFiles: List<CloudBookFileRecord>? = null,
        override val serverId: String = SERVER_ID,
        private val uploadsEnabled: () -> Boolean = { true },
    ) : BookFileTransferTransport {
        override val capabilities
            get() = TransferTransportCapabilities(
                resumeMode = TransferResumeMode.ByteOffset,
                supportsClientSuppliedId = false,
                supportsReplaceInPlace = false,
                supportsUpload = uploadsEnabled(),
            )
        var reserveCalls = 0
        var uploadCalls = 0
        var finalizeCalls = 0
        val resumeUrls = mutableListOf<String?>()
        val resumeOffsets = mutableListOf<Long>()

        override suspend fun reserve(request: BookFileUploadRequest): UploadReservationResult {
            reserveCalls++
            reserveException?.let { throw it }
            return reservationResult
        }

        override suspend fun upload(
            request: BookFileUploadRequest,
            reservation: UploadReservation,
            resumeUrl: String?,
            resumeOffset: Long,
            onSession: suspend (url: String, expiresAt: String?) -> Unit,
            onHashReset: suspend () -> Unit,
            onChunkHashed: suspend (bytes: ByteArray) -> Unit,
            onProgress: suspend (bytesTransferred: Long) -> Unit,
        ): UploadSessionResult {
            uploadCalls++
            resumeUrls += resumeUrl
            resumeOffsets += resumeOffset
            uploadGate?.await()
            if (expireWhenResuming && resumeUrl != null) {
                throw BookFileTransferSessionExpiredException()
            }
            val sessionUrl = resumeUrl ?: "https://cloud.example/session-$uploadCalls"
            onSession(sessionUrl, "tomorrow")
            onChunkHashed(payload)
            onProgress(request.sizeBytes)
            return UploadSessionResult(sessionUrl, "tomorrow", request.sizeBytes)
        }

        override suspend fun finalize(
            reservation: UploadReservation,
            request: BookFileUploadRequest,
        ): CloudBookFileRecord {
            finalizeCalls++
            if (finalizeCalls == 1 && finalizeFailureFirst != null) {
                throw BookFileTransferRejectedException(finalizeFailureFirst)
            }
            return file
        }

        override suspend fun cancel(reservation: UploadReservation?, resumeUrl: String?) = Unit

        override suspend fun listCloudFilesForBook(libraryBookId: String) = listedCloudFiles
    }

    private class FakeCloudFilesDatabase(
        initialTransfer: CloudFileTransferEntity? = null,
        initialFileState: CloudBookFileEntity? = null,
    ) : CloudFilesDatabase {
        private val transfers = mutableMapOf<String, CloudFileTransferEntity>().apply {
            initialTransfer?.let { put(it.transferId, it) }
        }
        val fileStates = mutableListOf<CloudBookFileEntity>().apply {
            initialFileState?.let(::add)
        }
        /** MutableList.replaceAll is JVM-only (the iPhone test compile refused it). */
        fun markAllAvailable() = fileStates.indices.forEach { fileStates[it] = fileStates[it].copy(status = "available") }
        val insertedTransfers = mutableListOf<CloudFileTransferEntity>()
        val failedTransfer = CompletableDeferred<CloudFileTransferEntity>()
        val completedTransfer = CompletableDeferred<CloudFileTransferEntity>()
        /** Runs right before a file state is deleted: a concurrent update that lands between the engine's read and its delete. */
        var beforeFileStateDelete: (() -> Unit)? = null

        override suspend fun upsertFileState(file: CloudBookFileEntity) {
            fileStates.removeAll {
                it.libraryBookId == file.libraryBookId &&
                    it.mediaType == file.mediaType &&
                    it.relativePath == file.relativePath
            }
            fileStates += file
        }

        override suspend fun getFileStates(libraryBookId: String): List<CloudBookFileEntity> =
            fileStates.filter { it.libraryBookId == libraryBookId }

        override suspend fun getFileStateById(cloudBookFileId: String): CloudBookFileEntity? =
            fileStates.firstOrNull { it.cloudBookFileId == cloudBookFileId }

        override suspend fun findFileStateByHash(algorithm: String, hash: String): CloudBookFileEntity? =
            fileStates.firstOrNull { it.contentHashAlgorithm == algorithm && it.contentHash == hash }

        override fun observeFileStates(): Flow<List<CloudBookFileEntity>> = flowOf(fileStates.toList())

        override suspend fun deleteFileState(libraryBookId: String, mediaType: String, relativePath: String) {
            beforeFileStateDelete?.invoke()
            fileStates.removeAll {
                it.libraryBookId == libraryBookId && it.mediaType == mediaType && it.relativePath == relativePath
            }
        }

        override suspend fun deleteFileStateUnlessStatus(libraryBookId: String, mediaType: String, relativePath: String, keptStatus: String) {
            beforeFileStateDelete?.invoke()
            fileStates.removeAll {
                it.libraryBookId == libraryBookId && it.mediaType == mediaType && it.relativePath == relativePath && it.status != keptStatus
            }
        }

        override suspend fun insertTransfer(transfer: CloudFileTransferEntity) {
            insertedTransfers += transfer
            transfers[transfer.transferId] = transfer
        }

        override suspend fun getTransfer(transferId: String): CloudFileTransferEntity? = transfers[transferId]

        override suspend fun updateTransfer(transfer: CloudFileTransferEntity) {
            transfers[transfer.transferId] = transfer
            if (transfer.state == "failed") failedTransfer.complete(transfer)
            if (transfer.state == "completed") completedTransfer.complete(transfer)
        }

        override suspend fun deleteTransfer(transferId: String) {
            transfers.remove(transferId)
        }

        override suspend fun getTransfers(serverId: String, states: List<String>): List<CloudFileTransferEntity> =
            transfers.values.filter { it.serverId == serverId && it.state in states }

        override suspend fun getTransfersForCloudFile(
            cloudBookFileId: String,
        ): List<CloudFileTransferEntity> =
            transfers.values.filter { it.cloudBookFileId == cloudBookFileId }

        override fun observeTransfers(serverId: String, libraryBookId: String): Flow<List<CloudFileTransferEntity>> =
            flowOf(transfers.values.filter { it.serverId == serverId && it.libraryBookId == libraryBookId })

        override fun observeActiveTransfers(): Flow<List<CloudFileTransferEntity>> = flowOf(transfers.values.toList())

        override fun observeAllTransfers(): Flow<List<CloudFileTransferEntity>> = flowOf(transfers.values.toList())

        override suspend fun clearAllData() {
            transfers.clear()
            fileStates.clear()
        }
    }

    private class CheckingCancelTransport(
        private val database: FakeCloudFilesDatabase,
    ) : BookFileTransferTransport {
        override val serverId: String = SERVER_ID
        override val capabilities = TransferTransportCapabilities(
            resumeMode = TransferResumeMode.ByteOffset,
            supportsClientSuppliedId = false,
            supportsReplaceInPlace = false,
            supportsUpload = true,
        )
        var cancelledReservationId: String? = null
            private set

        override suspend fun reserve(request: BookFileUploadRequest): UploadReservationResult =
            error("reserve is not used by cancellation")

        override suspend fun upload(
            request: BookFileUploadRequest,
            reservation: UploadReservation,
            resumeUrl: String?,
            resumeOffset: Long,
            onSession: suspend (url: String, expiresAt: String?) -> Unit,
            onHashReset: suspend () -> Unit,
            onChunkHashed: suspend (bytes: ByteArray) -> Unit,
            onProgress: suspend (bytesTransferred: Long) -> Unit,
        ): UploadSessionResult = error("upload is not used by cancellation")

        override suspend fun finalize(
            reservation: UploadReservation,
            request: BookFileUploadRequest,
        ): CloudBookFileRecord = error("finalize is not used by cancellation")

        override suspend fun cancel(reservation: UploadReservation?, resumeUrl: String?) {
            assertEquals("cancelled", database.getTransfer(TRANSFER_ID)?.state)
            cancelledReservationId = reservation?.uploadId
            error("remote cleanup is temporarily unavailable")
        }
    }

    private class ResumingDownloadTransport : BookFileDownloadTransport {
        override val serverId: String = SERVER_ID
        override val supportsDownload: Boolean = true
        var requestedOffset: Long? = null

        override suspend fun download(
            request: BookFileDownloadRequest,
            resumeOffset: Long,
            onResponseOffset: suspend (offset: Long) -> Unit,
            onChunk: suspend (bytes: ByteArray) -> Unit,
        ) {
            requestedOffset = resumeOffset
            onResponseOffset(resumeOffset)
            onChunk("cdef".encodeToByteArray())
        }
    }

    private class FailingDownloadTransport : BookFileDownloadTransport {
        override val serverId: String = SERVER_ID
        override val supportsDownload: Boolean = true

        override suspend fun download(
            request: BookFileDownloadRequest,
            resumeOffset: Long,
            onResponseOffset: suspend (offset: Long) -> Unit,
            onChunk: suspend (bytes: ByteArray) -> Unit,
        ) {
            error("network unavailable")
        }
    }

    private class HashMismatchedUploadTransport : BookFileTransferTransport {
        override val serverId: String = SERVER_ID
        override val capabilities = TransferTransportCapabilities(
            resumeMode = TransferResumeMode.ByteOffset,
            supportsClientSuppliedId = false,
            supportsReplaceInPlace = false,
            supportsUpload = true,
        )

        override suspend fun reserve(request: BookFileUploadRequest): UploadReservationResult =
            UploadReservationResult.Reserved(
                UploadReservation(
                    uploadId = "upload-1",
                    cloudBookFileId = "cloud-file",
                    storagePath = "users/test/books/test/file",
                    uploadEndpoint = "https://cloud.example/upload",
                ),
            )

        override suspend fun upload(
            request: BookFileUploadRequest,
            reservation: UploadReservation,
            resumeUrl: String?,
            resumeOffset: Long,
            onSession: suspend (url: String, expiresAt: String?) -> Unit,
            onHashReset: suspend () -> Unit,
            onChunkHashed: suspend (bytes: ByteArray) -> Unit,
            onProgress: suspend (bytesTransferred: Long) -> Unit,
        ): UploadSessionResult {
            onSession("https://cloud.example/session", null)
            onChunkHashed("different file contents".encodeToByteArray())
            onProgress(request.sizeBytes)
            return UploadSessionResult(
                uploadUrl = "https://cloud.example/session",
                expiresAt = null,
                bytesTransferred = request.sizeBytes,
            )
        }

        override suspend fun finalize(
            reservation: UploadReservation,
            request: BookFileUploadRequest,
        ): CloudBookFileRecord = error("Finalization is not expected after a hash mismatch")

        override suspend fun cancel(reservation: UploadReservation?, resumeUrl: String?) = Unit
    }

    private class ReservationRetryTransport(
        private val result: UploadReservationResult,
    ) : BookFileTransferTransport {
        override val serverId: String = SERVER_ID
        override val capabilities = TransferTransportCapabilities(
            resumeMode = TransferResumeMode.ByteOffset,
            supportsClientSuppliedId = false,
            supportsReplaceInPlace = false,
            supportsUpload = true,
        )

        override suspend fun reserve(request: BookFileUploadRequest): UploadReservationResult = result

        override suspend fun upload(
            request: BookFileUploadRequest,
            reservation: UploadReservation,
            resumeUrl: String?,
            resumeOffset: Long,
            onSession: suspend (url: String, expiresAt: String?) -> Unit,
            onHashReset: suspend () -> Unit,
            onChunkHashed: suspend (bytes: ByteArray) -> Unit,
            onProgress: suspend (bytesTransferred: Long) -> Unit,
        ): UploadSessionResult = error("Upload is not expected after a rejected reservation")

        override suspend fun finalize(
            reservation: UploadReservation,
            request: BookFileUploadRequest,
        ): CloudBookFileRecord = error("Finalization is not expected after a rejected reservation")

        override suspend fun cancel(reservation: UploadReservation?, resumeUrl: String?) = Unit
    }

    private class RecordingDeletionTransport : BookFileDeletionTransport {
        override val serverId: String = SERVER_ID
        var deletedFileId: String? = null

        override suspend fun delete(cloudBookFileId: String) {
            deletedFileId = cloudBookFileId
        }
    }

    private companion object {
        const val SERVER_ID = "test-cloud"
        const val LIBRARY_BOOK_ID = "55555555-5555-4555-8555-555555555555"
        const val RESTORED_BOOK_ID = "66666666-6666-4666-8666-666666666666"
        const val UNSYNCED_BOOK_ID = "77777777-7777-4777-8777-777777777777"
        const val TRANSFER_ID = "transfer-1"

        fun activeTransfer() = CloudFileTransferEntity(
            transferId = TRANSFER_ID,
            serverId = SERVER_ID,
            direction = "upload",
            libraryBookId = LIBRARY_BOOK_ID,
            cloudBookFileId = "cloud-file",
            mediaType = "EBOOK",
            stagingPath = null,
            sizeBytes = 512,
            bytesTransferred = 128,
            contentHash = "hash",
            contentHashAlgorithm = "sha-256-v1",
            uploadId = "reservation-1",
            storagePath = "object-path",
            tusUploadUrl = "https://cloud.example/session",
            tusExpiresAt = null,
            rightsAttestation = null,
            state = "transferring",
            attemptCount = 0,
            nextAttemptAt = null,
            lastError = null,
            createdAt = "before",
            updatedAt = "before",
        )
    }
}
