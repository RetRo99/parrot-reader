package com.retro99.books.data.transfer

import com.retro99.books.domain.BookFileTransfer.Companion.ACTIVE_STATES
import com.retro99.books.domain.BookFileTransfer.Companion.COMPLETED as STATE_COMPLETED
import com.retro99.books.domain.BookFileTransfer.Companion.FAILED as STATE_FAILED
import com.retro99.books.domain.BookFileTransfer.Companion.CANCELLED as STATE_CANCELLED
import com.retro99.books.domain.BookFileTransfer.Companion.ENDED_STATES as TERMINAL_STATES
import com.retro99.books.data.AUDIOBOOK_CONTENT_HASH_ALGORITHM
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.LibraryAudiobookDurations
import com.retro99.books.data.PARROT_CLOUD_TRACK_EXTENSIONS
import com.retro99.books.data.audiobookCloudFileName
import com.retro99.books.data.audiobookTrackRows
import com.retro99.books.data.audiobookTrackNumber
import com.retro99.books.data.holdsWholeAudiobook
import com.retro99.books.data.storedAudiobookTrackCount
import com.retro99.books.data.trackRowsHash
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.books.domain.ParrotCloudSpaceRefusedException
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.cloudaccount.domain.CloudStorageUsageRepository
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryAudioTrackEntity
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

/** What a backUp did (S5): queued a track, or nothing because the user stopped the book or another backUp of it runs. */
internal sealed interface AudiobookBackUp {
    data class Queued(val transferId: String) : AudiobookBackUp
    data object Stopped : AudiobookBackUp
    data object Busy : AudiobookBackUp
}

/**
 * A library audiobook in Parrot Cloud is one row per track (`audio/0001.mp3`...), sent and
 * fetched one track at a time, in order, through the engine's own auxiliary transfers. This
 * class only orders them; the engine does every byte.
 */
internal class LibraryAudiobookCloud(
    private val engine: BookFileTransferEngine,
    private val scope: CoroutineScope,
    private val cloudFiles: CloudFilesDatabase,
    private val deviceFiles: DeviceFilesDatabase,
    private val libraryBooks: LibraryBooksDatabase,
    private val tracks: LibraryAudioTracksDatabase,
    private val fileStore: BookFileTransferFileStore?,
    private val storageUsage: CloudStorageUsageRepository?,
    private val durations: LibraryAudiobookDurations?,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val sequencesMutex = Mutex()
    private val sequences = mutableMapOf<String, Job>()
    private val bookLocks = mutableMapOf<String, Mutex>()

    /** Writing a stop and "not stopped, so enqueue one track" exclude each other; held for local database work only (S2). */
    private val stopMutex = Mutex()

    /** The user's stops still running (a track's cancel, Remove), by book; written under [stopMutex] with the marker (H1, J1). */
    private val stops = mutableListOf<Pair<String, CompletableDeferred<Unit>>>()

    /** Space refusals, kept until the next attempt: the answer to a tap, not a lasting state. */
    private val refusals = MutableStateFlow<Map<String, LibraryAudiobookCloudState.NotEnoughSpace>>(emptyMap())

    val keepsAudiobooks: Boolean get() = fileStore?.keepsAudiobooks == true

    /**
     * [byUser]: the user's own Back up, the only start that clears a stop (S3), and the only one
     * that waits for another backUp of the book; every other caller skips a busy book (S4).
     */
    suspend fun backUp(
        serverId: String,
        libraryBookId: String,
        attestation: UploadRightsAttestation,
        byUser: Boolean = false,
    ): AudiobookBackUp {
        val lock = lockOf(libraryBookId)
        if (byUser) {
            // A stop of the book still running (Remove, a track's cancel) finishes first, then this backs up the whole book (H1, J1).
            // First, before the lock and prepare: a stop made while this backUp runs stops it.
            while (true) {
                val running = stopMutex.withLock {
                    stops.firstOrNull { it.first == libraryBookId && !it.second.isCompleted }?.second
                        ?: run { clearStopLocked(serverId, libraryBookId); null }
                } ?: break
                running.join()
            }
            return lock.withLock { backUpLocked(serverId, libraryBookId, attestation) }
        }
        if (!lock.tryLock()) return AudiobookBackUp.Busy
        try {
            return backUpLocked(serverId, libraryBookId, attestation)
        } finally {
            lock.unlock()
        }
    }

    /** One backUp of a book at a time (P1): the next prepares from the state this one left. */
    private suspend fun lockOf(libraryBookId: String): Mutex =
        sequencesMutex.withLock { bookLocks.getOrPut(libraryBookId) { Mutex() } }

    private suspend fun backUpLocked(
        serverId: String,
        libraryBookId: String,
        attestation: UploadRightsAttestation,
    ): AudiobookBackUp {
        val (folder, bookTracks, stale, remaining) = prepare(serverId, libraryBookId)
        // Stopped during prepare (its space check is a network call): nothing is deleted either.
        if (isStopped(serverId, libraryBookId)) return AudiobookBackUp.Stopped
        // Until the first new track holds the attestation, this lets a restart finish the replacement (K2).
        if (stale.isNotEmpty()) markReplacing(serverId, libraryBookId, attestation)
        dropStaleTracks(serverId, libraryBookId, stale, keepCancelled = false)

        val first = remaining.firstOrNull() ?: bookTracks.first()
        val firstId = unlessStopped(serverId, libraryBookId) { enqueueTrack(serverId, libraryBookId, folder, first, attestation) }
            ?: run {
                // Stopped after markReplacing: a stopped book keeps no replacing marker (G4).
                endReplacement(libraryBookId)
                return AudiobookBackUp.Stopped
            }
        endReplacement(libraryBookId)
        if (remaining.isEmpty()) return AudiobookBackUp.Queued(firstId)
        startSequence(libraryBookId) {
            for (track in remaining) {
                val id = unlessStopped(serverId, libraryBookId) { enqueueTrack(serverId, libraryBookId, folder, track, attestation) }
                    ?: break
                if (awaitEnd(serverId, libraryBookId, id) != STATE_COMPLETED) break
            }
        }
        return AudiobookBackUp.Queued(firstId)
    }

    /**
     * The user's stop (S1): their cancel of a track upload, or Remove, writes the marker first, before
     * any wait, registered in the same locked block; the user's Back up waits until [block] ends (H1, J1).
     */
    suspend fun <T> stopping(serverId: String, libraryBookId: String, block: suspend () -> T): T {
        val stop = libraryBookId to CompletableDeferred<Unit>()
        stopMutex.withLock {
            markStoppedLocked(serverId, libraryBookId)
            stops += stop
        }
        try {
            return block()
        } finally {
            stop.second.complete(Unit)
            withContext(NonCancellable) { stopMutex.withLock { stops -= stop } }
        }
    }

    /** A marker row like the replacing one: completed, no track's path, never shown, never uploaded. */

    private suspend fun markStoppedLocked(serverId: String, libraryBookId: String) {
        if (cloudFiles.getTransfer(stoppedId(libraryBookId)) == null) {
            cloudFiles.insertTransfer(marker(stoppedId(libraryBookId), serverId, libraryBookId, STOPPED_PATH, rightsAttestation = null))
        }
    }

    /** Only the user's own Back up runs this, under [stopMutex] (S3): the stop and the book's cancelled rows go together. */
    private suspend fun clearStopLocked(serverId: String, libraryBookId: String) {
        cloudFiles.deleteTransfer(stoppedId(libraryBookId))
        uploads(serverId, libraryBookId).filter { it.state == STATE_CANCELLED }.forEach { cloudFiles.deleteTransfer(it.transferId) }
    }

    private suspend fun hasStopMarker(libraryBookId: String) = cloudFiles.getTransfer(stoppedId(libraryBookId)) != null

    /** The marker, or a cancelled track upload (the row a user's cancel leaves, also from before the marker). */
    suspend fun isStopped(serverId: String, libraryBookId: String): Boolean =
        hasStopMarker(libraryBookId) ||
            uploads(serverId, libraryBookId).any { it.state == STATE_CANCELLED }

    /** [block] (one local enqueue) runs only if the book is not stopped, atomically with any stop (S2); null when stopped. */
    suspend fun <T : Any> unlessStopped(serverId: String, libraryBookId: String, block: suspend () -> T): T? =
        stopMutex.withLock { if (isStopped(serverId, libraryBookId)) null else block() }

    /** What a backup of the book must delete and send; refuses (K1, K3) before anything changes. */
    private suspend fun prepare(serverId: String, libraryBookId: String, spaceCheck: Boolean = true): Replacement {
        requireKeepsAudiobooks()
        val folder = deviceFiles.getDeviceFile(libraryBookId, AUDIOBOOK)
            ?: error("This book has no $AUDIOBOOK file on this device")
        val bookTracks = tracks.getTracks(libraryBookId)
        require(bookTracks.isNotEmpty()) { "This audiobook has no tracks" }
        // The server takes only these: one track outside them and nothing of the book goes up.
        if (bookTracks.any { track -> track.fileName.substringAfterLast('.', "").lowercase() !in PARROT_CLOUD_TRACK_EXTENSIONS }) {
            refusals.update { it - libraryBookId }
            throw BookFileTransferRejectedException(ERROR_INVALID_METADATA)
        }
        val book = libraryBooks.getLibraryBookById(libraryBookId) ?: error("Book was not found")
        checkNotNull(book.remoteRevision) { "Book metadata must sync before its file can be backed up" }
        // Parrot Cloud matches this device: what is not one of its tracks goes, but only by the newest import (K1).
        val stale = staleTracks(libraryBookId, bookTracks)
        if (stale.isNotEmpty() && !isNewerThan(folder, stale)) {
            refusals.update { it - libraryBookId }
            throw BookFileTransferRejectedException(ERROR_FILE_EXISTS)
        }
        val kept = cloudTracks(libraryBookId).filterNot { it in stale }
        val remaining = bookTracks.filter { track -> !track.isAvailableIn(kept) }
        if (remaining.isNotEmpty()) {
            val stalePaths = stale.map { it.relativePath }.toSet()
            val inFlight = uploads(serverId, libraryBookId).any { it.state in ACTIVE_STATES && it.relativePath !in stalePaths }
            // Before any delete (K3), counting what the stale rows free: only an available row surely frees its bytes (M4).
            val freed = stale.filter { it.status == FILE_STATUS_AVAILABLE }.sumOf { it.sizeBytes }
            if (!inFlight && spaceCheck) checkSpace(libraryBookId, remaining.sumOf { it.sizeBytes }, freedBytes = freed)
        }
        refusals.update { it - libraryBookId }
        return Replacement(folder, bookTracks, stale, remaining)
    }

    private data class Replacement(
        val folder: DeviceFileEntity,
        val bookTracks: List<LibraryAudioTrackEntity>,
        val stale: List<CloudBookFileEntity>,
        val remaining: List<LibraryAudioTrackEntity>,
    )

    /** K1: this device's own import, made after every stale row was stored here (both on this device's clock). */
    private fun isNewerThan(folder: DeviceFileEntity, stale: List<CloudBookFileEntity>): Boolean {
        if (folder.origin != DeviceFileEntity.ORIGIN_IMPORT) return false
        val imported = instantOrNull(folder.addedAt) ?: return false
        // A time that cannot be read counts as newer: kept.
        return stale.all { row -> instantOrNull(row.updatedAt)?.let { it < imported } == true }
    }

    private fun instantOrNull(value: String): Instant? = runCatching { Instant.parse(value) }.getOrNull()

    /** The marker a replacement keeps until its first new track is queued: it holds the attestation (K2). */
    private suspend fun markReplacing(serverId: String, libraryBookId: String, attestation: UploadRightsAttestation) {
        val id = replacingId(libraryBookId)
        if (cloudFiles.getTransfer(id) != null) return
        cloudFiles.insertTransfer(marker(id, serverId, libraryBookId, REPLACING_PATH, json.encodeToString(attestation)))
    }

    private fun marker(
        id: String,
        serverId: String,
        libraryBookId: String,
        path: String,
        rightsAttestation: String?,
    ): CloudFileTransferEntity {
        val now = Clock.System.now().toString()
        return CloudFileTransferEntity(
            transferId = id,
            serverId = serverId,
            direction = DIRECTION_UPLOAD,
            libraryBookId = libraryBookId,
            cloudBookFileId = null,
            mediaType = AUDIOBOOK,
            stagingPath = null,
            sizeBytes = 0,
            bytesTransferred = 0,
            contentHash = null,
            contentHashAlgorithm = null,
            uploadId = null,
            storagePath = null,
            tusUploadUrl = null,
            tusExpiresAt = null,
            rightsAttestation = rightsAttestation,
            // No track's path: no enqueue matches or prunes it, and the engine never runs a completed row.
            relativePath = path,
            sourcePath = null,
            state = STATE_COMPLETED,
            attemptCount = 0,
            nextAttemptAt = null,
            lastError = null,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun replacingId(libraryBookId: String) = "replacing-$libraryBookId"

    private fun stoppedId(libraryBookId: String) = "stopped-$libraryBookId"

    /** The first new track holds the attestation now, or Remove ran: the replacement is over (K2). */
    private suspend fun endReplacement(libraryBookId: String) = cloudFiles.deleteTransfer(replacingId(libraryBookId))

    suspend fun restore(serverId: String, libraryBookId: String): String {
        requireKeepsAudiobooks()
        val store = requireNotNull(fileStore) { "Cloud download storage is unavailable" }
        val inCloud = cloudTracks(libraryBookId)
        // Only a whole book comes down: its count known and tracks 1..n all there.
        val count = checkNotNull(inCloud.storedAudiobookTrackCount()?.takeIf { inCloud.holdsWholeAudiobook(it) }) {
            "This audiobook is not whole in Parrot Cloud"
        }
        val rows = inCloud.filter { row ->
            row.status == FILE_STATUS_AVAILABLE && (audiobookTrackNumber(row.relativePath) ?: 0) in 1..count
        }
        val folder = store.libraryFolderPath(libraryBookId, AUDIOBOOK)

        val firstId = enqueueDownload(serverId, libraryBookId, folder, rows.first())
        startSequence(libraryBookId) {
            for (row in rows) {
                val id = enqueueDownload(serverId, libraryBookId, folder, row)
                if (awaitEnd(serverId, libraryBookId, id) != STATE_COMPLETED) return@startSequence
            }
            // Only now is it a playable book on this device: the folder row and the track rows.
            val entities = rows.map { row ->
                LibraryAudioTrackEntity(
                    libraryBookId = libraryBookId,
                    // audio/0004.mp3 is track 4 wherever it sits in the list: never packed.
                    trackIndex = audiobookTrackNumber(row.relativePath)!! - 1,
                    fileName = row.relativePath.removePrefix(TRACK_PREFIX),
                    sizeBytes = row.sizeBytes,
                    contentHash = row.contentHash,
                    durationMs = null,
                )
            }
            tracks.attachAudiobook(
                DeviceFileEntity(
                    libraryBookId = libraryBookId,
                    mediaType = AUDIOBOOK,
                    filePath = folder,
                    fileSize = entities.sumOf { it.sizeBytes },
                    contentHash = trackRowsHash(entities),
                    contentHashAlgorithm = AUDIOBOOK_CONTENT_HASH_ALGORITHM,
                    origin = DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD,
                    addedAt = Clock.System.now().toString(),
                    kind = null,
                ),
                entities,
            )
            durations?.measureMissing(libraryBookId)
        }
        return firstId
    }

    /** Remove from Parrot Cloud: every track row, and the transfers that would bring them back. */
    suspend fun remove(serverId: String, libraryBookId: String) {
        // No book lock (S4): a backUp running now stops at its next enqueue.
        stopping(serverId, libraryBookId) { removeStopped(serverId, libraryBookId) }
    }

    private suspend fun removeStopped(serverId: String, libraryBookId: String) {
        // A track queued before the stop is in the transfers read below; the sequence queues no other.
        sequencesMutex.withLock { sequences.remove(libraryBookId) }?.cancelAndJoin()
        endReplacement(libraryBookId)
        refusals.update { it - libraryBookId }
        val paths = (cloudTracks(libraryBookId).map { it.relativePath } +
            uploads(serverId, libraryBookId).map { it.relativePath }).filter { it.isNotEmpty() }.distinct().sorted()
        // One track that cannot be deleted does not stop the rest; it stays for Remove again.
        var firstFailure: Exception? = null
        for (path in paths) {
            try {
                engine.cancelUpload(serverId, libraryBookId, AUDIOBOOK, path, byRemove = true)
                engine.deleteRemoteFile(serverId, libraryBookId, AUDIOBOOK, path)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                if (firstFailure == null) firstFailure = exception
            }
        }
        firstFailure?.let { throw it }
    }

    /**
     * The book's tracks were replaced on this device: where Parrot Cloud holds others, back it up
     * again with the attestation an earlier upload of it here stored. None stored: left for the user.
     */
    suspend fun backUpReplaced(libraryBookId: String) {
        val earlier = cloudFiles.observeAllTransfers().first().firstOrNull { transfer ->
            transfer.libraryBookId == libraryBookId && transfer.mediaType == AUDIOBOOK &&
                transfer.direction == DIRECTION_UPLOAD && transfer.attestation() != null
        } ?: return
        val serverId = earlier.serverId
        // Waits for a running backUp: it runs in the engine's own scope, nobody waits on it (K4).
        lockOf(libraryBookId).withLock {
            if (staleTracks(libraryBookId, tracks.getTracks(libraryBookId)).isEmpty()) return
            if (isStopped(serverId, libraryBookId)) {
                // Stopped by the user: the old version's rows go (K1), nothing goes up, so no space check (M4), and it stays stopped.
                quietly {
                    dropStaleTracks(serverId, libraryBookId, prepare(serverId, libraryBookId, spaceCheck = false).stale, keepCancelled = true)
                }
            } else {
                quietly { backUpLocked(serverId, libraryBookId, earlier.attestation()!!) }
            }
        }
    }

    /** A track's Parrot Cloud file name carries the book's track count (`0004-of-0012.mp3`). */
    suspend fun cloudFileName(transfer: CloudFileTransferEntity): String? {
        val number = audiobookTrackNumber(transfer.relativePath) ?: return null
        val count = tracks.getTracks(transfer.libraryBookId).size.takeIf { it > 0 } ?: return null
        return audiobookCloudFileName(number, count, transfer.relativePath.substringAfterLast('.'))
    }

    /** After a retry of one track: go on with the rest of its book. */
    suspend fun resume(transfer: CloudFileTransferEntity) {
        if (transfer.direction == DIRECTION_UPLOAD) {
            val attestation = transfer.attestation() ?: return
            quietly { backUp(transfer.serverId, transfer.libraryBookId, attestation) }
        } else {
            quietly { restore(transfer.serverId, transfer.libraryBookId) }
        }
    }

    /**
     * At start, after the engine rescheduled the tracks that were in flight: books the app died
     * in the middle of go on. A book stopped by a refusal, a cancel or Remove (a `failed` or
     * `cancelled` row) stays stopped until the user starts it again.
     */
    suspend fun resumeAfterRestart() {
        val all = cloudFiles.observeAllTransfers().first().filter { it.mediaType == AUDIOBOOK && it.relativePath.isNotEmpty() }
        all.groupBy { Triple(it.serverId, it.libraryBookId, it.direction) }.forEach { (key, transfers) ->
            val (serverId, libraryBookId, direction) = key
            val active = transfers.any { it.state in ACTIVE_STATES }
            val failed = transfers.any { it.state == STATE_FAILED || it.state == STATE_CANCELLED }
            val replacing = transfers.any { it.transferId == replacingId(libraryBookId) }
            val completed = transfers.count { it.state == STATE_COMPLETED && it.relativePath !in MARKER_PATHS }
            if (direction == DIRECTION_UPLOAD) {
                // Stopped by the user: only their own Back up starts it again (S3).
                if (isStopped(serverId, libraryBookId)) return@forEach
                val trackCount = tracks.getTracks(libraryBookId).size
                // A replacement the app died in goes on, whatever its old rows say (K2).
                if (replacing || active || (!failed && completed < trackCount)) {
                    val attestation = transfers.firstNotNullOfOrNull { it.attestation() } ?: return@forEach
                    quietly { backUp(serverId, libraryBookId, attestation) }
                }
            } else {
                val halfDone = deviceFiles.getDeviceFile(libraryBookId, AUDIOBOOK) == null &&
                    completed < cloudTracks(libraryBookId).size
                if (active || (!failed && halfDone)) quietly { restore(serverId, libraryBookId) }
            }
        }
    }

    fun observe(serverId: String, libraryBookId: String): Flow<LibraryAudiobookCloudState> = combine(
        cloudFiles.observeTransfers(serverId, libraryBookId),
        cloudFiles.observeFileStates(),
        deviceFiles.observeAllDeviceFiles(),
        refusals,
    ) { transfers, _, _, refused -> transfers to refused[libraryBookId] }
        .map { (transfers, refused) -> refused ?: stateOf(libraryBookId, transfers) }

    private suspend fun stateOf(
        libraryBookId: String,
        transfers: List<CloudFileTransferEntity>,
    ): LibraryAudiobookCloudState {
        val bookTransfers = transfers.filter { it.mediaType == AUDIOBOOK && it.relativePath.isNotEmpty() }
        val inCloud = cloudTracks(libraryBookId)
        val available = inCloud.filter { it.status == FILE_STATUS_AVAILABLE }
        val onDevice = deviceFiles.getDeviceFile(libraryBookId, AUDIOBOOK) != null
        val storedCount = inCloud.storedAudiobookTrackCount()
        if (onDevice) {
            val bookTracks = tracks.getTracks(libraryBookId)
            val total = bookTracks.sumOf { it.sizeBytes }
            bookTransfers.firstOrNull { it.direction == DIRECTION_UPLOAD && it.state in ACTIVE_STATES }?.let { active ->
                val doneBytes = bookTracks.filter { it.isAvailableIn(inCloud) }.sumOf { it.sizeBytes }
                return LibraryAudiobookCloudState.Uploading(
                    track = trackOf(active),
                    trackCount = bookTracks.size,
                    bytesTransferred = doneBytes + active.bytesTransferred,
                    totalBytes = total,
                )
            }
            // Parrot Cloud has more of the book than this device: what is here plays.
            if (storedCount != null && storedCount > bookTracks.size) {
                return LibraryAudiobookCloudState.PartlyOnDevice(bookTracks.size, storedCount)
            }
            val count = bookTracks.count { it.isAvailableIn(inCloud) }
            return when {
                count == 0 -> LibraryAudiobookCloudState.NotInCloud
                count == bookTracks.size -> LibraryAudiobookCloudState.InCloud(count, total)
                else -> LibraryAudiobookCloudState.PartlyInCloud(count, bookTracks.size)
            }
        }
        if (available.isEmpty()) return LibraryAudiobookCloudState.NotInCloud
        // Each track number once: 0004.mp3 beside 0004.m4a is one track (K5).
        val availableTracks = available.map { audiobookTrackNumber(it.relativePath) ?: 0 }.distinct().size
        // Without a stored count the highest track there stands in, and the book is never whole.
        val trackCount = storedCount ?: available.maxOf { audiobookTrackNumber(it.relativePath) ?: 0 }.coerceAtLeast(availableTracks)
        val downloads = bookTransfers.filter { it.direction == DIRECTION_DOWNLOAD }
        val total = available.sumOf { it.sizeBytes }
        downloads.firstOrNull { it.state in ACTIVE_STATES }?.let { active ->
            val doneBytes = downloads.filter { it.state == STATE_COMPLETED }.sumOf { it.sizeBytes }
            return LibraryAudiobookCloudState.Downloading(
                track = trackOf(active),
                trackCount = trackCount,
                bytesTransferred = doneBytes + active.bytesTransferred,
                totalBytes = total,
            )
        }
        val fetched = downloads.count { it.state == STATE_COMPLETED }
        return when {
            fetched > 0 -> LibraryAudiobookCloudState.PartlyOnDevice(fetched, trackCount)
            inCloud.holdsWholeAudiobook(storedCount) -> LibraryAudiobookCloudState.InCloud(trackCount, total)
            else -> LibraryAudiobookCloudState.PartlyInCloud(availableTracks, trackCount)
        }
    }

    private suspend fun checkSpace(libraryBookId: String, neededBytes: Long, freedBytes: Long) {
        val usage = storageUsage ?: return
        // When the usage cannot be read, the server's reserve decides track by track.
        val free = try {
            usage.getStorageUsage().availableBytes + freedBytes
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            return
        }
        if (neededBytes > free) {
            refusals.update { it + (libraryBookId to LibraryAudiobookCloudState.NotEnoughSpace(neededBytes, free)) }
            throw ParrotCloudSpaceRefusedException(neededBytes = neededBytes, freeBytes = free)
        }
    }

    private suspend fun enqueueTrack(
        serverId: String,
        libraryBookId: String,
        folder: DeviceFileEntity,
        track: LibraryAudioTrackEntity,
        attestation: UploadRightsAttestation,
    ): String = engine.enqueueAuxiliaryUpload(
        serverId = serverId,
        libraryBookId = libraryBookId,
        mediaType = AUDIOBOOK,
        relativePath = track.cloudPath,
        sourcePath = "${folder.filePath}/${track.fileName}",
        sizeBytes = track.sizeBytes,
        contentHash = track.contentHash,
        contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
        rightsAttestation = attestation,
    )

    private suspend fun enqueueDownload(
        serverId: String,
        libraryBookId: String,
        folder: String,
        row: CloudBookFileEntity,
    ): String = engine.enqueueAuxiliaryDownload(
        serverId = serverId,
        libraryBookId = libraryBookId,
        mediaType = AUDIOBOOK,
        relativePath = row.relativePath,
        destinationPath = "$folder/${row.relativePath.removePrefix(TRACK_PREFIX)}",
    )

    /** Waits until the transfer is done one way or another; null when it was removed. */
    private suspend fun awaitEnd(serverId: String, libraryBookId: String, transferId: String): String? =
        cloudFiles.observeTransfers(serverId, libraryBookId)
            .map { transfers -> transfers.firstOrNull { it.transferId == transferId }?.state }
            .first { state -> state == null || state in TERMINAL_STATES }

    /** One sequence per book: asking again while it runs joins the one running. */
    private suspend fun startSequence(libraryBookId: String, block: suspend () -> Unit) {
        sequencesMutex.withLock {
            if (sequences[libraryBookId]?.isActive == true) return
            sequences[libraryBookId] = scope.launch {
                try {
                    block()
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    // A track that cannot be queued leaves the book partly done; Resume tries again.
                }
            }
        }
    }

    /**
     * Rows that are not one of [bookTracks] (path and hash), or carry another track count. A row
     * with no count (an earlier test build) is kept, as LA3 kept it.
     */
    private suspend fun staleTracks(libraryBookId: String, bookTracks: List<LibraryAudioTrackEntity>): List<CloudBookFileEntity> =
        cloudTracks(libraryBookId).filterNot { row ->
            val count = listOf(row).storedAudiobookTrackCount()
            bookTracks.any { track -> row.relativePath == track.cloudPath && row.contentHash == track.contentHash } &&
                (count == null || count == bookTracks.size)
        }

    /**
     * Each stale row goes, and its transfers with it (so the path is reserved again, not taken as
     * done); one that cannot be deleted stops the backup. [keepCancelled] keeps a stopped book stopped.
     */
    private suspend fun dropStaleTracks(
        serverId: String,
        libraryBookId: String,
        stale: List<CloudBookFileEntity>,
        keepCancelled: Boolean,
    ) {
        if (stale.isEmpty()) return
        // Joined, so the old sequence cannot queue a track between the deletes.
        sequencesMutex.withLock { sequences.remove(libraryBookId) }?.cancelAndJoin()
        val paths = stale.map { it.relativePath }.toSet()
        uploads(serverId, libraryBookId).filter { it.relativePath in paths }.forEach { transfer ->
            if (keepCancelled && transfer.state == STATE_CANCELLED) return@forEach
            // Deleted, never cancelled, not even for a moment: a cancelled row would stop the restart that finishes this (K2, G3).
            engine.stopTransfer(transfer.transferId, drop = true)
            cloudFiles.deleteTransfer(transfer.transferId)
        }
        for (row in stale) engine.deleteRemoteFile(serverId, libraryBookId, AUDIOBOOK, row.relativePath)
    }

    /** The book's track rows; a `deleting` row (the server's echo of a delete) is no longer in Parrot Cloud (M1). */
    private suspend fun cloudTracks(libraryBookId: String): List<CloudBookFileEntity> =
        cloudFiles.getFileStates(libraryBookId).audiobookTrackRows()

    /** The book's track uploads: never the replacing or stopped marker. */
    private suspend fun uploads(serverId: String, libraryBookId: String): List<CloudFileTransferEntity> =
        cloudFiles.observeTransfers(serverId, libraryBookId).first().filter {
            it.direction == DIRECTION_UPLOAD && it.mediaType == AUDIOBOOK && it.relativePath.isNotEmpty() && it.relativePath !in MARKER_PATHS
        }

    private fun requireKeepsAudiobooks() {
        if (!keepsAudiobooks) throw BookFileTransferRejectedException(ERROR_UNSUPPORTED)
    }

    private fun CloudFileTransferEntity.attestation(): UploadRightsAttestation? =
        rightsAttestation?.let { raw -> runCatching { json.decodeFromString<UploadRightsAttestation>(raw) }.getOrNull() }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // Left as it stands; the book's state says what is missing.
        }
    }

    /** The track number from its path, never 0. */
    private fun trackOf(transfer: CloudFileTransferEntity): Int = audiobookTrackNumber(transfer.relativePath) ?: 1

    private val LibraryAudioTrackEntity.cloudPath: String get() = TRACK_PREFIX + fileName

    private fun LibraryAudioTrackEntity.isAvailableIn(rows: List<CloudBookFileEntity>): Boolean = rows.any { row ->
        row.relativePath == cloudPath && row.status == FILE_STATUS_AVAILABLE && row.contentHash == contentHash
    }

    private companion object {
        const val AUDIOBOOK = "audiobook"
        const val TRACK_PREFIX = "audio/"
        const val DIRECTION_UPLOAD = "upload"
        const val DIRECTION_DOWNLOAD = "download"
        const val FILE_STATUS_AVAILABLE = "available"
        const val ERROR_UNSUPPORTED = "audiobook_files_unsupported"

        /** Parrot Cloud holds a newer copy, or one this device did not import: shown with its existing text (K1). */
        const val ERROR_FILE_EXISTS = "file_exists"
        const val REPLACING_PATH = "audio/replacing"
        const val STOPPED_PATH = "audio/stopped"
        val MARKER_PATHS = setOf(REPLACING_PATH, STOPPED_PATH)

        /** What the server answers for a track outside its list; refused here before any reserve. */
        const val ERROR_INVALID_METADATA = "invalid_upload_metadata"
    }
}
