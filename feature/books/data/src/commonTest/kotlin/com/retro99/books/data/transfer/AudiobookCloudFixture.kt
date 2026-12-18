package com.retro99.books.data.transfer

import com.retro99.analytics.api.Analytics
import com.retro99.books.data.AudioTrackDurationMeasurer
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.FakeDeviceFilesDatabase
import com.retro99.books.data.FakeLibraryBooksDatabase
import com.retro99.books.data.InMemoryAudioTracks
import com.retro99.books.data.InMemoryCloudFilesDatabase
import com.retro99.books.data.InMemoryFileStore
import com.retro99.books.data.LibraryAudiobookDurations
import com.retro99.books.data.sha256
import com.retro99.books.data.testDeviceFile
import com.retro99.books.data.testLibraryBook
import com.retro99.books.data.toHexString
import com.retro99.books.domain.BookFileDeletionTransport
import com.retro99.books.domain.BookFileDownloadRequest
import com.retro99.books.domain.BookFileDownloadTransport
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.BookFileTransferTransport
import com.retro99.books.domain.BookFileUploadRequest
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.TransferResumeMode
import com.retro99.books.domain.TransferTransportCapabilities
import com.retro99.books.domain.UploadReservation
import com.retro99.books.domain.UploadReservationResult
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.books.domain.UploadSessionResult
import com.retro99.cloudaccount.domain.CloudStorageUsage
import com.retro99.cloudaccount.domain.CloudStorageUsageRepository
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryAudioTrackEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

internal const val AB_SERVER = "parrot-cloud"
internal const val AB_BOOK = "abababab-abab-4bab-8bab-abababababab"
internal const val AB_FOLDER = "/library/${AB_BOOK}_audiobook"
internal val AB_ATTESTATION = UploadRightsAttestation(
    attestedAt = "2026-10-18T00:00:00Z",
    tosVersion = "test",
    attestationVersion = "test",
)

/** Track [index] (from 0): its bytes differ in length so sizes are told apart. */
internal fun trackBytes(index: Int): ByteArray = "track-${index + 1}-".repeat(index + 2).encodeToByteArray()

internal fun trackName(index: Int, extension: String = "mp3") = (index + 1).toString().padStart(4, '0') + ".$extension"

internal fun trackPath(index: Int, extension: String = "mp3") = "audio/${trackName(index, extension)}"

/** Track [index]'s file name in Parrot Cloud: with the book's track count [of], as the app sends it. */
internal fun cloudTrackName(index: Int, of: Int?) =
    if (of == null) trackName(index) else "${(index + 1).toString().padStart(4, '0')}-of-${of.toString().padStart(4, '0')}.mp3"

/** The same book's tracks as Parrot Cloud rows, available; [of] null is a row with no count (an earlier test build). */
internal fun cloudTrack(index: Int, status: String = "available", of: Int? = null) = CloudBookFileEntity(
    libraryBookId = AB_BOOK,
    cloudBookFileId = "file-${trackPath(index)}",
    mediaType = "audiobook",
    relativePath = trackPath(index),
    fileName = cloudTrackName(index, of),
    status = status,
    sizeBytes = trackBytes(index).size.toLong(),
    contentHash = sha256(trackBytes(index)).toHexString(),
    contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
    remoteRevision = 1,
    // Stored on this device before its import ([AB_IMPORTED_AT]): a replace may delete it (K1).
    updatedAt = "2026-09-01T00:00:00Z",
)

/** When the fixture's audiobook was imported on this device (its device_files addedAt). */
internal const val AB_IMPORTED_AT = "2026-10-01T00:00:00Z"

internal class FakeStorageUsage(var availableBytes: Long = 200L * 1024 * 1024) : CloudStorageUsageRepository {
    var calls = 0

    /** Call number [heldCall] waits for [release]: a prepare that stalls in its space check. */
    var heldCall: Int? = null
    val release = CompletableDeferred<Unit>()
    override suspend fun getStorageUsage(): CloudStorageUsage {
        calls++
        if (calls == heldCall) release.await()
        return CloudStorageUsage(usedBytes = 0, reservedBytes = 0, quotaBytes = availableBytes, availableBytes = availableBytes)
    }
}

/**
 * Records every reserve, streams the real bytes, refuses or hangs where told. With [cloudRows], a
 * reserve over an available row of other bytes is refused `file_exists`, as the server does. With
 * [deletingSlots] (cloud file ids, `file-<path>`), a reserve over a slot still `deleting` is
 * refused `file_exists` with that occupant, as the server does until its storage cleanup runs.
 */
internal class AudiobookTransport(
    private val store: InMemoryFileStore,
    private val refuseQuotaAt: Set<String> = emptySet(),
    private val hangUploadAt: Set<String> = emptySet(),
    private val cloudRows: () -> List<CloudBookFileEntity> = { emptyList() },
    private val deletingSlots: () -> Set<String> = { emptySet() },
    /** The first reserve of each of these paths waits until it is cancelled; later ones go. */
    private val holdFirstReserveAt: Set<String> = emptySet(),
) : BookFileTransferTransport {
    private val heldOnce = mutableSetOf<String>()

    /** Set: every cancel waits for it, as a network cancel that takes its time. */
    var holdCancel: CompletableDeferred<Unit>? = null

    /** Set: a reserve held by [holdFirstReserveAt] ends its cancel only after it, a job slow to stop (J1). */
    var holdReserveCancel: CompletableDeferred<Unit>? = null

    /** Set: every reserve waits for it, as a slow network call. */
    var holdReserve: CompletableDeferred<Unit>? = null
    val reserved = mutableListOf<String>()
    val reservedFileNames = mutableListOf<String>()
    val reservedMediaTypes = mutableListOf<String>()
    val attestations = mutableListOf<UploadRightsAttestation>()
    val uploaded = mutableListOf<String>()
    val finalized = mutableListOf<String>()

    override val serverId = AB_SERVER
    override val capabilities = TransferTransportCapabilities(
        resumeMode = TransferResumeMode.ByteOffset,
        supportsClientSuppliedId = true,
        supportsReplaceInPlace = true,
        supportsUpload = true,
    )

    override suspend fun reserve(request: BookFileUploadRequest): UploadReservationResult {
        reserved += request.relativePath
        reservedFileNames += request.fileName
        reservedMediaTypes += request.mediaType
        attestations += request.rightsAttestation
        if (request.relativePath in holdFirstReserveAt && heldOnce.add(request.relativePath)) {
            try {
                awaitCancellation()
            } finally {
                holdReserveCancel?.let { hold -> withContext(NonCancellable) { hold.await() } }
            }
        }
        holdReserve?.await()
        if (request.relativePath in refuseQuotaAt) {
            return UploadReservationResult.Rejected(reason = "quota_exceeded", usedBytes = 1, quotaBytes = 1)
        }
        if (cloudRows().any { row ->
                row.relativePath == request.relativePath && row.status == "available" && row.contentHash != request.contentHash
            }
        ) {
            return UploadReservationResult.Rejected(reason = "file_exists")
        }
        if ("file-${request.relativePath}" in deletingSlots()) {
            return UploadReservationResult.Rejected(
                reason = "file_exists",
                existing = CloudBookFileRecord(
                    cloudBookFileId = "file-${request.relativePath}",
                    mediaType = request.mediaType,
                    relativePath = request.relativePath,
                    fileName = "old-${request.fileName}",
                    status = "deleting",
                    sizeBytes = 1,
                    contentHash = "old",
                    contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
                    remoteRevision = 2,
                ),
            )
        }
        return UploadReservationResult.Reserved(
            UploadReservation(
                uploadId = "upload-${request.relativePath}",
                cloudBookFileId = "file-${request.relativePath}",
                storagePath = "users/u/books/b/${request.relativePath.hashCode()}",
                uploadEndpoint = "/storage/v1/upload/resumable",
            ),
        )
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
        val bytes = store.files[request.localPath] ?: error("No bytes at ${request.localPath}")
        onSession("https://cloud.example/${request.relativePath}", null)
        if (request.relativePath in hangUploadAt) {
            onProgress(1)
            awaitCancellation()
        }
        uploaded += request.relativePath
        onChunkHashed(bytes)
        onProgress(bytes.size.toLong())
        return UploadSessionResult("https://cloud.example/${request.relativePath}", null, bytes.size.toLong())
    }

    override suspend fun finalize(reservation: UploadReservation, request: BookFileUploadRequest): CloudBookFileRecord {
        // As the server: bytes this session never received are not a finished upload.
        if (request.relativePath !in uploaded) throw BookFileTransferRejectedException("upload_incomplete")
        finalized += request.relativePath
        return CloudBookFileRecord(
            cloudBookFileId = reservation.cloudBookFileId,
            mediaType = request.mediaType,
            relativePath = request.relativePath,
            fileName = request.fileName,
            status = "available",
            sizeBytes = request.sizeBytes,
            contentHash = request.contentHash,
            contentHashAlgorithm = request.contentHashAlgorithm,
            remoteRevision = 1,
        )
    }

    override suspend fun cancel(reservation: UploadReservation?, resumeUrl: String?) {
        holdCancel?.await()
    }
}

internal class AudiobookDownloads(
    private val bytesByFileId: Map<String, ByteArray>,
    private val refuseAt: Set<String> = emptySet(),
    private val hangAt: Set<String> = emptySet(),
) : BookFileDownloadTransport {
    val downloaded = mutableListOf<String>()
    override val serverId = AB_SERVER
    override val supportsDownload = true

    override suspend fun download(
        request: BookFileDownloadRequest,
        resumeOffset: Long,
        onResponseOffset: suspend (offset: Long) -> Unit,
        onChunk: suspend (bytes: ByteArray) -> Unit,
    ) {
        if (request.cloudBookFileId in refuseAt) throw BookFileTransferRejectedException("cloud_file_unavailable")
        if (request.cloudBookFileId in hangAt) awaitCancellation()
        downloaded += request.cloudBookFileId
        onResponseOffset(0)
        onChunk(bytesByFileId.getValue(request.cloudBookFileId))
    }
}

internal class RecordingDeletionTransport : BookFileDeletionTransport {
    val deleted = mutableListOf<String>()
    val failAt = mutableSetOf<String>()
    val hangAt = mutableSetOf<String>()

    /** Deletes of these wait for [release]: a delete that hangs and then returns. */
    val holdAt = mutableSetOf<String>()
    val release = CompletableDeferred<Unit>()

    /** Only the first delete of each of these waits for [release]; a later delete of it goes at once. */
    val holdOnceAt = mutableSetOf<String>()

    /** Deleted files whose slot the server's storage cleanup has not freed yet; a test clears it. */
    val deleting = mutableSetOf<String>()
    override val serverId = AB_SERVER
    override suspend fun delete(cloudBookFileId: String) {
        if (cloudBookFileId in failAt) error("delete of $cloudBookFileId failed")
        if (cloudBookFileId in hangAt) awaitCancellation()
        if (cloudBookFileId in holdAt) release.await()
        if (holdOnceAt.remove(cloudBookFileId)) release.await()
        deleted += cloudBookFileId
        deleting += cloudBookFileId
    }
}

/** Book downloads (empty path) installed as device copies, as the real finalizer does. */
internal class BookFinalizer(private val files: InMemoryCloudFilesDatabase) : DownloadTransferFinalizer {
    val finalized = mutableListOf<BookFileDownloadRequest>()
    override suspend fun finalize(transfer: CloudFileTransferEntity, request: BookFileDownloadRequest): CloudFileTransferEntity {
        finalized += request
        val completed = transfer.copy(state = "completed", stagingPath = null, bytesTransferred = request.sizeBytes)
        files.updateTransfer(completed)
        return completed
    }
}

internal class FixedMeasurer(private val ms: Long = 60_000) : AudioTrackDurationMeasurer {
    val measured = mutableListOf<String>()
    override suspend fun measureMs(path: String): Long? {
        measured += path
        return ms
    }
}

/**
 * One library book [AB_BOOK]; with [onDevice] its audiobook folder of [trackCount] tracks is on
 * this device, with [withEpub] an EPUB beside it. Everything persists in the fakes, so a second
 * engine over the same fakes is the app after a restart.
 */
internal class AudiobookCloudFixture(
    val testScope: TestScope,
    val trackCount: Int = 3,
    onDevice: Boolean = true,
    withEpub: Boolean = false,
    remoteRevision: Long? = 1,
    cloudFiles: List<CloudBookFileEntity> = emptyList(),
    val usage: FakeStorageUsage = FakeStorageUsage(),
    origin: String = DeviceFileEntity.ORIGIN_IMPORT,
    importedAt: String = AB_IMPORTED_AT,
) {
    val store = InMemoryFileStore()
    val files = InMemoryCloudFilesDatabase(*cloudFiles.toTypedArray())
    val books = FakeLibraryBooksDatabase(testLibraryBook(AB_BOOK, remoteRevision = remoteRevision))
    val deviceFiles = FakeDeviceFilesDatabase()
    val tracks = InMemoryAudioTracks(books, deviceFiles)
    val deletions = RecordingDeletionTransport()
    val measurer = FixedMeasurer()
    val epubBytes = "an epub".encodeToByteArray()

    init {
        if (onDevice) {
            val entities = (0 until trackCount).map { index ->
                store.files["$AB_FOLDER/${trackName(index)}"] = trackBytes(index)
                LibraryAudioTrackEntity(
                    libraryBookId = AB_BOOK,
                    trackIndex = index,
                    fileName = trackName(index),
                    sizeBytes = trackBytes(index).size.toLong(),
                    contentHash = sha256(trackBytes(index)).toHexString(),
                    durationMs = null,
                )
            }
            tracks.tracks.value = entities
            deviceFiles.files.value = deviceFiles.files.value + testDeviceFile(
                AB_BOOK,
                mediaType = "audiobook",
                filePath = AB_FOLDER,
                contentHash = "track-list-hash",
                fileSize = entities.sumOf { it.sizeBytes },
                origin = origin,
            ).copy(addedAt = importedAt)
        }
        if (withEpub) {
            store.files["/library/${AB_BOOK}_ebook.epub"] = epubBytes
            deviceFiles.files.value = deviceFiles.files.value + testDeviceFile(
                AB_BOOK,
                contentHash = sha256(epubBytes).toHexString(),
                fileSize = epubBytes.size.toLong(),
            )
        }
    }

    val trackSizes: List<Long> get() = (0 until trackCount).map { trackBytes(it).size.toLong() }

    /** A new engine over the same persisted state; [job] dies with it to stand for the app being killed. */
    fun engine(
        transport: AudiobookTransport = AudiobookTransport(store),
        downloads: AudiobookDownloads? = null,
        job: Job = Job(),
        cloudFiles: CloudFilesDatabase = files,
        analytics: Analytics? = null,
        /** Null: the test's own dispatcher. A real one runs the queue on other threads. */
        queueContext: CoroutineContext? = null,
    ) = BookFileTransferEngine(
        cloudFilesDatabase = cloudFiles,
        deviceFilesDatabase = deviceFiles,
        libraryBooksDatabase = books,
        transports = listOf(transport),
        downloadTransports = listOfNotNull(downloads),
        deletionTransports = listOf(deletions),
        downloadFinalizer = BookFinalizer(files),
        fileStore = store,
        audioTracksDatabase = tracks,
        storageUsage = usage,
        audiobookDurations = LibraryAudiobookDurations(tracks, deviceFiles, measurer),
        analytics = analytics,
        queueContext = (queueContext ?: StandardTestDispatcher(testScope.testScheduler)) + job,
    )

    fun transfers(): List<CloudFileTransferEntity> = files.transfers.value.values.toList()

    fun audiobookRows(): List<CloudBookFileEntity> =
        files.fileStates.value.filter { it.libraryBookId == AB_BOOK && it.mediaType == "audiobook" }
}
