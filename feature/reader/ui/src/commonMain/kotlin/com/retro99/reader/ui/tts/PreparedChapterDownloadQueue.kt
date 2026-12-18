package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.reader.ui.reader.PreparedChapterCloudAudio
import com.retro99.reader.ui.reader.PreparedChapterDownloadInputs
import com.retro99.reader.ui.reader.PreparedChapterDownloadState
import com.retro99.reader.ui.reader.PreparedChapterTransfer
import com.retro99.reader.ui.reader.PREPARED_DOWNLOAD_HEADROOM
import com.retro99.reader.ui.reader.preparedChapterDownloadState
import com.retro99.reader.ui.reader.shouldStartPreparedChapterDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import okio.FileSystem
import okio.Path

internal data class PreparedChapterCloudProgress(
    val id: PreparedChapterId,
    val relativePath: String,
    val receivedBytes: Long,
    val totalBytes: Long,
    val installing: Boolean = false,
)

/**
 * The other half of Step 3's queue: a chapter another device prepared, fetched
 * on request and only on request.
 *
 * A device learns what the cloud holds from `cloud_book_files` rows it already
 * syncs, grouped by the chapter-href hash in the relative path. It cannot read
 * the voice and speed back out of that path, because they are a hash too, so
 * what it can say is whether the archive matches the settings now selected.
 *
 * Nothing is ever installed that has not been verified twice: the engine checks
 * the cloud's content hash before the bytes reach the inbox, and
 * [TtsPreparedChapterArchive.unpack] checks the archive against the manifest
 * and the chapter it is being installed into before anything is moved into the
 * prepared store.
 */
internal class PreparedChapterDownloadQueue(
    private val store: TtsPreparedStore,
    private val archive: TtsPreparedChapterArchive,
    /** Where a fetched archive lands before it is verified and unpacked. */
    private val inbox: Path,
    private val transfers: BookFileTransferManager,
    private val account: PreparedBackupAccount,
    private val freeBytes: () -> Long,
    private val scope: CoroutineScope,
    /**
     * Called whenever this chapter's download changes, the last time being when
     * it is installed or refused. See [PreparedChapterBackupQueue].
     */
    private val onTransferChanged: () -> Unit = {},
    private val serverId: String = PARROT_CLOUD_SERVER_ID,
    private val writes: TtsPreparedChapterWriteCoordinator = TtsPreparedChapterWriteCoordinator(),
    private val currentlyPlaying: () -> PreparedChapterId? = { null },
    /** True when the connection costs data (unknown counts as not metered): automatic fetches wait (QA-BUG-0309). */
    private val onMeteredNetwork: () -> Boolean = { false },
) {
    /**
     * Archives this device fetched and then refused. In memory only: after a
     * restart the row offers Download again, which is the right offer, because
     * the cloud may hold a different file by then.
     */
    // (libraryBookId, relativePath): two books can hold a chapter at the same path.
    private val rejected = mutableSetOf<Pair<String, String>>()
    private val installing = Mutex()
    // The startup inbox sweep must not remove a folder while recovery is installing it.
    private val automaticPreparation = Mutex()
    private val intentFile = inbox / INSTALL_INTENT_FILE
    private val intentJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /** What the cloud holds for this chapter, or null for nothing. */
    suspend fun cloudAudioFor(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
    ): PreparedChapterCloudAudio? = chosen(id, settings, voiceCandidates)?.let { file ->
        val forCurrentSettings = file.relativePath == archive.relativePath(id.chapterHref, settings)
        PreparedChapterCloudAudio(
            sizeBytes = file.sizeBytes,
            forCurrentSettings = forCurrentSettings,
            voiceLabel = voiceCandidates.firstOrNull { (candidate, _) ->
                !forCurrentSettings && candidate.voiceId != settings.voiceId &&
                    archive.relativePath(id.chapterHref, candidate) == file.relativePath
            }?.second,
        )
    }

    /** Exact-settings-only preflight for the queue runner; manual Download keeps [download]. */
    suspend fun exactCloudFileForPreparation(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
    ): CloudBookFileRecord? {
        if (!cloudPossibleFor(id) || account.snapshot() == null) return null
        val exactPath = archive.relativePath(id.chapterHref, settings)
        fun exact(files: List<CloudBookFileRecord>) = files.firstOrNull { file ->
            file.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true) &&
                file.relativePath == exactPath && file.status == STATUS_AVAILABLE && file.sizeBytes > 0
        }
        suspend fun currentFiles() = try {
            transfers.cloudFilesFor(id.bookId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }

        exact(currentFiles())?.let { return it }
        try {
            withTimeoutOrNull(CLOUD_LIST_REFRESH_TIMEOUT_MS) {
                transfers.refreshCloudFilesFor(id.bookId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A stale local list is still useful if the bounded refresh cannot run.
        }
        return exact(currentFiles())
    }

    /** Downloads, verifies against the actual book keys and installs; false means generate locally. */
    suspend fun prepareFromCloud(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        automatic: Boolean = false,
        distanceFromCheckpoint: Int = 0,
        checkpointHref: String = id.chapterHref,
        canInstall: suspend () -> Boolean = { true },
        onProgress: (PreparedChapterCloudProgress?) -> Unit = {},
    ): Boolean = automaticPreparation.withLock {
        prepareFromCloudLocked(id, settings, keys, automatic, distanceFromCheckpoint, checkpointHref, canInstall, onProgress)
    }

    private suspend fun prepareFromCloudLocked(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        automatic: Boolean,
        distanceFromCheckpoint: Int,
        checkpointHref: String,
        canInstall: suspend () -> Boolean,
        onProgress: (PreparedChapterCloudProgress?) -> Unit,
    ): Boolean {
        if (keys.isEmpty()) return false
        // RA-42 round 3: taken before anything else, so a delete of the book from here on wins.
        val sinceBook = writes.bookGeneration(id.bookId)
        if (store.state(id, settings) is PreparedChapterState.Ready) return true
        if (!canInstall()) return false

        val exactPath = archive.relativePath(id.chapterHref, settings)
        val intent = readIntent()?.takeIf { saved ->
            saved.id == id && saved.settings == settings && saved.relativePath == exactPath
        }
        inbox.mkdirs()
        var relativePath = intent?.relativePath
        var destination = intent?.let { inbox / it.destinationName }
        var transferId: String? = null
        onTransferChanged()
        try {
            if (intent != null) {
                val existing = transfers.transfersFor(serverId, id.bookId).lastOrNull { row ->
                    row.direction == DIRECTION_DOWNLOAD && row.relativePath == intent.relativePath
                }
                if (destination?.isFile() == true &&
                    (existing == null || existing.state in TERMINAL_TRANSFER_STATES)
                ) {
                    onProgress(PreparedChapterCloudProgress(id, intent.relativePath, existing?.bytesTransferred ?: 0, existing?.totalBytes ?: 0))
                    onProgress(PreparedChapterCloudProgress(id, intent.relativePath, existing?.bytesTransferred ?: 0, existing?.totalBytes ?: 0, installing = true))
                    if (installDownloadedArchive(id, settings, keys, checkNotNull(destination), automatic, distanceFromCheckpoint, checkpointHref, canInstall, sinceBook)) return true
                    return false
                }
                if (existing != null && existing.state !in TERMINAL_TRANSFER_STATES) {
                    transferId = existing.transferId
                    destination = inbox / intent.destinationName
                    onProgress(PreparedChapterCloudProgress(id, intent.relativePath, existing.bytesTransferred, existing.totalBytes))
                    if (!awaitDownload(transferId, id, intent.relativePath, existing.totalBytes, onProgress)) {
                        cancelTransfer(transferId)
                        return false
                    }
                    onProgress(PreparedChapterCloudProgress(id, intent.relativePath, existing.totalBytes, existing.totalBytes, installing = true))
                    return installDownloadedArchive(id, settings, keys, checkNotNull(destination), automatic, distanceFromCheckpoint, checkpointHref, canInstall, sinceBook)
                }
                if (existing?.state == STATE_COMPLETED) return false
                destination?.deleteQuietly()
                clearIntent(intent.relativePath)
                destination = null
                relativePath = null
            }

            if (automatic && onMeteredNetwork()) return false
            val file = exactCloudFileForPreparation(id, settings) ?: return false
            if (freeBytes() < file.sizeBytes * PREPARED_DOWNLOAD_HEADROOM) return false

            destination = destinationFor(id.bookId, file.relativePath)
            relativePath = file.relativePath
            persistIntent(id, settings, file.relativePath, destination.name)
            transferId = transfers.enqueueAuxiliaryDownload(
                serverId = serverId,
                libraryBookId = id.bookId,
                mediaType = PREPARED_AUDIO_MEDIA_TYPE,
                relativePath = file.relativePath,
                destinationPath = destination.toString(),
            )
            onProgress(PreparedChapterCloudProgress(id, file.relativePath, 0, file.sizeBytes))
            if (!awaitDownload(transferId, id, file.relativePath, file.sizeBytes, onProgress)) {
                cancelTransfer(transferId)
                return false
            }

            onProgress(PreparedChapterCloudProgress(id, file.relativePath, file.sizeBytes, file.sizeBytes, installing = true))
            return installDownloadedArchive(id, settings, keys, checkNotNull(destination), automatic, distanceFromCheckpoint, checkpointHref, canInstall, sinceBook)
        } catch (cancelled: CancellationException) {
            transferId?.let { transfer -> cancelTransfer(transfer) }
            throw cancelled
        } catch (_: Exception) {
            return false
        } finally {
            destination?.deleteQuietly()
            relativePath?.let(::clearIntent)
            onProgress(null)
            onTransferChanged()
        }
    }

    private suspend fun installDownloadedArchive(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        downloaded: Path,
        automatic: Boolean,
        distanceFromCheckpoint: Int,
        checkpointHref: String,
        canInstall: suspend () -> Boolean,
        sinceBook: Long,
    ): Boolean {
        if (!canInstall()) return false
        @OptIn(ExperimentalUuidApi::class)
        val staging = inbox / "install-${Uuid.random()}"
        try {
            val unpacked = archive.unpack(downloaded, id, staging)
            if (unpacked !is PreparedArchiveResult.Installed || unpacked.manifest.sentences.map { it.key } != keys) {
                return false
            }
            return installing.withLock {
                if (!canInstall()) return@withLock false
                writes.replace(id, sinceBook) {
                    store.installVerified(
                        id = id,
                        settings = settings,
                        keys = keys,
                        manifest = unpacked.manifest,
                        stagedFolder = staging,
                        automatic = automatic,
                        distanceFromCheckpoint = distanceFromCheckpoint,
                        whileCharging = automatic,
                        currentlyPlaying = currentlyPlaying(),
                        checkpointHref = checkpointHref,
                    )
                    store.enforceLimit(id, currentlyPlaying = currentlyPlaying())
                }
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun cancelTransfer(transferId: String) {
        withContext(NonCancellable) { runCatching { transfers.cancelTransfer(transferId) } }
    }

    suspend fun stateOf(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
    ): PreparedChapterDownloadState = preparedChapterDownloadState(gather(id, settings, voiceCandidates))

    /**
     * Fetches the chapter if there is something to fetch and this device can.
     * Returns the state either way, so the row never has to guess.
     */
    suspend fun download(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
    ): PreparedChapterDownloadState {
        val sinceBook = writes.bookGeneration(id.bookId)
        val inputs = gather(id, settings, voiceCandidates)
        if (!shouldStartPreparedChapterDownload(inputs)) return preparedChapterDownloadState(inputs)
        val file = chosen(id, settings, voiceCandidates) ?: return PreparedChapterDownloadState.NotInCloud

        val destination = destinationFor(id.bookId, file.relativePath)
        inbox.mkdirs()
        return try {
            rejected -= id.bookId to file.relativePath
            transfers.enqueueAuxiliaryDownload(
                serverId = serverId,
                libraryBookId = id.bookId,
                mediaType = PREPARED_AUDIO_MEDIA_TYPE,
                relativePath = file.relativePath,
                destinationPath = destination.toString(),
            )
            watchAndInstall(id, file.relativePath, destination, sinceBook)
            PreparedChapterDownloadState.Downloading
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // The engine refuses before it writes a row: the file is not
            // available any more, or it is empty. Nothing was queued.
            destination.deleteQuietly()
            PreparedChapterDownloadState.FailedGoneFromCloud
        }
    }

    /**
     * Installs a fetched archive. Public for the sake of the app-start sweep
     * below and of a test; the normal path is [watchAndInstall].
     */
    suspend fun install(
        id: PreparedChapterId,
        relativePath: String,
        downloaded: Path,
        sinceBook: Long? = null,
    ): PreparedChapterDownloadState = installing.withLock {
        var result: PreparedArchiveResult? = null
        val written = writes.replace(id, sinceBook) {
            result = archive.unpack(downloaded, id, store.chapterDirectory(id))
            downloaded.deleteQuietly()
        }
        if (!written) {
            // RA-42 round 3: the book's audio was deleted while this downloaded.
            downloaded.deleteQuietly()
            return@withLock PreparedChapterDownloadState.AvailableInCloud
        }
        when (val installed = result) {
            is PreparedArchiveResult.Installed -> {
                store.markInstalledFromCloud(id)
                rejected -= id.bookId to relativePath
                PreparedChapterDownloadState.Installed
            }

            else -> {
                // Nothing was installed and nothing already installed was
                // disturbed; the archive's own tests pin that.
                rejected += id.bookId to relativePath
                PreparedChapterDownloadState.FailedArchiveRejected
            }
        }
    }

    /** Keeps only the archive named by a valid durable intent; installation verifies it again. */
    suspend fun discardUninstalledDownloads() = automaticPreparation.withLock {
        val intent = readIntent()
        val keep = intent?.let { (inbox / it.destinationName).canonicalOrMissing() }
        inbox.listFiles()?.filterNot { file ->
            file.canonicalOrMissing() == keep || intent != null && file.canonicalOrMissing() == intentFile.canonicalOrMissing()
        }?.forEach { file -> file.deleteRecursively() }
    }

    // -----------------------------------------------------------------------

    private suspend fun gather(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
    ): PreparedChapterDownloadInputs {
        val local = store.state(id, settings)
        val installedLocally = local is PreparedChapterState.Ready ||
            (local is PreparedChapterState.OtherSettings && local.complete)
        if (installedLocally) return PreparedChapterDownloadInputs(installedLocally = true)
        if (!cloudPossibleFor(id) || account.snapshot() == null) {
            return PreparedChapterDownloadInputs()
        }
        val file = chosen(id, settings, voiceCandidates) ?: return PreparedChapterDownloadInputs()
        val ours = transfers.transfersFor(serverId, id.bookId).lastOrNull { transfer ->
            transfer.direction == DIRECTION_DOWNLOAD && transfer.relativePath == file.relativePath
        }
        return PreparedChapterDownloadInputs(
            cloudAudio = PreparedChapterCloudAudio(
                sizeBytes = file.sizeBytes,
                forCurrentSettings = file.relativePath == archive.relativePath(id.chapterHref, settings),
            ),
            installedLocally = false,
            transfer = ours?.let { transfer ->
                PreparedChapterTransfer(
                    state = transfer.state,
                    willRetry = transfer.willRetry,
                    lastError = transfer.lastError,
                )
            },
            freeBytesOnDevice = freeBytes(),
            archiveRejected = (id.bookId to file.relativePath) in rejected,
        )
    }

    private suspend fun awaitDownload(
        transferId: String,
        id: PreparedChapterId,
        relativePath: String,
        sizeBytes: Long,
        onProgress: (PreparedChapterCloudProgress?) -> Unit,
    ): Boolean {
        var received = 0L
        val updates = transfers.observeForBook(serverId, id.bookId)
            .mapNotNull { rows -> rows.firstOrNull { row -> row.transferId == transferId && row.relativePath == relativePath } }
        while (true) {
            val transfer = withTimeoutOrNull(CLOUD_DOWNLOAD_STALL_TIMEOUT_MS) {
                updates.first { row ->
                    row.bytesTransferred > received || row.state in TERMINAL_TRANSFER_STATES
                }
            } ?: return false
            if (transfer.bytesTransferred > received) {
                received = transfer.bytesTransferred
                onProgress(PreparedChapterCloudProgress(id, relativePath, received.coerceAtMost(sizeBytes), sizeBytes))
            }
            if (transfer.state == STATE_COMPLETED) return true
            if (transfer.state in TERMINAL_TRANSFER_STATES) return false
        }
    }

    private fun persistIntent(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        relativePath: String,
        destinationName: String,
    ) {
        readIntent()?.takeIf { old -> old.relativePath != relativePath }
            ?.let { old -> (inbox / old.destinationName).deleteQuietly() }
        val temp = createTempFile("install-intent-", ".part", inbox)
        try {
            temp.writeText(intentJson.encodeToString(PreparedChapterInstallIntent(id, settings, relativePath, destinationName)))
            systemFileSystem.atomicMove(temp, intentFile)
        } finally {
            temp.deleteQuietly()
        }
    }

    private fun readIntent(): PreparedChapterInstallIntent? = runCatching {
        require(intentFile.isFile() && !intentFile.isSymlink())
        intentJson.decodeFromString<PreparedChapterInstallIntent>(intentFile.readText())
            .also { intent -> require(intent.destinationName == destinationFor(intent.id.bookId, intent.relativePath).name) }
    }.getOrNull()

    private fun clearIntent(relativePath: String) {
        if (readIntent()?.relativePath == relativePath) intentFile.deleteQuietly()
    }

    // The book is in the name: two books can hold a chapter at the same path. An inbox file
    // left by the old path-only name fails readIntent, so the start sweep deletes it.
    private fun destinationFor(bookId: String, relativePath: String): Path =
        inbox / "${bookId}_$relativePath".replace('/', '_')

    /**
     * The chapter's audio in the cloud. When the cloud holds more than one
     * version of the same chapter, the one made for the settings now selected
     * wins, because that is the one that will play instantly.
     */
    private suspend fun chosen(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
    ): CloudBookFileRecord? {
        if (!cloudPossibleFor(id)) return null
        val prefix = archive.chapterPathPrefix(id.chapterHref)
        val exact = archive.relativePath(id.chapterHref, settings)
        val candidates = transfers.cloudFilesFor(id.bookId).filter { file ->
            file.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true) &&
                file.status == STATUS_AVAILABLE &&
                file.relativePath.startsWith(prefix) &&
                file.sizeBytes > 0
        }
        // Other settings count only at a path this app version would write for a known voice, so
        // old-version copies (their key lacks "|v3") are never offered, fetched or preferred (RA-18).
        val known = voiceCandidates.map { (candidate, _) -> archive.relativePath(id.chapterHref, candidate) }.toSet()
        return candidates.firstOrNull { file -> file.relativePath == exact }
            ?: candidates.filter { file -> file.relativePath in known }.minByOrNull { file -> file.relativePath }
    }

    private fun cloudPossibleFor(id: PreparedChapterId): Boolean =
        id.serverId == LOCAL_SERVER_ID && id.bookId.isNotEmpty()

    /**
     * Follows this download to its end and installs what arrived. Every move of the engine
     * is a word to the row: without it the row kept saying "Downloading from Parrot Cloud"
     * after the archive had been verified, unpacked and installed, and only an app restart
     * corrected it.
     */
    private fun watchAndInstall(id: PreparedChapterId, relativePath: String, destination: Path, sinceBook: Long) {
        scope.launch {
            try {
                var lastSeen: Pair<String, String?>? = null
                val terminal = transfers.observeForBook(serverId, id.bookId)
                    .mapNotNull { rows ->
                        rows.firstOrNull { transfer ->
                            transfer.direction == DIRECTION_DOWNLOAD &&
                                transfer.relativePath == relativePath
                        }
                    }
                    .transformWhile { transfer ->
                        val seen = transfer.state to transfer.lastError
                        val isTerminal = transfer.state in TERMINAL_STATES
                        // The end is not said here: what the row has to show then depends
                        // on the install below, so the one word for it comes afterwards.
                        if (seen != lastSeen && !isTerminal) {
                            lastSeen = seen
                            onTransferChanged()
                        }
                        if (isTerminal) emit(transfer)
                        !isTerminal
                    }
                    .first()
                if (terminal.state == STATE_COMPLETED) install(id, relativePath, destination, sinceBook)
                else destination.deleteQuietly()
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                destination.deleteQuietly()
            } finally {
                // Installed, refused or never arrived: either way the row is now wrong
                // until it reads again.
                onTransferChanged()
            }
        }
    }

    private companion object {
        const val CLOUD_LIST_REFRESH_TIMEOUT_MS = 5_000L
        const val CLOUD_DOWNLOAD_STALL_TIMEOUT_MS = 30_000L
        const val INSTALL_INTENT_FILE = "install-intent.json"
        const val DIRECTION_DOWNLOAD = "download"
        const val STATUS_AVAILABLE = "available"
        const val STATE_COMPLETED = "completed"
        val TERMINAL_STATES = setOf(STATE_COMPLETED, "failed", "cancelled")
        val TERMINAL_TRANSFER_STATES = setOf(STATE_COMPLETED, "failed", "cancelled")
    }
}

@Serializable
private data class PreparedChapterInstallIntent(
    val id: PreparedChapterId,
    val settings: PreparedVoiceSettings,
    val relativePath: String,
    val destinationName: String,
)
