package com.retro99.books.data.transfer

import co.touchlab.kermit.Logger
import com.retro99.books.domain.BookFileTransfer.Companion.ACTIVE_STATES
import com.retro99.books.domain.BookFileTransfer.Companion.PENDING as STATE_PENDING
import com.retro99.books.domain.BookFileTransfer.Companion.TRANSFERRING as STATE_TRANSFERRING
import com.retro99.books.domain.BookFileTransfer.Companion.FINALIZING as STATE_FINALIZING
import com.retro99.books.domain.BookFileTransfer.Companion.VERIFYING as STATE_VERIFYING
import com.retro99.books.domain.BookFileTransfer.Companion.COMPLETED as STATE_COMPLETED
import com.retro99.books.domain.BookFileTransfer.Companion.FAILED as STATE_FAILED
import com.retro99.books.domain.BookFileTransfer.Companion.CANCELLED as STATE_CANCELLED
import com.retro99.books.domain.BookFileTransfer.Companion.ENDED_STATES as TERMINAL_STATES
import com.retro99.base.AppInitializer
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ProductAnalyticsEvent
import com.retro99.analytics.api.ProductOutcome
import com.retro99.analytics.api.BackupErrorCategory
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.Sha256Digest
import com.retro99.books.data.toHexString
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.CloudRoom
import com.retro99.books.domain.CloudRoomNews
import com.retro99.books.domain.CloudContentNotice
import com.retro99.books.domain.BookFileDownloadRequest
import com.retro99.books.domain.BookFileDownloadTransport
import com.retro99.books.domain.BookFileDeletionTransport
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.BookFileTransferTransport
import com.retro99.books.domain.BookFileUploadRequest
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.BookFileTransferSessionExpiredException
import com.retro99.books.domain.BookFileTransferDownloadIncompleteException
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.books.data.LibraryAudiobookDurations
import com.retro99.cloudaccount.domain.CLOUD_BOOK_STORAGE_OFF
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.domain.CloudStorageUsageRepository
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileChecker
import com.retro99.books.domain.UploadReservation
import com.retro99.books.domain.UploadReservationResult
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.books.domain.model.BookType
import com.retro99.sync.domain.FileTransferStatus
import com.retro99.sync.domain.FileTransferStatusSource
import com.retro99.user.api.UserRegistry
import com.retro99.sync.domain.SyncPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlin.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid
import kotlin.uuid.ExperimentalUuidApi

private val transferLog = Logger.withTag("BookFileTransfer")

@OptIn(ExperimentalUuidApi::class)
class BookFileTransferEngine(
    @Provided private val cloudFilesDatabase: CloudFilesDatabase,
    @Provided private val deviceFilesDatabase: DeviceFilesDatabase,
    @Provided private val libraryBooksDatabase: LibraryBooksDatabase,
    @Provided private val transports: List<BookFileTransferTransport>,
    @Provided private val downloadTransports: List<BookFileDownloadTransport> = emptyList(),
    @Provided private val deletionTransports: List<BookFileDeletionTransport> = emptyList(),
    @Provided private val downloadFinalizer: DownloadTransferFinalizer? = null,
    @Provided private val fileStore: BookFileTransferFileStore? = null,
    @Provided private val analytics: Analytics? = null,
    @Provided private val epubFileChecker: EpubFileChecker? = null,
    @Provided private val audioTracksDatabase: LibraryAudioTracksDatabase? = null,
    @Provided private val storageUsage: CloudStorageUsageRepository? = null,
    @Provided private val audiobookDurations: LibraryAudiobookDurations? = null,
    /** Read again when the server refuses an upload because book storage is off. */
    @Provided private val cloudBookStorage: CloudBookStorage? = null,
    /**
     * Where queued transfers run. Production keeps the default; a host test
     * passes its own so the queue it enqueued onto is one it can drive.
     */
    queueContext: CoroutineContext = Dispatchers.Default,
) : BookFileTransferManager, FileTransferStatusSource {
    private val scope = CoroutineScope(SupervisorJob() + queueContext)
    private val enqueueMutex = Mutex()
    private val jobsMutex = Mutex()
    private val jobs = mutableMapOf<String, Job>()
    private val retryTimers = mutableMapOf<String, Job>()
    private val transportByServer = transports.associateBy(BookFileTransferTransport::serverId)
    private val downloadTransportByServer = downloadTransports.associateBy(BookFileDownloadTransport::serverId)
    private val deletionTransportByServer = deletionTransports.associateBy(BookFileDeletionTransport::serverId)
    private val json = Json { ignoreUnknownKeys = true }

    /** Library audiobooks (media type `audiobook`) go through this, track by track; null where unwired. */
    private val audiobooks: LibraryAudiobookCloud? by lazy {
        audioTracksDatabase?.let { tracks ->
            LibraryAudiobookCloud(
                engine = this,
                scope = scope,
                cloudFiles = cloudFilesDatabase,
                deviceFiles = deviceFilesDatabase,
                libraryBooks = libraryBooksDatabase,
                tracks = tracks,
                fileStore = fileStore,
                storageUsage = storageUsage,
                durations = audiobookDurations,
            )
        }
    }

    private fun audiobooksFor(mediaType: String): LibraryAudiobookCloud? =
        audiobooks.takeIf { mediaType.equals(BookType.AUDIOBOOK.value, ignoreCase = true) }

    override fun supportsAudiobookFiles(): Boolean = audiobooks?.keepsAudiobooks == true

    override suspend fun backUpReplacedAudiobook(libraryBookId: String) {
        val cloud = audiobooks ?: return
        if (!supportsUpload(PARROT_CLOUD_SERVER_ID)) return
        // In the background: the import never waits on a delete or a join (K4).
        scope.launch {
            try {
                cloud.backUpReplaced(libraryBookId)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // The book is in; its Parrot Cloud state shows what is not backed up.
            }
        }
    }

    override fun observeLibraryAudiobook(serverId: String, libraryBookId: String): Flow<LibraryAudiobookCloudState> =
        audiobooks?.observe(serverId, libraryBookId) ?: flowOf(LibraryAudiobookCloudState.NotInCloud)

    override fun supportsUpload(serverId: String): Boolean =
        transportByServer[serverId]?.capabilities?.supportsUpload == true

    override fun supportsDownload(serverId: String): Boolean =
        downloadTransportByServer[serverId]?.supportsDownload == true

    override fun supportsDeletion(serverId: String): Boolean =
        deletionTransportByServer.containsKey(serverId)

    override suspend fun enqueueDownload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
    ): String {
        audiobooksFor(mediaType)?.let { cloud ->
            check(supportsDownload(serverId)) { "Book restore is not enabled for this server" }
            return cloud.restore(serverId, libraryBookId)
        }
        return enqueueMutex.withLock { enqueueDownloadLocked(serverId, libraryBookId, mediaType) }
    }

    private suspend fun enqueueDownloadLocked(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
    ): String {
        check(supportsDownload(serverId)) { "Book restore is not enabled for this server" }
        require(mediaType.equals(BookType.EBOOK.value, ignoreCase = true) ||
            mediaType.equals(BookType.READALOUD.value, ignoreCase = true)
        ) { "Only EPUB cloud files can be restored" }
        val file = cloudFilesDatabase.getFileStates(libraryBookId).firstOrNull { candidate ->
            candidate.mediaType.equals(mediaType, ignoreCase = true) &&
                candidate.relativePath.isEmpty() && candidate.status == FILE_STATUS_AVAILABLE
        } ?: error("No available cloud file was found for this book")
        require(file.sizeBytes > 0L) { "Cannot restore an empty cloud file" }
        val prior = cloudFilesDatabase.observeTransfers(serverId, libraryBookId)
            .first()
            .firstOrNull { candidate ->
                candidate.direction == DIRECTION_DOWNLOAD &&
                    candidate.mediaType.equals(mediaType, ignoreCase = true) &&
                    candidate.cloudBookFileId == file.cloudBookFileId
            }
        prior?.let { transfer ->
            if (transfer.state in ACTIVE_STATES) {
                scheduleExistingTransfer(transfer)
                return transfer.transferId
            }
            if (transfer.state == STATE_COMPLETED) {
                val deviceFile = deviceFilesDatabase.getDeviceFile(libraryBookId, file.mediaType)
                if (deviceFile != null &&
                    deviceFile.contentHash == file.contentHash &&
                    deviceFile.contentHashAlgorithm == file.contentHashAlgorithm &&
                    fileStore?.exists(deviceFile.filePath) == true &&
                    fileStore.size(deviceFile.filePath) == file.sizeBytes &&
                    withContext(Dispatchers.Default) {
                        fileStore.contentHash(deviceFile.filePath) == file.contentHash
                    }
                ) return transfer.transferId
            }
        }

        val fileStore = requireNotNull(fileStore) { "Cloud download storage is unavailable" }
        val now = now()
        val transferId = prior?.transferId ?: Uuid.random().toString()
        val stagingPath = prior?.stagingPath ?: fileStore.stagingPath(transferId)
        val stagedBytes = if (fileStore.exists(stagingPath)) fileStore.size(stagingPath) else 0L
        val existingBytes = if (stagedBytes > file.sizeBytes) 0L else stagedBytes
        if (stagedBytes > file.sizeBytes) {
            fileStore.truncate(stagingPath)
        }
        val transfer = CloudFileTransferEntity(
            transferId = transferId,
            serverId = serverId,
            direction = DIRECTION_DOWNLOAD,
            libraryBookId = libraryBookId,
            cloudBookFileId = file.cloudBookFileId,
            mediaType = file.mediaType,
            stagingPath = stagingPath,
            sizeBytes = file.sizeBytes,
            bytesTransferred = existingBytes,
            contentHash = file.contentHash,
            contentHashAlgorithm = file.contentHashAlgorithm,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            tusExpiresAt = null,
            rightsAttestation = null,
            state = STATE_PENDING,
            attemptCount = 0,
            nextAttemptAt = null,
            lastError = null,
            createdAt = prior?.createdAt ?: now,
            updatedAt = now,
        )
        cloudFilesDatabase.insertTransfer(transfer)
        pruneSupersededTransfers(
            serverId = serverId,
            libraryBookId = libraryBookId,
            direction = DIRECTION_DOWNLOAD,
            mediaType = file.mediaType,
            keepTransferId = transferId,
        )
        schedule(transferId)
        return transferId
    }

    override suspend fun enqueueAuxiliaryDownload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        relativePath: String,
        destinationPath: String,
    ): String = enqueueMutex.withLock {
        check(supportsDownload(serverId)) { "Book restore is not enabled for this server" }
        require(relativePath.isNotEmpty()) { "An auxiliary file needs its own relative path" }
        require(destinationPath.isNotEmpty()) { "An auxiliary download needs somewhere to go" }
        val file = cloudFilesDatabase.getFileStates(libraryBookId).firstOrNull { candidate ->
            candidate.mediaType.equals(mediaType, ignoreCase = true) &&
                candidate.relativePath == relativePath &&
                candidate.status == FILE_STATUS_AVAILABLE
        } ?: error("No available cloud file was found for this book")
        require(file.sizeBytes > 0L) { "Cannot restore an empty cloud file" }
        val fileStore = requireNotNull(fileStore) { "Cloud download storage is unavailable" }

        val prior = cloudFilesDatabase.observeTransfers(serverId, libraryBookId)
            .first()
            .firstOrNull { candidate ->
                candidate.direction == DIRECTION_DOWNLOAD &&
                    candidate.mediaType.equals(mediaType, ignoreCase = true) &&
                    candidate.relativePath == relativePath
            }
        prior?.let { transfer ->
            if (transfer.state in ACTIVE_STATES) {
                if (transfer.sourcePath == destinationPath) {
                    scheduleExistingTransfer(transfer)
                    return@withLock transfer.transferId
                }
                // Aimed elsewhere (an older build's inbox name): stop it and write it again below.
                stopTransfer(transfer.transferId)
            }
            // Already here, byte for byte: asking twice downloads once.
            if (transfer.state == STATE_COMPLETED &&
                transfer.contentHash == file.contentHash &&
                fileStore.exists(destinationPath) &&
                fileStore.size(destinationPath) == file.sizeBytes
            ) {
                return@withLock transfer.transferId
            }
        }

        val now = now()
        val transferId = prior?.transferId ?: Uuid.random().toString()
        val stagingPath = fileStore.stagingPath(transferId)
        val stagedBytes = if (fileStore.exists(stagingPath)) fileStore.size(stagingPath) else 0L
        if (stagedBytes > file.sizeBytes) fileStore.truncate(stagingPath)
        val transfer = CloudFileTransferEntity(
            transferId = transferId,
            serverId = serverId,
            direction = DIRECTION_DOWNLOAD,
            libraryBookId = libraryBookId,
            cloudBookFileId = file.cloudBookFileId,
            mediaType = file.mediaType,
            stagingPath = stagingPath,
            sizeBytes = file.sizeBytes,
            bytesTransferred = if (stagedBytes > file.sizeBytes) 0L else stagedBytes,
            contentHash = file.contentHash,
            contentHashAlgorithm = file.contentHashAlgorithm,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            tusExpiresAt = null,
            rightsAttestation = null,
            relativePath = relativePath,
            // For a download this is where the bytes are going, and it is also
            // what tells the finalize step this is not a book.
            sourcePath = destinationPath,
            state = STATE_PENDING,
            attemptCount = 0,
            nextAttemptAt = null,
            lastError = null,
            createdAt = prior?.createdAt ?: now,
            updatedAt = now,
        )
        cloudFilesDatabase.insertTransfer(transfer)
        pruneSupersededTransfers(
            serverId = serverId,
            libraryBookId = libraryBookId,
            direction = DIRECTION_DOWNLOAD,
            mediaType = file.mediaType,
            keepTransferId = transferId,
            relativePath = relativePath,
        )
        schedule(transferId)
        transferId
    }

    override suspend fun removeDownload(serverId: String, libraryBookId: String, mediaType: String) {
        val fileStore = requireNotNull(fileStore) { "Cloud download storage is unavailable" }
        cloudFilesDatabase.observeTransfers(serverId, libraryBookId)
            .first()
            .filter { candidate ->
                candidate.direction == DIRECTION_DOWNLOAD &&
                    candidate.mediaType.equals(mediaType, ignoreCase = true)
            }
            .forEach { transfer ->
                if (transfer.state in NON_TERMINAL_STATES) cancelTransfer(transfer.transferId)
                val latest = cloudFilesDatabase.getTransfer(transfer.transferId) ?: transfer
                latest.stagingPath?.let { path -> fileStore.delete(path) }
                cloudFilesDatabase.deleteTransfer(transfer.transferId)
            }
        // The book and its position stay; only this media type's device copy goes.
        val deviceFile = deviceFilesDatabase.getDeviceFile(libraryBookId, mediaType) ?: return
        deviceFilesDatabase.deleteDeviceFile(libraryBookId, deviceFile.mediaType)
        fileStore.delete(deviceFile.filePath)
    }

    override suspend fun removeDownloadIfUnchanged(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        expectedHash: String,
    ): Boolean = enqueueMutex.withLock {
        // The lock a new download is queued under; the checks and the removal happen inside it.
        val device = deviceFilesDatabase.getDeviceFile(libraryBookId, mediaType) ?: return@withLock false
        val inCloud = cloudFilesDatabase.getFileStates(libraryBookId).any { remote ->
            remote.mediaType.equals(mediaType, ignoreCase = true) && remote.relativePath.isEmpty() &&
                remote.status == FILE_STATUS_AVAILABLE && remote.contentHash == expectedHash
        }
        val downloading = cloudFilesDatabase.observeTransfers(serverId, libraryBookId).first().any { transfer ->
            transfer.direction == DIRECTION_DOWNLOAD && transfer.mediaType.equals(mediaType, ignoreCase = true) &&
                transfer.state in NON_TERMINAL_STATES
        }
        if (device.contentHash != expectedHash || !inCloud || downloading) return@withLock false
        removeDownload(serverId, libraryBookId, mediaType)
        true
    }

    override suspend fun deleteRemoteBackup(serverId: String, libraryBookId: String, mediaType: String) {
        audiobooksFor(mediaType)?.let { cloud ->
            check(supportsDeletion(serverId)) { "Cloud backup deletion is not enabled for this server" }
            return cloud.remove(serverId, libraryBookId)
        }
        deleteRemoteFile(serverId, libraryBookId, mediaType, relativePath = "")
    }

    override suspend fun deleteRemoteFile(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        relativePath: String,
    ) {
        check(supportsDeletion(serverId)) { "Cloud backup deletion is not enabled for this server" }
        val cloudFile = cloudFilesDatabase.getFileStates(libraryBookId).firstOrNull { candidate ->
            candidate.mediaType.equals(mediaType, ignoreCase = true) &&
                candidate.relativePath == relativePath
        } ?: return
        deletionTransportByServer.getValue(serverId).delete(cloudFile.cloudBookFileId)
        invalidateCloudFile(cloudFile.cloudBookFileId)
        cloudFilesDatabase.deleteFileState(libraryBookId, cloudFile.mediaType, cloudFile.relativePath)
        CloudRoomNews.tell(CloudRoom.Freed)
    }

    override suspend fun invalidateCloudFile(cloudBookFileId: String) {
        val store = requireNotNull(fileStore) { "Cloud download storage is unavailable" }
        val cloudFile = cloudFilesDatabase.getFileStateById(cloudBookFileId)
        val transfers = cloudFilesDatabase.getTransfersForCloudFile(cloudBookFileId).filter { transfer ->
            transfer.direction == DIRECTION_DOWNLOAD
        }
        transfers.forEach { transfer ->
            if (transfer.state in NON_TERMINAL_STATES) cancelTransfer(transfer.transferId)
            val latest = cloudFilesDatabase.getTransfer(transfer.transferId)
                ?: transfer.copy(state = STATE_CANCELLED)
            latest.stagingPath?.let { path -> store.delete(path) }
            cloudFilesDatabase.deleteTransfer(latest.transferId)
        }
        val libraryBookId = cloudFile?.libraryBookId ?: transfers.firstOrNull()?.libraryBookId ?: return
        val mediaType = cloudFile?.mediaType ?: transfers.first().mediaType
        // Only copies that came from this cloud file go; imported originals stay.
        val deviceFile = deviceFilesDatabase.getDeviceFile(libraryBookId, mediaType)
            ?.takeIf { file -> file.origin == DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD }
            ?.takeIf { file -> cloudFile == null || file.contentHash == cloudFile.contentHash }
            ?: return
        deviceFilesDatabase.deleteDeviceFile(libraryBookId, deviceFile.mediaType)
        store.delete(deviceFile.filePath)
    }

    /** The user's own start: the only one that starts a stopped library audiobook again (S3). */
    override suspend fun enqueueUpload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        rightsAttestation: UploadRightsAttestation,
    ): String = queueUpload(serverId, libraryBookId, mediaType, rightsAttestation, byUser = true).queuedOrThrow()

    override suspend fun enqueueAutoUpload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        rightsAttestation: UploadRightsAttestation,
    ): String = queueUpload(serverId, libraryBookId, mediaType, rightsAttestation, byUser = false).queuedOrThrow()

    /** Already reported by [queueUpload]; only a caller that needs an id sees these as exceptions. */
    private fun AudiobookBackUp.queuedOrThrow(): String = when (this) {
        is AudiobookBackUp.Queued -> transferId
        AudiobookBackUp.Stopped -> throw BookFileTransferRejectedException(ERROR_UPLOAD_STOPPED)
        AudiobookBackUp.Busy -> error("This audiobook is already being backed up")
    }

    /** What was queued (S5): analytics reports a book that queued nothing as not queued. */
    private suspend fun queueUpload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        rightsAttestation: UploadRightsAttestation,
        byUser: Boolean,
    ): AudiobookBackUp {
        val started = TimeSource.Monotonic.markNow()
        reportBackup(ProductOutcome.Started, "queue")
        return try {
            // Owner, 2026-11-14: narrated (READALOUD) EPUBs never go to Parrot Cloud Storage. Every upload path ends here.
            if (mediaType.equals(BookType.READALOUD.value, ignoreCase = true)) {
                throw BookFileTransferRejectedException("narrated_edition")
            }
            // Owner, 2026-11-13 ("Phone only"): a book kept from a removed server never leaves this device (QA-BUG-0187).
            if (deviceFilesDatabase.getDeviceFile(libraryBookId, mediaType)?.origin == DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD) {
                throw BookFileTransferRejectedException("phone_only")
            }
            // Each track takes the enqueue lock itself, so the audiobook path must not hold it.
            (audiobooksFor(mediaType)?.let { cloud ->
                check(transport(serverId).capabilities.supportsUpload) { "Book backup is not enabled for this server" }
                cloud.backUp(serverId, libraryBookId, rightsAttestation, byUser)
            } ?: AudiobookBackUp.Queued(enqueueMutex.withLock {
                enqueueUploadLocked(serverId, libraryBookId, mediaType, rightsAttestation)
            })).also { result ->
                val elapsed = started.elapsedNow().inWholeMilliseconds
                when (result) {
                    is AudiobookBackUp.Queued -> reportBackup(ProductOutcome.Queued, "queue", elapsed, queuedCount = 1)
                    // The user's stop held.
                    AudiobookBackUp.Stopped -> reportBackup(ProductOutcome.Cancelled, "queue", elapsed)
                    // The backUp already running queues it.
                    AudiobookBackUp.Busy -> reportBackup(ProductOutcome.Queued, "queue", elapsed, queuedCount = 0)
                }
            }
        } catch (exception: CancellationException) {
            reportBackup(ProductOutcome.Cancelled, "queue", started.elapsedNow().inWholeMilliseconds)
            throw exception
        } catch (exception: Exception) {
            reportBackup(ProductOutcome.Failed, "queue", started.elapsedNow().inWholeMilliseconds, failedCount = 1,
                errorCategory = if (exception is BookFileTransferRejectedException) BackupErrorCategory.Rejected else BackupErrorCategory.QueueFailed)
            throw exception
        }
    }

    private suspend fun enqueueUploadLocked(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        rightsAttestation: UploadRightsAttestation,
    ): String {
        val transport = transport(serverId)
        check(transport.capabilities.supportsUpload) { "Book backup is not enabled for this server" }

        val deviceFile = deviceFilesDatabase.getDeviceFile(libraryBookId, mediaType)
            ?: error("This book has no $mediaType file on this device")
        if (mediaType.equals(BookType.EBOOK.value, ignoreCase = true) ||
            mediaType.equals(BookType.READALOUD.value, ignoreCase = true)
        ) {
            if (epubFileChecker?.check(deviceFile.filePath) == EpubFileCheck.Protected) {
                throw BookFileTransferRejectedException("protected_file")
            }
        }
        require(deviceFile.fileSize > 0) { "Cannot back up an empty file" }
        val fileStore = requireNotNull(fileStore) { "Cloud backup storage is unavailable" }
        val actualHash = withContext(Dispatchers.Default) {
            fileStore.contentHash(deviceFile.filePath)
        }
        val contentHash = deviceFile.contentHash ?: actualHash
        require(contentHash == actualHash) { "Imported file content no longer matches its saved hash" }
        val algorithm = deviceFile.contentHashAlgorithm ?: CONTENT_HASH_ALGORITHM
        val libraryBook = libraryBooksDatabase.getLibraryBookById(libraryBookId)
            ?: error("Book was not found")
        // The server only accepts files for a book it already knows.
        checkNotNull(libraryBook.remoteRevision) {
            "Book metadata must sync before its file can be backed up"
        }

        val priorTransfers = cloudFilesDatabase
            .observeTransfers(serverId, libraryBookId)
            .first()
        val prior = priorTransfers.firstOrNull { transfer ->
            transfer.mediaType == deviceFile.mediaType &&
                transfer.contentHash == contentHash &&
                transfer.contentHashAlgorithm == algorithm &&
                transfer.state in (ACTIVE_STATES + STATE_COMPLETED)
        }
        prior?.let { transfer ->
            if (transfer.state in ACTIVE_STATES) scheduleExistingTransfer(transfer)
            return transfer.transferId
        }

        val now = Clock.System.now().toString()
        val transferId = Uuid.random().toString()
        val alreadyAvailable = cloudFilesDatabase.getFileStates(libraryBookId)
            .firstOrNull { file ->
                file.mediaType == deviceFile.mediaType &&
                    file.relativePath.isEmpty() &&
                    file.status == "available" &&
                    file.contentHash == contentHash &&
                    file.contentHashAlgorithm == algorithm
            }
        val transfer = CloudFileTransferEntity(
            transferId = transferId,
            serverId = serverId,
            direction = DIRECTION_UPLOAD,
            libraryBookId = libraryBookId,
            cloudBookFileId = alreadyAvailable?.cloudBookFileId,
            mediaType = deviceFile.mediaType,
            stagingPath = null,
            sizeBytes = deviceFile.fileSize,
            bytesTransferred = if (alreadyAvailable != null) deviceFile.fileSize else 0,
            contentHash = contentHash,
            contentHashAlgorithm = algorithm,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            tusExpiresAt = null,
            rightsAttestation = json.encodeToString(rightsAttestation),
            state = if (alreadyAvailable != null) STATE_COMPLETED else STATE_PENDING,
            attemptCount = 0,
            nextAttemptAt = null,
            lastError = null,
            createdAt = now,
            updatedAt = now,
        )
        cloudFilesDatabase.insertTransfer(transfer)
        pruneSupersededTransfers(
            serverId = serverId,
            libraryBookId = libraryBookId,
            direction = DIRECTION_UPLOAD,
            mediaType = deviceFile.mediaType,
            keepTransferId = transferId,
        )
        if (alreadyAvailable == null) schedule(transfer.transferId)
        return transferId
    }

    override suspend fun enqueueAuxiliaryUpload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        relativePath: String,
        sourcePath: String,
        sizeBytes: Long,
        contentHash: String?,
        contentHashAlgorithm: String?,
        rightsAttestation: UploadRightsAttestation,
    ): String = enqueueMutex.withLock {
        val transport = transport(serverId)
        check(transport.capabilities.supportsUpload) { "Book backup is not enabled for this server" }
        require(relativePath.isNotEmpty()) { "An auxiliary file needs its own relative path" }
        require(sizeBytes > 0) { "Cannot back up an empty file" }
        val fileStore = requireNotNull(fileStore) { "Cloud backup storage is unavailable" }
        require(fileStore.exists(sourcePath) && fileStore.size(sourcePath) == sizeBytes) {
            "Upload source does not match the declared size"
        }
        // A caller that holds the bytes but not this module's hash scheme can
        // leave both to the engine, which already knows how to hash a file.
        @Suppress("NAME_SHADOWING")
        val contentHash = contentHash ?: fileStore.contentHash(sourcePath)
        @Suppress("NAME_SHADOWING")
        val contentHashAlgorithm = contentHashAlgorithm ?: CONTENT_HASH_ALGORITHM
        // The server only accepts files for a book it already knows.
        val libraryBook = libraryBooksDatabase.getLibraryBookById(libraryBookId)
            ?: error("Book was not found")
        checkNotNull(libraryBook.remoteRevision) {
            "Book metadata must sync before its file can be backed up"
        }

        val priorTransfers = cloudFilesDatabase.observeTransfers(serverId, libraryBookId).first()
        // Prepared audio only: a deleted chapter may go up again after its book's hold is lifted.
        // Audiobook tracks and the rest keep the old rule, a finished transfer is never repeated.
        val stillInCloud = !mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true) ||
            cloudFilesDatabase.getFileStates(libraryBookId).any { file ->
                file.mediaType.equals(mediaType, ignoreCase = true) &&
                    file.relativePath == relativePath &&
                    file.status == FILE_STATUS_AVAILABLE
            }
        // Preparing the same chapter again with the same settings is the same
        // file, so an active transfer of it is not repeated, nor a finished one
        // while its file is still in the cloud.
        priorTransfers.firstOrNull { transfer ->
            transfer.direction == DIRECTION_UPLOAD &&
                transfer.mediaType.equals(mediaType, ignoreCase = true) &&
                transfer.relativePath == relativePath &&
                transfer.contentHash == contentHash &&
                (transfer.state in ACTIVE_STATES || (transfer.state == STATE_COMPLETED && stillInCloud))
        }?.let { transfer ->
            if (transfer.state in ACTIVE_STATES) scheduleExistingTransfer(transfer)
            return@withLock transfer.transferId
        }

        val alreadyAvailable = cloudFilesDatabase.getFileStates(libraryBookId).firstOrNull { file ->
            file.mediaType.equals(mediaType, ignoreCase = true) &&
                file.relativePath == relativePath &&
                file.status == FILE_STATUS_AVAILABLE &&
                file.contentHash == contentHash
        }
        val now = now()
        val transferId = Uuid.random().toString()
        val transfer = CloudFileTransferEntity(
            transferId = transferId,
            serverId = serverId,
            direction = DIRECTION_UPLOAD,
            libraryBookId = libraryBookId,
            cloudBookFileId = alreadyAvailable?.cloudBookFileId,
            mediaType = mediaType,
            stagingPath = null,
            sizeBytes = sizeBytes,
            bytesTransferred = if (alreadyAvailable != null) sizeBytes else 0,
            contentHash = contentHash,
            contentHashAlgorithm = contentHashAlgorithm,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            tusExpiresAt = null,
            rightsAttestation = json.encodeToString(rightsAttestation),
            relativePath = relativePath,
            sourcePath = sourcePath,
            state = if (alreadyAvailable != null) STATE_COMPLETED else STATE_PENDING,
            attemptCount = 0,
            nextAttemptAt = null,
            lastError = null,
            createdAt = now,
            updatedAt = now,
        )
        cloudFilesDatabase.insertTransfer(transfer)
        pruneSupersededTransfers(
            serverId = serverId,
            libraryBookId = libraryBookId,
            direction = DIRECTION_UPLOAD,
            mediaType = mediaType,
            keepTransferId = transferId,
            relativePath = relativePath,
        )
        if (transfer.state == STATE_PENDING) schedule(transferId)
        transferId
    }

    override suspend fun cancelUpload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        relativePath: String,
    ) = cancelUpload(serverId, libraryBookId, mediaType, relativePath, byRemove = false)

    /** [byRemove]: Remove's own cancel, which writes no stop and leaves no cancelled row: Remove wrote the marker (H1, H2). */
    internal suspend fun cancelUpload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        relativePath: String,
        byRemove: Boolean,
    ) {
        cloudFilesDatabase.observeTransfers(serverId, libraryBookId)
            .first()
            .filter { transfer ->
                transfer.direction == DIRECTION_UPLOAD &&
                    transfer.mediaType.equals(mediaType, ignoreCase = true) &&
                    transfer.relativePath == relativePath
            }
            .forEach { transfer ->
                when {
                    transfer.state !in NON_TERMINAL_STATES -> cloudFilesDatabase.deleteTransfer(transfer.transferId)
                    // No cancelled row: the stop marker alone keeps the book stopped (H2).
                    byRemove -> {
                        stopTransfer(transfer.transferId, drop = true)
                        // A track that completed during the stop's join keeps no row either (L1).
                        cloudFilesDatabase.deleteTransfer(transfer.transferId)
                    }
                    else -> cancelTransfer(transfer.transferId)
                }
            }
    }

    override suspend fun backupAll(
        serverId: String,
        rightsAttestation: UploadRightsAttestation,
    ): BackupAllResult {
        if (!supportsUpload(serverId)) return BackupAllResult(queuedCount = 0, failedCount = 0)
        val files = deviceFilesDatabase.observeAllDeviceFiles().first()
        val knownTransferIds = cloudFilesDatabase.observeAllTransfers()
            .first()
            .mapTo(mutableSetOf(), CloudFileTransferEntity::transferId)
        var queued = 0
        var failed = 0
        for (file in files) {
            if (file.origin != DeviceFileEntity.ORIGIN_IMPORT) continue
            // Narrated EPUBs never go to Parrot Cloud: skipped, not counted, not a failure.
            if (file.mediaType.equals(BookType.READALOUD.value, ignoreCase = true)) continue
            try {
                // Not the user's start of each book: a stopped audiobook stays stopped and is not counted (S3, S5).
                val queuedUpload = queueUpload(serverId, file.libraryBookId, file.mediaType, rightsAttestation, byUser = false)
                val transferId = (queuedUpload as? AudiobookBackUp.Queued)?.transferId ?: continue
                val isNewTransfer = knownTransferIds.add(transferId)
                val transferState = cloudFilesDatabase.getTransfer(transferId)?.state
                if (isNewTransfer && transferState != STATE_COMPLETED) queued++
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                failed++
            }
        }
        return BackupAllResult(queuedCount = queued, failedCount = failed)
    }

    override suspend fun cancel(serverId: String, libraryBookId: String) {
        val transfer = cloudFilesDatabase.observeTransfers(serverId, libraryBookId)
            .first()
            .firstOrNull { candidate ->
                candidate.direction == DIRECTION_UPLOAD && candidate.state in NON_TERMINAL_STATES
            }
            ?: return
        cancelTransfer(transfer.transferId)
    }

    override suspend fun cancelTransfer(transferId: String) {
        val transfer = cloudFilesDatabase.getTransfer(transferId) ?: return
        val audiobook = audiobooksFor(transfer.mediaType)?.takeIf { transfer.isUploadTrack() }
            ?: return stopTransfer(transferId)
        // The user's stop of a library audiobook: the marker first, before any wait (S1); registered,
        // so the user's Back up waits until this cancel ends (J1).
        audiobook.stopping(transfer.serverId, transfer.libraryBookId) {
            stopTransfer(transferId)
            // A track queued the moment before the stop stops too: the book is stopped, not one track.
            cloudFilesDatabase.observeTransfers(transfer.serverId, transfer.libraryBookId).first()
                .filter { it.isUploadTrack() && it.mediaType == transfer.mediaType && it.state in NON_TERMINAL_STATES }
                .forEach { stopTransfer(it.transferId) }
        }
    }

    private fun CloudFileTransferEntity.isUploadTrack() = direction == DIRECTION_UPLOAD && relativePath.isNotEmpty()

    /**
     * [cancelTransfer] without writing the user's stop: what a replacement itself uses on its stale
     * tracks. [drop] deletes the row where it would be written cancelled, so it is never left
     * cancelled, which would count the book as stopped (G3).
     */
    internal suspend fun stopTransfer(transferId: String, drop: Boolean = false) {
        val transfer = cloudFilesDatabase.getTransfer(transferId) ?: return
        if (transfer.state !in NON_TERMINAL_STATES) return
        val job = jobsMutex.withLock {
            retryTimers.remove(transfer.transferId)?.cancel()
            jobs[transfer.transferId]
        }
        job?.cancelAndJoin()
        val latestTransfer = cloudFilesDatabase.getTransfer(transfer.transferId) ?: return
        if (latestTransfer.state !in NON_TERMINAL_STATES) return
        val cancelled = latestTransfer.copy(
            state = STATE_CANCELLED,
            bytesTransferred = 0L,
            nextAttemptAt = null,
            updatedAt = now(),
        )
        if (drop) cloudFilesDatabase.deleteTransfer(transferId) else cloudFilesDatabase.updateTransfer(cancelled)
        if (latestTransfer.direction == DIRECTION_UPLOAD) reportTransferBackup(latestTransfer, ProductOutcome.Cancelled)
        if (latestTransfer.direction == DIRECTION_DOWNLOAD) {
            latestTransfer.stagingPath?.let { path -> fileStore?.delete(path) }
        } else {
            cloudFilesDatabase.deleteFileState(
                libraryBookId = latestTransfer.libraryBookId,
                mediaType = latestTransfer.mediaType,
                relativePath = latestTransfer.relativePath,
            )
            withContext(kotlinx.coroutines.NonCancellable) {
                runCatching {
                    transport(latestTransfer.serverId).cancel(
                        latestTransfer.toReservationOrNull(),
                        latestTransfer.tusUploadUrl,
                    )
                }
            }
        }
        // A library audiobook track keeps its cancelled row: it marks the book as stopped by the
        // user, so a restart does not start it again. Starting the book again supersedes it.
        val isAudiobookTrack = latestTransfer.relativePath.isNotEmpty() && audiobooksFor(latestTransfer.mediaType) != null
        if (!isAudiobookTrack && !drop) cloudFilesDatabase.deleteTransfer(latestTransfer.transferId)
    }

    /** A narrated upload row is dropped, never sent: no row, no file state, no error left behind. */
    private fun CloudFileTransferEntity.isNarratedUpload() =
        direction == DIRECTION_UPLOAD && mediaType.equals(BookType.READALOUD.value, ignoreCase = true)

    private suspend fun dropNarratedUpload(transfer: CloudFileTransferEntity) {
        jobsMutex.withLock { retryTimers.remove(transfer.transferId)?.cancel() }
        // An AVAILABLE state is a copy Parrot Cloud holds (uploaded before the narrated rule): the stale row must not erase it.
        // One conditional delete, so an update that lands meanwhile cannot be lost (QA-BUG-0559).
        cloudFilesDatabase.deleteFileStateUnlessStatus(transfer.libraryBookId, transfer.mediaType, transfer.relativePath, FILE_STATUS_AVAILABLE)
        cloudFilesDatabase.deleteTransfer(transfer.transferId)
        reportTransferBackup(transfer, ProductOutcome.Cancelled)
    }

    override suspend fun retry(transferId: String) {
        val transfer = cloudFilesDatabase.getTransfer(transferId) ?: return
        if (transfer.isNarratedUpload()) {
            dropNarratedUpload(transfer)
            throw BookFileTransferRejectedException("narrated_edition")
        }
        if (transfer.direction == DIRECTION_UPLOAD) {
            check(transport(transfer.serverId).capabilities.supportsUpload) {
                "Book backup is not enabled for this server"
            }
        } else {
            check(supportsDownload(transfer.serverId)) { "Book restore is not enabled for this server" }
        }
        val audiobook = audiobooksFor(transfer.mediaType)?.takeIf { transfer.isUploadTrack() }
        if (audiobook == null) {
            retryLocked(transferId)
        } else {
            // A stopped book's track is not queued again: only the user's own Back up starts the book (S2, S3).
            audiobook.unlessStopped(transfer.serverId, transfer.libraryBookId) { retryLocked(transferId) }
                ?: throw BookFileTransferRejectedException(ERROR_UPLOAD_STOPPED)
        }
        // A retried track of a library audiobook goes on with the rest of its book.
        if (transfer.relativePath.isNotEmpty()) audiobooksFor(transfer.mediaType)?.resume(transfer)
    }

    private suspend fun retryLocked(transferId: String) {
        jobsMutex.withLock {
            val latest = cloudFilesDatabase.getTransfer(transferId) ?: return@withLock
            val wasFailed = latest.state == STATE_FAILED
            val isBackoffPending = latest.state == STATE_PENDING && latest.nextAttemptAt != null
            if (!wasFailed && !isBackoffPending) return@withLock
            // If the scheduled attempt has already started, let it finish. The
            // retry action remains available only while the row is in backoff.
            if (jobs[transferId]?.isActive == true) return@withLock

            retryTimers.remove(transferId)?.cancel()
            cloudFilesDatabase.updateTransfer(
                latest.copy(
                    state = STATE_PENDING,
                    cloudBookFileId = if (wasFailed && latest.direction == DIRECTION_UPLOAD) {
                        null
                    } else {
                        latest.cloudBookFileId
                    },
                    uploadId = if (wasFailed) null else latest.uploadId,
                    storagePath = if (wasFailed) null else latest.storagePath,
                    tusUploadUrl = if (wasFailed) null else latest.tusUploadUrl,
                    tusExpiresAt = if (wasFailed) null else latest.tusExpiresAt,
                    bytesTransferred = if (wasFailed && latest.direction == DIRECTION_UPLOAD) {
                        0L
                    } else {
                        latest.bytesTransferred
                    },
                    attemptCount = 0,
                    nextAttemptAt = null,
                    lastError = null,
                    updatedAt = now(),
                ),
            )
            scheduleLocked(transferId)
        }
    }

    override fun observeForBook(
        serverId: String,
        libraryBookId: String,
    ): Flow<List<BookFileTransfer>> = cloudFilesDatabase
        .observeTransfers(serverId, libraryBookId)
        .map { transfers -> transfers.map { transfer -> transfer.toDomain() } }

    override fun observeContentNotices(libraryBookId: String): Flow<List<CloudContentNotice>> =
        cloudFilesDatabase.observeContentNotices(libraryBookId).map { notices ->
            notices.map { notice ->
                CloudContentNotice(notice.id, notice.libraryBookId, notice.outcome, notice.createdAt)
            }
        }

    override suspend fun dismissContentNotice(serverId: String, noticeId: String) {
        transportByServer[serverId]?.dismissContentNotice(noticeId)
            ?: error("Content notice dismissal is not supported for this server")
        cloudFilesDatabase.deleteContentNotice(noticeId)
    }

    override suspend fun cloudFilesFor(libraryBookId: String): List<CloudBookFileRecord> =
        cloudFilesDatabase.getFileStates(libraryBookId).map { file -> file.toRecord() }

    override suspend fun refreshCloudFilesFor(libraryBookId: String): Boolean {
        val files = transportByServer[PARROT_CLOUD_SERVER_ID]
            ?.listCloudFilesForBook(libraryBookId)
            ?: return false
        val slots = files.mapTo(mutableSetOf()) { file -> file.mediaType to file.relativePath }
        cloudFilesDatabase.getFileStates(libraryBookId)
            .filterNot { file -> (file.mediaType to file.relativePath) in slots }
            .forEach { file -> cloudFilesDatabase.deleteFileState(libraryBookId, file.mediaType, file.relativePath) }
        files.forEach { file ->
            cloudFilesDatabase.upsertFileState(
                CloudBookFileEntity(
                    libraryBookId = libraryBookId,
                    cloudBookFileId = file.cloudBookFileId,
                    mediaType = file.mediaType,
                    relativePath = file.relativePath,
                    fileName = file.fileName,
                    status = file.status,
                    sizeBytes = file.sizeBytes,
                    contentHash = file.contentHash,
                    contentHashAlgorithm = file.contentHashAlgorithm,
                    remoteRevision = file.remoteRevision,
                    updatedAt = now(),
                ),
            )
        }
        return true
    }

    override suspend fun transfersFor(
        serverId: String,
        libraryBookId: String,
    ): List<BookFileTransfer> = cloudFilesDatabase
        .observeTransfers(serverId, libraryBookId)
        .first()
        .map { transfer -> transfer.toDomain() }

    /**
     * Only the book's own files count: a prepared chapter waiting its turn must
     * not be the reason it is waiting.
     */
    override suspend fun pendingBookUploadCount(serverId: String): Int = cloudFilesDatabase
        .getTransfers(serverId, ACTIVE_STATES.toList())
        .count { transfer ->
            transfer.direction == DIRECTION_UPLOAD &&
                !transfer.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true)
        }

    // The flag is in the combine so the status follows it; the rows themselves are kept.
    override fun observe(): Flow<FileTransferStatus?> = combine(
        cloudFilesDatabase.observeAllTransfers(),
        cloudBookStorage?.enabled ?: flowOf(true),
    ) { transfers, _ -> transfers.toAggregateStatus() }

    /**
     * Recovers at launch, and again each time Parrot Cloud book storage turns on: the
     * flag starts off until its first read returns, so the launch pass skips Parrot Cloud uploads.
     */
    suspend fun recoverPendingTransfersAndFollowBookStorage() {
        val storage = cloudBookStorage ?: return recoverPendingTransfers()
        var recoveredWhileOn = storage.enabled.value
        recoverPendingTransfers()
        storage.enabled.collect { on ->
            if (on && !recoveredWhileOn) recoverPendingTransfers()
            recoveredWhileOn = on
        }
    }

    suspend fun recoverPendingTransfers() {
        (transportByServer.values.filter { transport -> transport.capabilities.supportsUpload }
            .map(BookFileTransferTransport::serverId) +
            downloadTransportByServer.values.filter(BookFileDownloadTransport::supportsDownload)
                .map(BookFileDownloadTransport::serverId))
            .forEach { serverId ->
                val pending = cloudFilesDatabase.getTransfers(
                    serverId = serverId,
                    states = RECOVERABLE_STATES + STATE_FAILED,
                )
                pending.forEach { transfer ->
                    if (transfer.isNarratedUpload()) {
                        dropNarratedUpload(transfer)
                        return@forEach
                    }
                    if (transfer.state == STATE_FAILED) {
                        if (transfer.direction == DIRECTION_DOWNLOAD && transfer.lastError == ERROR_FILE_NOT_OWNED) {
                            dropNotOwnedDownload(transfer)
                        }
                        return@forEach
                    }
                    // The app died between a stop and its cancel: the stopped book's track is stopped, not resumed (S2).
                    if (transfer.isUploadTrack() &&
                        audiobooksFor(transfer.mediaType)?.isStopped(transfer.serverId, transfer.libraryBookId) == true
                    ) {
                        stopTransfer(transfer.transferId)
                        return@forEach
                    }
                    val nextAttemptAt = transfer.nextAttemptAt
                    if (nextAttemptAt == null) {
                        schedule(transfer.transferId)
                    } else {
                        scheduleRetryTimer(
                            transferId = transfer.transferId,
                            nextAttemptAt = nextAttemptAt,
                            delayMillis = remainingDelayMillis(nextAttemptAt),
                        )
                    }
                }
            }
        audiobooks?.resumeAfterRestart()
    }

    private suspend fun schedule(transferId: String) {
        jobsMutex.withLock {
            retryTimers.remove(transferId)?.cancel()
            scheduleLocked(transferId)
        }
    }

    /** Failed/cancelled rows for the same slot are superseded by a fresh
     *  transfer; deleting them bounds how long failures linger in the UI. */
    private suspend fun pruneSupersededTransfers(
        serverId: String,
        libraryBookId: String,
        direction: String,
        mediaType: String,
        keepTransferId: String,
        relativePath: String = "",
    ) {
        cloudFilesDatabase.observeTransfers(serverId, libraryBookId)
            .first()
            .filter { transfer ->
                transfer.transferId != keepTransferId &&
                    transfer.direction == direction &&
                    transfer.mediaType.equals(mediaType, ignoreCase = true) &&
                    // One chapter's finished transfer is not another chapter's.
                    transfer.relativePath == relativePath &&
                    transfer.state in TERMINAL_STATES
            }
            .forEach { transfer -> cloudFilesDatabase.deleteTransfer(transfer.transferId) }
    }

    private suspend fun scheduleExistingTransfer(transfer: CloudFileTransferEntity) {
        val nextAttemptAt = transfer.nextAttemptAt
        if (transfer.state == STATE_PENDING && nextAttemptAt != null) {
            scheduleRetryTimer(
                transferId = transfer.transferId,
                nextAttemptAt = nextAttemptAt,
                delayMillis = remainingDelayMillis(nextAttemptAt),
            )
        } else {
            schedule(transfer.transferId)
        }
    }

    private fun scheduleLocked(transferId: String) {
        if (jobs[transferId]?.isActive == true) return
        jobs[transferId] = scope.launch {
            val thisJob = currentCoroutineContext()[Job]
            try {
                processTransfer(transferId)
            } finally {
                jobsMutex.withLock {
                    if (jobs[transferId] === thisJob) jobs.remove(transferId)
                }
            }
        }
    }

    private suspend fun scheduleRetryTimer(
        transferId: String,
        nextAttemptAt: String,
        delayMillis: Long,
    ) {
        jobsMutex.withLock {
            retryTimers.remove(transferId)?.cancel()
            val timerJob = scope.launch(start = CoroutineStart.LAZY) {
                delay(delayMillis.coerceAtLeast(0L))
                jobsMutex.withLock {
                    if (retryTimers[transferId] !== currentCoroutineContext()[Job]) return@withLock
                    retryTimers.remove(transferId)
                    val latest = cloudFilesDatabase.getTransfer(transferId) ?: return@withLock
                    if (latest.state == STATE_PENDING && latest.nextAttemptAt == nextAttemptAt) {
                        scheduleLocked(transferId)
                    }
                }
            }
            retryTimers[transferId] = timerJob
            timerJob.start()
        }
    }

    internal suspend fun processTransfer(transferId: String) {
        var transfer = cloudFilesDatabase.getTransfer(transferId) ?: return
        if (transfer.state !in RECOVERABLE_STATES) return
        if (transfer.nextAttemptAt != null || transfer.lastError != null) {
            transfer = transfer.copy(
                nextAttemptAt = null,
                lastError = null,
                updatedAt = now(),
            )
            cloudFilesDatabase.updateTransfer(transfer)
        }
        if (transfer.direction == DIRECTION_DOWNLOAD) {
            processDownloadTransfer(transfer)
            return
        }
        // Owner, 2026-11-14: the one place an upload starts, so retry and resume are covered too.
        if (transfer.isNarratedUpload()) return dropNarratedUpload(transfer)
        val transport = transport(transfer.serverId)
        if (!transport.capabilities.supportsUpload) return
        reportTransferBackup(transfer, ProductOutcome.Started)

        try {
            val request = createRequest(transfer)
            if (transfer.uploadId != null && transfer.tusUploadUrl != null) {
                val priorReservation = transfer.toReservationOrNull()
                if (priorReservation != null) {
                    val finalized = try {
                        transport.finalize(priorReservation, request)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: BookFileTransferRejectedException) {
                        if (exception.retryAfterMillis != null) {
                            scheduleRetry(transfer, exception.reason, exception.retryAfterMillis)
                            return
                        }
                        if (exception.reason in RECOVERABLE_FINALIZE_REJECTIONS) null else throw exception
                    }
                    finalized?.let { record ->
                        complete(transfer, record)
                        return
                    }
                }
            }

            when (val reserveResult = transport.reserve(request)) {
                is UploadReservationResult.AlreadyAvailable -> {
                    complete(transfer, reserveResult.file)
                    return
                }

                is UploadReservationResult.Rejected -> {
                    // Persist the slot occupant so the Replace chain can resolve
                    // it even when no earlier attempt ever knew the file id.
                    reserveResult.existing?.let { existing ->
                        cloudFilesDatabase.upsertFileState(
                            CloudBookFileEntity(
                                libraryBookId = transfer.libraryBookId,
                                cloudBookFileId = existing.cloudBookFileId,
                                mediaType = existing.mediaType,
                                relativePath = existing.relativePath,
                                fileName = existing.fileName,
                                status = existing.status,
                                sizeBytes = existing.sizeBytes,
                                contentHash = existing.contentHash,
                                contentHashAlgorithm = existing.contentHashAlgorithm,
                                remoteRevision = existing.remoteRevision,
                                updatedAt = now(),
                            ),
                        )
                    }
                    if (reserveResult.reason == CLOUD_BOOK_STORAGE_OFF) {
                        // Sync-only mode: final and silent. No failed row, no retry, no message.
                        cloudFilesDatabase.deleteTransfer(transfer.transferId)
                        try {
                            cloudBookStorage?.refresh()
                        } catch (exception: CancellationException) {
                            throw exception
                        }
                        return
                    }
                    if (reserveResult.retryAfterMillis != null) {
                        scheduleRetry(transfer, reserveResult.reason, reserveResult.retryAfterMillis)
                    } else if (waitsForStorageCleanup(transfer, reserveResult)) {
                        // Refusals 1-12 wait 5 minutes each; the 13th, 60 minutes after the first, fails as before (N3).
                        scheduleRetry(transfer, reserveResult.reason, CLEANUP_WAIT_MILLIS, maxAttempts = CLEANUP_WAITS + 1)
                    } else {
                        failPermanently(transfer, reserveResult.reason)
                    }
                    return
                }

                is UploadReservationResult.Reserved -> {
                    val reservation = reserveResult.reservation
                    transfer = transfer.copy(
                        cloudBookFileId = reservation.cloudBookFileId,
                        uploadId = reservation.uploadId,
                        storagePath = reservation.storagePath,
                        state = STATE_TRANSFERRING,
                        lastError = null,
                        nextAttemptAt = null,
                        updatedAt = now(),
                    )
                    cloudFilesDatabase.updateTransfer(transfer)
                    updateFileState(transfer, request, "upload_pending", reservation.cloudBookFileId)

                    // Proactively drop a session whose Upload-Expires has passed
                    // instead of probing it with a doomed resume.
                    if (isSessionExpired(transfer.tusExpiresAt)) {
                        transfer = transfer.copy(
                            tusUploadUrl = null,
                            tusExpiresAt = null,
                            bytesTransferred = 0,
                            updatedAt = now(),
                        )
                        cloudFilesDatabase.updateTransfer(transfer)
                    }

                    var digest = Sha256Digest()
                    val uploadResult = try {
                        transport.upload(
                            request = request,
                            reservation = reservation,
                            resumeUrl = transfer.tusUploadUrl,
                            resumeOffset = transfer.bytesTransferred,
                            onSession = { url, expiresAt ->
                                val sameSession = transfer.tusUploadUrl == url
                                transfer = transfer.copy(
                                    tusUploadUrl = url,
                                    tusExpiresAt = expiresAt ?: transfer.tusExpiresAt.takeIf { sameSession },
                                    bytesTransferred = if (sameSession) {
                                        transfer.bytesTransferred
                                    } else {
                                        0L
                                    },
                                    updatedAt = now(),
                                )
                                cloudFilesDatabase.updateTransfer(transfer)
                            },
                            onHashReset = { digest = Sha256Digest() },
                            onChunkHashed = { bytes -> digest.update(bytes, 0, bytes.size) },
                            onProgress = { bytesTransferred ->
                                transfer = transfer.copy(
                                    state = STATE_TRANSFERRING,
                                    bytesTransferred = bytesTransferred,
                                    updatedAt = now(),
                                )
                                cloudFilesDatabase.updateTransfer(transfer)
                            },
                        )
                    } catch (exception: BookFileTransferSessionExpiredException) {
                        transfer = transfer.copy(
                            tusUploadUrl = null,
                            tusExpiresAt = null,
                            bytesTransferred = 0,
                            state = STATE_PENDING,
                            updatedAt = now(),
                        )
                        cloudFilesDatabase.updateTransfer(transfer)
                        throw exception
                    }
                    val streamedHash = digest.digest().toHexString()
                    if (streamedHash != request.contentHash) {
                        throw BookFileTransferRejectedException(ERROR_VERIFY_FAILED)
                    }
                    transfer = transfer.copy(
                        state = STATE_FINALIZING,
                        bytesTransferred = uploadResult.bytesTransferred,
                        tusUploadUrl = uploadResult.uploadUrl,
                        tusExpiresAt = uploadResult.expiresAt ?: transfer.tusExpiresAt,
                        updatedAt = now(),
                    )
                    cloudFilesDatabase.updateTransfer(transfer)
                    val finalized = try {
                        transport.finalize(reservation, request)
                    } catch (exception: BookFileTransferRejectedException) {
                        if (exception.retryAfterMillis != null ||
                            exception.reason in RECOVERABLE_FINALIZE_REJECTIONS
                        ) {
                            scheduleRetry(transfer, exception.reason, exception.retryAfterMillis)
                            return
                        }
                        throw exception
                    }
                    complete(transfer, finalized)
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (exception is BookFileTransferRejectedException) {
                if (exception.retryAfterMillis != null) {
                    scheduleRetry(transfer, exception.reason, exception.retryAfterMillis)
                } else {
                    failPermanently(transfer, exception.reason)
                }
            } else if (exception.message?.contains(ERROR_ACCOUNT_SUSPENDED) == true) {
                // The server's P0001 refusal (supabase-kt puts it first in the message); retrying cannot lift it.
                failPermanently(transfer, ERROR_ACCOUNT_SUSPENDED)
            } else {
                scheduleRetry(transfer, exception.message ?: "Transfer failed")
            }
        }
    }

    private suspend fun processDownloadTransfer(initialTransfer: CloudFileTransferEntity) {
        var transfer = cloudFilesDatabase.getTransfer(initialTransfer.transferId) ?: return
        if (transfer.state !in RECOVERABLE_STATES) return
        val transport = downloadTransportByServer[transfer.serverId]
            ?.takeIf(BookFileDownloadTransport::supportsDownload) ?: return
        val fileStore = fileStore
        if (fileStore == null || downloadFinalizer == null) {
            failPermanently(transfer, ERROR_RESTORE_UNAVAILABLE)
            return
        }

        try {
            val request = createDownloadRequest(transfer)
            val stagingPath = requireNotNull(transfer.stagingPath) { "Download staging path was lost" }
            var offset = if (fileStore.exists(stagingPath)) fileStore.size(stagingPath) else 0L
            if (offset > request.sizeBytes) {
                fileStore.truncate(stagingPath)
                offset = 0L
            }
            transfer = transfer.copy(
                state = STATE_TRANSFERRING,
                bytesTransferred = offset,
                updatedAt = now(),
            )
            cloudFilesDatabase.updateTransfer(transfer)

            if (offset < request.sizeBytes) {
                transport.download(
                    request = request,
                    resumeOffset = offset,
                    onResponseOffset = { responseOffset ->
                        if (responseOffset != offset) fileStore.truncate(stagingPath)
                        offset = responseOffset
                        transfer = transfer.copy(
                            state = STATE_TRANSFERRING,
                            bytesTransferred = offset,
                            updatedAt = now(),
                        )
                        cloudFilesDatabase.updateTransfer(transfer)
                    },
                    onChunk = { bytes ->
                        fileStore.write(stagingPath, offset, bytes)
                        offset += bytes.size
                        transfer = transfer.copy(
                            state = STATE_TRANSFERRING,
                            bytesTransferred = offset,
                            updatedAt = now(),
                        )
                        cloudFilesDatabase.updateTransfer(transfer)
                    },
                )
            }
            if (!fileStore.exists(stagingPath) || fileStore.size(stagingPath) != request.sizeBytes) {
                throw BookFileTransferDownloadIncompleteException()
            }
            transfer = transfer.copy(
                state = STATE_VERIFYING,
                bytesTransferred = request.sizeBytes,
                updatedAt = now(),
            )
            cloudFilesDatabase.updateTransfer(transfer)
            // A file of a book that is not the book itself is verified and then
            // left where the caller asked for it. Installing it as a device
            // copy of the book, which is all the finalizer knows how to do,
            // would be wrong.
            transfer = if (transfer.relativePath.isNotEmpty()) {
                finalizeAuxiliaryDownload(transfer, request, fileStore)
            } else {
                downloadFinalizer.finalize(transfer, request)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: BookFileTransferRejectedException) {
            if (exception.retryAfterMillis != null) {
                scheduleRetry(transfer, exception.reason, exception.retryAfterMillis)
            } else {
                failPermanently(transfer, exception.reason)
            }
        } catch (_: DownloadHashMismatchException) {
            transfer.stagingPath?.let { path -> fileStore.delete(path) }
            failPermanently(transfer, ERROR_VERIFY_FAILED)
        } catch (exception: Exception) {
            scheduleRetry(transfer, exception.message ?: "Download failed")
        }
    }

    /**
     * Verify, then move into the place the caller named. The content hash is
     * checked exactly as it is for a book, so a tampered or truncated archive
     * never reaches the destination at all.
     */
    private suspend fun finalizeAuxiliaryDownload(
        transfer: CloudFileTransferEntity,
        request: BookFileDownloadRequest,
        fileStore: BookFileTransferFileStore,
    ): CloudFileTransferEntity {
        val stagingPath = requireNotNull(transfer.stagingPath) { "Download staging path was lost" }
        val destinationPath = requireNotNull(transfer.sourcePath) {
            "An auxiliary download has nowhere to go"
        }
        // Deliberately not on another dispatcher: the engine's queue already
        // runs off the main thread, and hopping would take this work out of
        // the caller's cancellation and out of a test's clock.
        if (fileStore.contentHash(stagingPath) != request.contentHash) {
            throw DownloadHashMismatchException()
        }
        fileStore.moveToImportedStore(stagingPath, destinationPath)
        val completed = transfer.copy(
            stagingPath = null,
            bytesTransferred = request.sizeBytes,
            state = STATE_COMPLETED,
            nextAttemptAt = null,
            lastError = null,
            updatedAt = now(),
        )
        cloudFilesDatabase.updateTransfer(completed)
        return completed
    }

    private suspend fun createDownloadRequest(transfer: CloudFileTransferEntity): BookFileDownloadRequest {
        val file = cloudFilesDatabase.getFileStates(transfer.libraryBookId).firstOrNull { candidate ->
            candidate.cloudBookFileId == transfer.cloudBookFileId &&
                candidate.mediaType.equals(transfer.mediaType, ignoreCase = true)
        } ?: throw BookFileTransferRejectedException("cloud_file_unavailable")
        if (file.status != FILE_STATUS_AVAILABLE) {
            throw BookFileTransferRejectedException("cloud_file_unavailable")
        }
        if (file.libraryBookId != transfer.libraryBookId ||
            file.sizeBytes != transfer.sizeBytes ||
            file.contentHash != transfer.contentHash ||
            file.contentHashAlgorithm != transfer.contentHashAlgorithm
        ) {
            throw BookFileTransferRejectedException("cloud_file_changed")
        }
        if (file.contentHashAlgorithm != CONTENT_HASH_ALGORITHM) {
            throw BookFileTransferRejectedException("unsupported_hash_algorithm")
        }
        return BookFileDownloadRequest(
            transferId = transfer.transferId,
            serverId = transfer.serverId,
            libraryBookId = transfer.libraryBookId,
            cloudBookFileId = file.cloudBookFileId,
            mediaType = file.mediaType,
            fileName = file.fileName,
            sizeBytes = file.sizeBytes,
            contentHash = file.contentHash,
            contentHashAlgorithm = file.contentHashAlgorithm,
        )
    }

    private suspend fun createRequest(transfer: CloudFileTransferEntity): BookFileUploadRequest {
        // A transfer that names its own bytes uses them; a book file has no
        // source path and is still found through its device-files row.
        val localPath = transfer.sourcePath
            ?: deviceFilesDatabase.getDeviceFile(transfer.libraryBookId, transfer.mediaType)
                ?.filePath
            ?: error("Upload source was removed")
        val bookHash = requireNotNull(transfer.contentHash)
        val hashAlgorithm = requireNotNull(transfer.contentHashAlgorithm)
        val attestation = transfer.rightsAttestation
            ?.let { raw -> json.decodeFromString<UploadRightsAttestation>(raw) }
            ?: error("Upload rights attestation is missing")
        return BookFileUploadRequest(
            transferId = transfer.transferId,
            serverId = transfer.serverId,
            libraryBookId = transfer.libraryBookId,
            mediaType = transfer.mediaType,
            relativePath = transfer.relativePath,
            // A library audiobook track's name carries its book's track count.
            fileName = transfer.relativePath.takeIf { it.isNotEmpty() }
                ?.let { audiobooksFor(transfer.mediaType)?.cloudFileName(transfer) }
                ?: localPath.fileName(),
            localPath = localPath,
            sizeBytes = transfer.sizeBytes,
            contentHash = bookHash,
            contentHashAlgorithm = hashAlgorithm,
            rightsAttestation = attestation,
        )
    }

    private suspend fun complete(transfer: CloudFileTransferEntity, file: CloudBookFileRecord) {
        val updated = transfer.copy(
            cloudBookFileId = file.cloudBookFileId,
            state = STATE_COMPLETED,
            bytesTransferred = transfer.sizeBytes,
            nextAttemptAt = null,
            lastError = null,
            updatedAt = now(),
        )
        cloudFilesDatabase.updateTransfer(updated)
        cloudFilesDatabase.upsertFileState(
            CloudBookFileEntity(
                libraryBookId = transfer.libraryBookId,
                cloudBookFileId = file.cloudBookFileId,
                mediaType = file.mediaType,
                relativePath = file.relativePath,
                fileName = file.fileName,
                status = file.status,
                sizeBytes = file.sizeBytes,
                contentHash = file.contentHash,
                contentHashAlgorithm = file.contentHashAlgorithm,
                remoteRevision = file.remoteRevision,
                updatedAt = now(),
            ),
        )
        reportTransferBackup(transfer, ProductOutcome.Succeeded)
    }

    private suspend fun updateFileState(
        transfer: CloudFileTransferEntity,
        request: BookFileUploadRequest,
        status: String,
        fileId: String,
    ) {
        cloudFilesDatabase.upsertFileState(
            CloudBookFileEntity(
                libraryBookId = transfer.libraryBookId,
                cloudBookFileId = fileId,
                mediaType = request.mediaType,
                relativePath = request.relativePath,
                fileName = request.fileName,
                status = status,
                sizeBytes = request.sizeBytes,
                contentHash = request.contentHash,
                contentHashAlgorithm = request.contentHashAlgorithm,
                remoteRevision = 0,
                updatedAt = now(),
            ),
        )
    }

    /** A file another account owns can never be fetched; a failed row would show "Can't sync right now" for good. */
    private suspend fun dropNotOwnedDownload(transfer: CloudFileTransferEntity) {
        transferLog.d { "dropping not-owned download ${transfer.transferId} (${transfer.mediaType}, book ${transfer.libraryBookId})" }
        cloudFilesDatabase.deleteTransfer(transfer.transferId)
    }

    private suspend fun failPermanently(transfer: CloudFileTransferEntity, reason: String) {
        if (transfer.direction == DIRECTION_DOWNLOAD && reason == ERROR_FILE_NOT_OWNED) {
            dropNotOwnedDownload(transfer)
            return
        }
        val failed = transfer.copy(
            state = STATE_FAILED,
            lastError = reason,
            nextAttemptAt = null,
            updatedAt = now(),
        )
        cloudFilesDatabase.updateTransfer(failed)
        if (transfer.direction == DIRECTION_DOWNLOAD) return
        reportTransferBackup(transfer, ProductOutcome.Failed)
        val transport = transportByServer[transfer.serverId]
        if (transport != null) {
            try {
                transport.cancel(transfer.toReservationOrNull(), transfer.tusUploadUrl)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // The final local failure remains visible; reservation expiry releases server quota.
            }
        }
        val fileId = transfer.cloudBookFileId ?: return
        val hash = transfer.contentHash ?: return
        val algorithm = transfer.contentHashAlgorithm ?: return
        val fileName = (
            transfer.sourcePath
                ?: deviceFilesDatabase.getDeviceFile(transfer.libraryBookId, transfer.mediaType)
                    ?.filePath
            )?.fileName().orEmpty()
        cloudFilesDatabase.upsertFileState(
            CloudBookFileEntity(
                libraryBookId = transfer.libraryBookId,
                cloudBookFileId = fileId,
                mediaType = transfer.mediaType,
                relativePath = transfer.relativePath,
                fileName = fileName,
                status = "upload_failed",
                sizeBytes = transfer.sizeBytes,
                contentHash = hash,
                contentHashAlgorithm = algorithm,
                remoteRevision = 0,
                updatedAt = now(),
            ),
        )
    }

    /**
     * A library audiobook track refused because its slot's old file is still `deleting` (a
     * replacement deleted it): the server frees the slot at its next storage cleanup (N3).
     */
    private fun waitsForStorageCleanup(
        transfer: CloudFileTransferEntity,
        rejected: UploadReservationResult.Rejected,
    ): Boolean = rejected.reason == ERROR_FILE_EXISTS && rejected.existing?.status == FILE_STATUS_DELETING &&
        audiobooksFor(transfer.mediaType) != null

    private suspend fun scheduleRetry(
        transfer: CloudFileTransferEntity,
        error: String,
        retryAfterMillis: Long? = null,
        maxAttempts: Int = MAX_TRANSFER_ATTEMPTS,
    ) {
        val attempt = transfer.attemptCount + 1
        if (attempt >= maxAttempts) {
            failPermanently(transfer.copy(attemptCount = attempt), error)
            return
        }
        val delayMillis = retryAfterMillis?.coerceAtLeast(0L)
            ?: ((1L shl transfer.attemptCount.coerceAtLeast(0).coerceAtMost(MAX_BACKOFF_EXPONENT)) * 1_000L)
        val nextAttempt = Clock.System.now() + delayMillis.milliseconds
        val pending = transfer.copy(
            state = STATE_PENDING,
            attemptCount = attempt,
            nextAttemptAt = nextAttempt.toString(),
            lastError = error,
            updatedAt = now(),
        )
        cloudFilesDatabase.updateTransfer(pending)
        if (transfer.direction == DIRECTION_UPLOAD) reportTransferBackup(transfer, ProductOutcome.RetryScheduled)
        scheduleRetryTimer(transfer.transferId, pending.nextAttemptAt!!, delayMillis)
    }

    private fun reportTransferBackup(transfer: CloudFileTransferEntity, outcome: ProductOutcome) {
        val duration = runCatching { (Clock.System.now() - Instant.parse(transfer.createdAt)).inWholeMilliseconds }
            .getOrDefault(0L).coerceIn(0L, 31_536_000_000L)
        reportBackup(outcome, "transfer", duration, isRetry = transfer.attemptCount > 0,
            failedCount = if (outcome == ProductOutcome.Failed) 1 else 0,
            errorCategory = BackupErrorCategory.TransferFailed.takeIf { outcome == ProductOutcome.Failed || outcome == ProductOutcome.RetryScheduled })
    }

    private fun reportBackup(outcome: ProductOutcome, stage: String, durationMs: Long = 0L,
        queuedCount: Int = 0, failedCount: Int = 0, isRetry: Boolean = false, errorCategory: BackupErrorCategory? = null) {
        // Telemetry must never turn a successful transfer into a retry or failure.
        runCatching { analytics?.logEvent(ProductAnalyticsEvent.BookBackupOperation(
            false, stage, outcome, durationMs, queuedCount, failedCount, isRetry, errorCategory,
        )) }
    }

    private fun transport(serverId: String): BookFileTransferTransport =
        transportByServer[serverId]
            ?: error("No file-transfer transport is registered for server $serverId")

    private fun CloudFileTransferEntity.toReservationOrNull(): UploadReservation? {
        val id = uploadId ?: return null
        return UploadReservation(
            uploadId = id,
            cloudBookFileId = cloudBookFileId.orEmpty(),
            storagePath = storagePath.orEmpty(),
            uploadEndpoint = "",
        )
    }

    private fun CloudFileTransferEntity.toDomain() = BookFileTransfer(
        transferId = transferId,
        serverId = serverId,
        libraryBookId = libraryBookId,
        direction = direction,
        mediaType = mediaType,
        state = state,
        bytesTransferred = bytesTransferred,
        totalBytes = sizeBytes,
        attemptCount = attemptCount,
        lastError = lastError,
        relativePath = relativePath,
        willRetry = state == STATE_PENDING && nextAttemptAt != null,
    )

    private fun CloudBookFileEntity.toRecord() = CloudBookFileRecord(
        cloudBookFileId = cloudBookFileId,
        mediaType = mediaType,
        relativePath = relativePath,
        fileName = fileName,
        status = status,
        sizeBytes = sizeBytes,
        contentHash = contentHash,
        contentHashAlgorithm = contentHashAlgorithm,
        remoteRevision = remoteRevision,
    )

    private fun List<CloudFileTransferEntity>.toAggregateStatus(): FileTransferStatus? {
        val supportedServerIds = transportByServer.keys + downloadTransportByServer.keys
        // Queued uploads to a server that takes no uploads (book storage off) are not activity.
        val relevant = filter { transfer ->
            transfer.serverId in supportedServerIds &&
                !(
                    transfer.direction == DIRECTION_UPLOAD &&
                        transportByServer[transfer.serverId]?.capabilities?.supportsUpload == false
                    )
        }
        val active = relevant.filter { transfer -> transfer.state in ACTIVE_STATES }
        if (active.isNotEmpty()) {
            val directions = active.mapTo(mutableSetOf(), CloudFileTransferEntity::direction)
            val phase = when {
                directions.size > 1 -> SyncPhase.TRANSFERRING_FILES
                DIRECTION_DOWNLOAD in directions -> SyncPhase.DOWNLOADING_FILES
                else -> SyncPhase.UPLOADING_FILES
            }
            return FileTransferStatus(
                phase = phase,
                activeItems = active.size,
                totalItems = active.size,
                bytesTransferred = active.sumOf(CloudFileTransferEntity::bytesTransferred),
                totalBytes = active.sumOf(CloudFileTransferEntity::sizeBytes),
                canRetry = false,
            )
        }
        // Surface failures until the user retries, cancels, or supersedes them —
        // lingering is bounded by those exits, never by time. A chapter's prepared
        // audio is the exception: its chapter row says it failed, and nothing on the
        // sync card can retry it, so it must not turn the whole sync into an error.
        val failed = relevant.filter { transfer ->
            transfer.state == STATE_FAILED &&
                !transfer.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true)
        }
        if (failed.isEmpty()) return null
        val latest = failed.maxBy(CloudFileTransferEntity::updatedAt)
        return FileTransferStatus(
            phase = if (latest.direction == DIRECTION_DOWNLOAD) {
                SyncPhase.DOWNLOADING_FILES
            } else {
                SyncPhase.UPLOADING_FILES
            },
            activeItems = 0,
            totalItems = failed.size,
            bytesTransferred = 0L,
            totalBytes = failed.sumOf(CloudFileTransferEntity::sizeBytes),
            error = latest.lastError,
            canRetry = true,
        )
    }

    private fun remainingDelayMillis(value: String): Long = runCatching {
        (kotlin.time.Instant.parse(value).toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds())
            .coerceAtLeast(0L)
    }.getOrDefault(0L)

    private fun isSessionExpired(expiresAt: String?): Boolean {
        if (expiresAt == null) return false
        val expiry = runCatching { kotlin.time.Instant.parse(expiresAt) }.getOrNull()
            ?: parseHttpDate(expiresAt)
            ?: return false
        return expiry <= Clock.System.now()
    }

    /** Accepts ISO-8601 and RFC 1123 (HTTP-date, the TUS `Upload-Expires` format). */
    private fun parseHttpDate(value: String): kotlin.time.Instant? {
        // E.g. "Wed, 21 Oct 2015 07:28:00 GMT"
        val parts = value.trim().split(' ', ',', ':')
            .mapNotNull { part -> part.takeIf { it.isNotEmpty() } }
        if (parts.size < 7) return null
        val day = parts[1].toIntOrNull() ?: return null
        val month = HTTP_DATE_MONTHS[parts[2].lowercase()] ?: return null
        val year = parts[3].toIntOrNull() ?: return null
        val hour = parts[4].toIntOrNull() ?: return null
        val minute = parts[5].toIntOrNull() ?: return null
        val second = parts[6].toIntOrNull() ?: return null
        fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()
        val iso = "$year-${pad2(month)}-${pad2(day)}T${pad2(hour)}:${pad2(minute)}:${pad2(second)}Z"
        return runCatching { kotlin.time.Instant.parse(iso) }.getOrNull()
    }

    private fun now(): String = Clock.System.now().toString()

    private fun String.fileName(): String = substringAfterLast('/').substringAfterLast('\\')

    private companion object {
        const val DIRECTION_UPLOAD = "upload"
        const val DIRECTION_DOWNLOAD = "download"

        /** A library audiobook the user stopped or removed, asked for by a start that was not theirs (S3). */
        const val ERROR_UPLOAD_STOPPED = "upload_stopped"
        const val FILE_STATUS_AVAILABLE = "available"
        const val ERROR_VERIFY_FAILED = "verify_failed"
        const val ERROR_RESTORE_UNAVAILABLE = "restore_unavailable"
        const val ERROR_ACCOUNT_SUSPENDED = "cloud_account_suspended"
        const val ERROR_FILE_NOT_OWNED = "cloud_book_file_not_owned"
        const val MAX_TRANSFER_ATTEMPTS = 10
        const val ERROR_FILE_EXISTS = "file_exists"
        const val FILE_STATUS_DELETING = "deleting"

        /** The server's storage cleanup runs every 15 minutes; a deleting slot is retried every 5, for 60. */
        const val CLEANUP_WAIT_MILLIS = 5 * 60 * 1_000L
        const val CLEANUP_WAITS = 12
        val RECOVERABLE_FINALIZE_REJECTIONS = setOf("upload_incomplete", "upload_expired")
        const val MAX_BACKOFF_EXPONENT = 6
        val NON_TERMINAL_STATES = ACTIVE_STATES
        val RECOVERABLE_STATES = ACTIVE_STATES.toList()
        val HTTP_DATE_MONTHS = mapOf(
            "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
            "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
        )
    }
}

@Single(binds = [AppInitializer::class])
class BookFileTransferRecoveryInitializer(
    private val transferEngine: BookFileTransferEngine,
    @Provided private val userRegistry: UserRegistry,
) : AppInitializer {
    override fun initialize() {
        scope.launch {
            userRegistry.observeActiveProfile().filterNotNull().first()
            transferEngine.recoverPendingTransfersAndFollowBookStorage()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
