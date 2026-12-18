package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ReaderAnalyticsEvent
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.CloudRoom
import com.retro99.books.domain.PREPARED_AUDIO_BACKUP_OFF
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.books.domain.PreparedAudioBackupSwitch
import com.retro99.reader.ui.reader.PreparedChapterBackupInputs
import com.retro99.reader.ui.reader.PreparedChapterBackupState
import com.retro99.reader.ui.reader.PreparedChapterTransfer
import com.retro99.reader.ui.reader.preparedChapterBackupState
import com.retro99.reader.ui.reader.shouldQueuePreparedChapterUpload
import com.retro99.reader.ui.reader.shouldRetryForRoom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import okio.Path

/**
 * What finally hands a prepared chapter to the transfer engine.
 *
 * It owns no uploading of its own: it gathers the facts, asks the pure
 * [preparedChapterBackupState] decision, and only when that says `Queued` does
 * it pack the chapter (Step 2) and call the engine's auxiliary upload. Every
 * other state is reported back to the caller and nothing happens, which is what
 * makes "storage full" one message rather than a retry loop.
 */
internal class PreparedChapterBackupQueue(
    private val store: TtsPreparedStore,
    private val archive: TtsPreparedChapterArchive,
    /** Where a packed archive waits for the engine. App-owned, not the cache. */
    private val outbox: Path,
    private val transfers: BookFileTransferManager,
    private val account: PreparedBackupAccount,
    private val network: PreparedBackupNetwork,
    private val scope: CoroutineScope,
    private val analytics: Analytics? = null,
    /**
     * Called whenever this chapter's upload changes, the last time being when it
     * reaches its end. Nothing else tells the row the transfer engine has moved,
     * so without this the row keeps whatever it last read.
     */
    private val onTransferChanged: () -> Unit = {},
    private val serverId: String = PARROT_CLOUD_SERVER_ID,
    /**
     * Called once when a chapter's backup has ended: its upload settled (uploaded, failed
     * or cancelled), or it was not uploaded at all. The chapter's claim is given back here.
     */
    private val onBackupEnded: (libraryBookId: String, relativePath: String) -> Unit = { _, _ -> },
    private val nowMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    /** Parrot Cloud's per-book switch; the user starting a preparation by hand turns the book's backup on again ([liftHold]). */
    private val backupSwitch: PreparedAudioBackupSwitch? = null,
) {

    /** What the row should say about this chapter's backup, and why. */
    suspend fun stateOf(id: PreparedChapterId, settings: PreparedVoiceSettings): PreparedChapterBackupState =
        preparedChapterBackupState(gather(id, settings).inputs)

    /** Whether this phone could back the chapter up once it is prepared; claims need it. */
    suspend fun canBackUp(id: PreparedChapterId, settings: PreparedVoiceSettings): Boolean =
        shouldQueuePreparedChapterUpload(gather(id, settings).inputs.copy(chapterComplete = true))

    /**
     * Backs the chapter up if every condition is met, and returns the state
     * either way. Safe to call again: the same chapter with the same settings
     * is the same file, and the engine refuses to upload it twice.
     */
    suspend fun backUp(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        room: CloudRoom? = null,
        lifted: Boolean = false,
    ): PreparedChapterBackupState {
        val state = queueBackUp(id, settings, room, lifted)
        // Queued ends when its upload settles (watchOutcome); every other answer is an end now.
        if (state != PreparedChapterBackupState.Queued) {
            onBackupEnded(id.bookId, archive.relativePath(id.chapterHref, settings))
        }
        return state
    }

    private suspend fun queueBackUp(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        room: CloudRoom?,
        lifted: Boolean,
    ): PreparedChapterBackupState {
        val gathered = gather(id, settings).let { gathered ->
            // Lifted: a finished upload whose file the user deleted from the cloud says nothing now.
            // Only a finished one: a failed or cancelled upload keeps its normal retry rules.
            if (lifted && !gathered.inputs.alreadyBackedUp && gathered.inputs.transfer?.state == STATE_COMPLETED) {
                Gathered(gathered.inputs.copy(transfer = null), gathered.relativePath, gathered.attestation)
            } else {
                gathered
            }
        }
        val state = preparedChapterBackupState(gathered.inputs)
        if (!shouldQueuePreparedChapterUpload(gathered.inputs, room)) return ended(state)
        val attestation = gathered.attestation ?: return ended(PreparedChapterBackupState.ConsentMissing)

        val destination = outboxFile(id.bookId, gathered.relativePath)
        return when (val packed = archive.pack(store.chapterDirectory(id), destination)) {
            is PreparedArchiveResult.Packed -> {
                try {
                    transfers.enqueueAuxiliaryUpload(
                        serverId = serverId,
                        libraryBookId = id.bookId,
                        mediaType = PREPARED_AUDIO_MEDIA_TYPE,
                        relativePath = packed.relativePath,
                        sourcePath = packed.file.toString(),
                        sizeBytes = packed.sizeBytes,
                        rightsAttestation = attestation,
                    )
                    watchOutcome(id.bookId, packed.relativePath, packed.sizeBytes, packed.file)
                    PreparedChapterBackupState.Queued
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    // The engine refuses before it writes a row: an unsynced
                    // book, a size that no longer matches, uploads switched
                    // off for this server. Nothing was queued, so nothing will
                    // retry, and the row says so once.
                    destination.deleteQuietly()
                    log("refused", packed.sizeBytes)
                    ended(PreparedChapterBackupState.Failed)
                }
            }

            is PreparedArchiveResult.Rejected -> {
                log("pack_rejected", 0)
                if (packed.reason == PreparedArchiveRejection.CHAPTER_INCOMPLETE) {
                    PreparedChapterBackupState.NotApplicable
                } else {
                    ended(PreparedChapterBackupState.Failed)
                }
            }

            is PreparedArchiveResult.Installed -> ended(PreparedChapterBackupState.Failed)
        }
    }

    /**
     * Every chapter prepared earlier, in the order it was prepared. Run at app
     * start: a chapter prepared while the device was on mobile data, or before
     * the account was linked, gets its chance here and nowhere else.
     */
    suspend fun backUpEverythingPrepared() = sweeping.withLock {
        val chapters = store.completeChapters()
        if (chapters.isEmpty()) {
            discardOrphanArchives(emptySet())
            return@withLock
        }
        migratePathOnlyArchives(chapters)
        val queued = mutableSetOf<String>()
        for (chapter in chapters) {
            val relativePath = archive.relativePath(chapter.id.chapterHref, chapter.settings)
            queued += outboxFile(chapter.id.bookId, relativePath).name
            queued += sidecar(chapter.id.bookId, relativePath).name
            try {
                val retry = verifyRetry(chapter, relativePath)
                if (retry.heldBack) continue
                val state = backUp(chapter.id, chapter.settings)
                // Counted only when an upload was really queued, not on a refused or no-op try.
                if (retry.record != null && state == PreparedChapterBackupState.Queued) {
                    systemFileSystem.write(sidecar(chapter.id.bookId, relativePath)) { writeUtf8(retry.record) }
                }
                // Builds before 2026-10-25 named the outbox file by the settings hash alone; an upload
                // they queued still reads that file, and the engine keeps its source path.
                val legacy = relativePath.substringAfterLast('/')
                if ((outbox / legacy).exists() && gather(chapter.id, chapter.settings).inputs.transfer?.state in ACTIVE_UPLOAD_STATES) {
                    queued += legacy
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // One unbackable chapter must not stop the rest of the sweep.
            }
        }
        discardOrphanArchives(queued)
    }

    /**
     * News of room in Parrot Cloud: every chapter refused for a full allowance that
     * now has room is asked again. Only those; the rest wait for the app-start sweep.
     */
    suspend fun retryForRoom(room: CloudRoom) = sweeping.withLock {
        for (chapter in store.completeChapters()) {
            try {
                if (shouldRetryForRoom(gather(chapter.id, chapter.settings).inputs, room)) {
                    backUp(chapter.id, chapter.settings, room)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // One unbackable chapter must not stop the rest.
            }
        }
    }

    /**
     * The user deleted this book's prepared audio from Parrot Cloud. Every chapter of it
     * prepared so far is held, so neither the sweep nor a room retry sends it again; its
     * uploads still waiting or running are cancelled and their archives dropped. A chapter
     * prepared afterwards is not held here; the server refuses its upload, and that holds it.
     */
    suspend fun holdBook(libraryBookId: String): Unit = sweeping.withLock {
        val chapters = store.completeChapters().filter { it.id.bookId == libraryBookId && backupPossibleFor(it.id) }
        // Signed out there is no account to hold it for, and nothing of it is being backed up.
        val cloudUserId = account.snapshot()?.cloudUserId?.takeIf { it.isNotEmpty() }
        if (cloudUserId != null) {
            for (chapter in chapters) {
                markHeld(cloudUserId, chapter.id.bookId, archive.relativePath(chapter.id.chapterHref, chapter.settings))
            }
        }
        // Joins a running upload, so nothing of it lands after the caller deletes the cloud rows.
        transfers.transfersFor(serverId, libraryBookId)
            .filter { transfer ->
                transfer.libraryBookId == libraryBookId &&
                    transfer.direction == DIRECTION_UPLOAD &&
                    transfer.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true) &&
                    transfer.state !in TERMINAL_STATES
            }
            .forEach { transfers.cancelTransfer(it.transferId) }
        for (chapter in chapters) {
            val relativePath = archive.relativePath(chapter.id.chapterHref, chapter.settings)
            outboxFile(libraryBookId, relativePath).deleteQuietly()
            sidecar(libraryBookId, relativePath).deleteQuietly()
        }
    }

    /**
     * The user started a preparation of this book by hand: Parrot Cloud's flag is cleared first
     * (every tap: another device may hold the book while this one has nothing of it). Only when
     * it was on, or this account left marks on the book here, are the marks dropped and the
     * chapters that were held or refused for the flag backed up again from their files, and, when
     * it was on, finished ones whose cloud file is gone (deleted from another device); every
     * other chapter keeps its normal rules. Asked once, at the tap: a clear that fails (offline)
     * is not retried, and the book stays held. Other devices keep their marks until a
     * preparation starts there.
     */
    suspend fun liftHold(libraryBookId: String) {
        val switch = backupSwitch ?: return
        val cloudUserId = account.snapshot()?.cloudUserId?.takeIf { it.isNotEmpty() } ?: return
        val wasOff = try {
            switch.setBackupOff(libraryBookId, off = false)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            return
        }
        sweeping.withLock {
            val marks = outbox.listFiles()
                ?.filter { it.name.startsWith("${libraryBookId}_") && it.name.endsWith(".$cloudUserId$HELD_SUFFIX") }
                .orEmpty()
            if (!wasOff && marks.isEmpty()) return@withLock
            val lifted = store.completeChapters().filter { chapter ->
                if (chapter.id.bookId != libraryBookId || !backupPossibleFor(chapter.id)) return@filter false
                val relativePath = archive.relativePath(chapter.id.chapterHref, chapter.settings)
                val last = lastUpload(libraryBookId, relativePath)
                held(cloudUserId, libraryBookId, relativePath).exists() ||
                    last?.lastError == PREPARED_AUDIO_BACKUP_OFF ||
                    // Another device deleted the audio: a finished upload here may be gone from the
                    // cloud. backUp(lifted) sends it only if the refreshed list no longer has it.
                    (wasOff && last?.state == STATE_COMPLETED)
            }
            marks.forEach { it.deleteQuietly() }
            if (lifted.isEmpty()) return@withLock
            // A delete moments ago is not in this device's mirror until it syncs; without this the
            // deleted chapters still read as backed up and are skipped.
            try {
                transfers.refreshCloudFilesFor(libraryBookId)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // Best effort: offline, the stale mirror only skips chapters until the next sync.
            }
            for (chapter in lifted) {
                try {
                    backUp(chapter.id, chapter.settings, lifted = true)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    // One unbackable chapter must not stop the rest.
                }
            }
        }
    }

    /**
     * Deleting the chapter from the row: the pending upload is cancelled and
     * the cloud file goes with it, because the confirmation says it will.
     */
    suspend fun remove(id: PreparedChapterId, settings: PreparedVoiceSettings) {
        val relativePath = archive.relativePath(id.chapterHref, settings)
        outboxFile(id.bookId, relativePath).deleteQuietly()
        sidecar(id.bookId, relativePath).deleteQuietly()
        // Every account's mark: the chapter is gone, so there is nothing left to hold.
        val markPrefix = outboxFile(id.bookId, relativePath).name + "."
        outbox.listFiles()?.filter { it.name.startsWith(markPrefix) && it.name.endsWith(HELD_SUFFIX) }?.forEach { it.deleteQuietly() }
        // With no cloud account there is nothing of this chapter in any cloud,
        // so there is nothing to ask any server for.
        if (!backupPossibleFor(id) || account.snapshot() == null) return
        try {
            transfers.cancelUpload(serverId, id.bookId, PREPARED_AUDIO_MEDIA_TYPE, relativePath)
            transfers.deleteRemoteFile(serverId, id.bookId, PREPARED_AUDIO_MEDIA_TYPE, relativePath)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // The local copy is already gone, which is what the user asked
            // for. The server's own cascade removes the row when its book goes.
        }
    }

    // -----------------------------------------------------------------------

    /** The app-start sweep and a room retry must not pack the same chapter at once. */
    private val sweeping = Mutex()

    private class Gathered(
        val inputs: PreparedChapterBackupInputs,
        val relativePath: String,
        val attestation: com.retro99.books.domain.UploadRightsAttestation?,
    )

    private suspend fun gather(id: PreparedChapterId, settings: PreparedVoiceSettings): Gathered {
        val relativePath = archive.relativePath(id.chapterHref, settings)
        val complete = store.state(id, settings) is PreparedChapterState.Ready
        if (!backupPossibleFor(id)) return Gathered(PreparedChapterBackupInputs(chapterComplete = complete), relativePath, null)
        val snapshot = account.snapshot()
            ?: return Gathered(PreparedChapterBackupInputs(chapterComplete = complete), relativePath, null)
        // No account id yet: nothing to hold a refusal for, so nothing is backed up until there is one.
        // Held under this account (its book's audio deleted from Parrot Cloud, or refused by the
        // server): as good as unbackable until the user starts a preparation of the book ([liftHold]).
        if (snapshot.cloudUserId.isEmpty() || held(snapshot.cloudUserId, id.bookId, relativePath).exists()) {
            return Gathered(PreparedChapterBackupInputs(chapterComplete = complete), relativePath, null)
        }

        val files = transfers.cloudFilesFor(id.bookId)
        val ours = lastUpload(id.bookId, relativePath)
        return Gathered(
            inputs = PreparedChapterBackupInputs(
                signedIn = true,
                uploadsAllowed = transfers.supportsUpload(serverId),
                hasUploadConsent = snapshot.attestation != null,
                autoBackupEnabled = snapshot.autoBackupEnabled,
                onUnmeteredNetwork = network.onUnmeteredNetwork(),
                bookBackedUp = files.any { file ->
                    !file.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true) &&
                        file.status == STATUS_AVAILABLE
                },
                booksWaitingToUpload = transfers.pendingBookUploadCount(serverId),
                chapterComplete = complete,
                alreadyBackedUp = files.any { file ->
                    file.relativePath == relativePath && file.status == STATUS_AVAILABLE
                },
                // With no mark, a refusal is over (the hold was lifted): the old failed row says nothing now.
                transfer = ours?.takeUnless { it.lastError == PREPARED_AUDIO_BACKUP_OFF }?.let { transfer ->
                    PreparedChapterTransfer(
                        state = transfer.state,
                        willRetry = transfer.willRetry,
                        lastError = transfer.lastError,
                        sizeBytes = transfer.totalBytes,
                    )
                },
            ),
            relativePath = relativePath,
            attestation = snapshot.attestation,
        )
    }

    private suspend fun lastUpload(bookId: String, relativePath: String) =
        transfers.transfersFor(serverId, bookId).lastOrNull { transfer ->
            transfer.direction == DIRECTION_UPLOAD &&
                transfer.relativePath == relativePath &&
                transfer.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true)
        }

    /**
     * Only a book of this device's own library has a cloud identity. A chapter
     * prepared from a catalogue book is identified by that server's id, which
     * means nothing to Parrot Cloud, so it is never backed up.
     */
    private fun backupPossibleFor(id: PreparedChapterId): Boolean =
        id.serverId == LOCAL_SERVER_ID && id.bookId.isNotEmpty()

    /**
     * Follows this upload to its end: one analytics event for the outcome, and a word to
     * the row every time the engine moves it. The engine owns the attempts, so waiting for
     * its terminal state is the only way to report the outcome rather than the intention --
     * and the only way the row learns an upload finished, because nothing else re-reads it.
     *
     * The word to the row is not gated on analytics: a build or an account without
     * analytics still has a row to keep right.
     */
    private fun watchOutcome(
        libraryBookId: String,
        relativePath: String,
        sizeBytes: Long,
        archiveFile: Path,
    ) {
        scope.launch {
            try {
                var lastSeen: Pair<String, String?>? = null
                val terminal = transfers.observeForBook(serverId, libraryBookId)
                    .mapNotNull { rows -> rows.firstOrNull { it.relativePath == relativePath } }
                    .transformWhile { transfer ->
                        val seen = transfer.state to transfer.lastError
                        if (seen != lastSeen) {
                            lastSeen = seen
                            // "Waiting to back up" -> "Uploading" -> "Backed up": each
                            // step is news the row cannot get any other way.
                            onTransferChanged()
                        }
                        val isTerminal = transfer.state in TERMINAL_STATES
                        if (isTerminal) emit(transfer)
                        !isTerminal
                    }
                    .first()
                analytics?.logEvent(
                    ReaderAnalyticsEvent.TtsPreparedAudioBackupEnded(
                        outcome = terminal.lastError ?: terminal.state,
                        sizeBytes = sizeBytes,
                    ),
                )
                // The archive existed only to be uploaded.
                if (terminal.state == STATE_COMPLETED) {
                    archiveFile.deleteQuietly()
                    sidecar(libraryBookId, relativePath).deleteQuietly()
                }
                // The server holds this book's audio off: never ask again until the user starts a
                // preparation of it. With no account id to hold it for, the archive waits as it is.
                if (terminal.state == STATE_FAILED && terminal.lastError == PREPARED_AUDIO_BACKUP_OFF) {
                    account.snapshot()?.cloudUserId?.takeIf { it.isNotEmpty() }?.let {
                        markHeld(it, libraryBookId, relativePath)
                        archiveFile.deleteQuietly()
                        sidecar(libraryBookId, relativePath).deleteQuietly()
                    }
                }
                onBackupEnded(libraryBookId, relativePath)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // No event rather than a wrong one.
            }
        }
    }

    /**
     * An end the row has to be told about, because nothing else will. Only an end: the
     * states that mean "later" or "nothing to do" are not news, and the app-start sweep
     * runs over every prepared chapter.
     */
    private fun ended(state: PreparedChapterBackupState): PreparedChapterBackupState {
        if (state in END_STATES) onTransferChanged()
        return state
    }

    private fun log(outcome: String, sizeBytes: Long) {
        analytics?.logEvent(
            ReaderAnalyticsEvent.TtsPreparedAudioBackupEnded(outcome = outcome, sizeBytes = sizeBytes),
        )
    }

    /**
     * One file per chapter and settings. The last path segment alone is the settings hash,
     * shared by every chapter made with the same voice, so chapters packed together
     * overwrote each other and failed `verify_failed` (2026-10-24); the path alone is shared by
     * two books with the same chapter href and voice (2026-11-03), so the book comes first.
     */
    private fun outboxFile(libraryBookId: String, relativePath: String): Path =
        outbox / "${libraryBookId}_$relativePath".replace('/', '_')

    /**
     * Builds before 2026-11-03 named an archive and its `.verify` by the chapter path alone. One
     * book's takes the new name; one two books share is dropped, as its bytes may be either
     * book's, and the sweep packs each book's chapter again from its own prepared files. Uploads
     * still reading the old file are stopped first. Only outbox files are touched. `.held` marks
     * were named by book already and keep their name.
     */
    private suspend fun migratePathOnlyArchives(chapters: List<PreparedChapterSummary>) {
        val books = chapters.filter { backupPossibleFor(it.id) }
            .groupBy({ archive.relativePath(it.id.chapterHref, it.settings) }, { it.id.bookId })
        for ((relativePath, sharing) in books) {
            val old = outbox / relativePath.replace('/', '_')
            val oldCount = outbox / (old.name + ".verify")
            if (!old.exists() && !oldCount.exists()) continue
            val owners = sharing.distinct()
            if (old.exists()) {
                for (book in owners) {
                    transfers.transfersFor(serverId, book)
                        .filter { transfer ->
                            transfer.libraryBookId == book &&
                                transfer.direction == DIRECTION_UPLOAD &&
                                transfer.relativePath == relativePath &&
                                transfer.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true) &&
                                transfer.state !in TERMINAL_STATES
                        }
                        .forEach { transfers.cancelTransfer(it.transferId) }
                }
            }
            val only = owners.singleOrNull()
            if (only == null) {
                old.deleteQuietly()
                oldCount.deleteQuietly()
            } else {
                if (old.exists()) systemFileSystem.atomicMove(old, outboxFile(only, relativePath))
                if (oldCount.exists()) systemFileSystem.atomicMove(oldCount, sidecar(only, relativePath))
            }
        }
    }

    /**
     * A chapter whose upload failed `verify_failed` is packed and sent whole again, so the sweep
     * limits it: [VERIFY_RETRY_DELAYS_MS] apart, then no more until the chapter's files change
     * (it is prepared again) or it is deleted. The count lives in a small file beside the
     * archive, `count:lastAttemptMs:chapterStamp`, because the engine drops a failed row
     * when a new upload replaces it. Says whether this sweep must leave the chapter alone, and
     * the attempt to record if it goes ahead.
     */
    private suspend fun verifyRetry(chapter: PreparedChapterSummary, relativePath: String): VerifyRetry {
        val transfer = gather(chapter.id, chapter.settings).inputs.transfer
        val file = sidecar(chapter.id.bookId, relativePath)
        if (transfer?.state != "failed" || transfer.lastError != "verify_failed") {
            // An in-flight retry (pending, uploading) keeps its count; only a finished upload clears it.
            if (transfer?.state == STATE_COMPLETED) file.deleteQuietly()
            return VerifyRetry(heldBack = false, record = null)
        }
        val stamp = systemFileSystem.metadataOrNull(chapter.folder / "manifest.json")?.lastModifiedAtMillis ?: 0L
        val parts = runCatching { systemFileSystem.read(file) { readUtf8() }.split(':').map { it.toLong() } }
            .getOrNull()?.takeIf { it.size == 3 && it[2] == stamp && it[0] in 1..Int.MAX_VALUE }
        val count = parts?.get(0)?.toInt() ?: 0
        val now = nowMs()
        if (count > VERIFY_RETRY_DELAYS_MS.size) return VerifyRetry(heldBack = true, record = null)
        // A clock moved back (now before the last try) counts the wait as over.
        if (parts != null && now >= parts[1] && now - parts[1] < VERIFY_RETRY_DELAYS_MS[count - 1]) {
            return VerifyRetry(heldBack = true, record = null)
        }
        return VerifyRetry(heldBack = false, record = "${count + 1}:$now:$stamp")
    }

    /** [record] is the sidecar text to write once the retry is really queued; null when this is no verify retry. */
    private class VerifyRetry(val heldBack: Boolean, val record: String?)

    private fun sidecar(libraryBookId: String, relativePath: String): Path =
        outbox / (outboxFile(libraryBookId, relativePath).name + ".verify")

    /**
     * The mark [holdBook] or a server refusal leaves beside the archive, one per account, so a
     * hold under one account never blocks another. The sweep keeps every account's mark while
     * the chapter exists, and deletes the unkeyed marks of builds before 2026-11-04. The server's
     * flag is the authority; the mark only saves asking it.
     */
    private fun held(cloudUserId: String, libraryBookId: String, relativePath: String): Path =
        outbox / (outboxFile(libraryBookId, relativePath).name + ".$cloudUserId$HELD_SUFFIX")

    private fun markHeld(cloudUserId: String, libraryBookId: String, relativePath: String) {
        systemFileSystem.write(held(cloudUserId, libraryBookId, relativePath)) { writeUtf8("") }
    }

    /** An archive whose chapter is gone has nothing left to be uploaded for; an account's mark lives as long as its chapter. */
    private fun discardOrphanArchives(keep: Set<String>) {
        outbox.listFiles()?.forEach { file ->
            val markOf = file.name.takeIf { it.endsWith(HELD_SUFFIX) }?.removeSuffix(HELD_SUFFIX)?.substringBeforeLast('.')
            if (file.name !in keep && markOf !in keep) file.deleteQuietly()
        }
    }

    private companion object {
        /** Waits before the first, second and third repeat of a failed verification; then it stops (three repeats in all). */
        val VERIFY_RETRY_DELAYS_MS = listOf(1L, 6L).map { it * 3_600_000 }
        const val DIRECTION_UPLOAD = "upload"
        const val STATUS_AVAILABLE = "available"
        const val STATE_COMPLETED = "completed"
        const val STATE_FAILED = "failed"
        const val HELD_SUFFIX = ".held"
        val TERMINAL_STATES = setOf(STATE_COMPLETED, STATE_FAILED, "cancelled")
        val END_STATES = setOf(
            PreparedChapterBackupState.NotAllowed,
            PreparedChapterBackupState.ConsentMissing,
            PreparedChapterBackupState.StorageFull,
            PreparedChapterBackupState.Failed,
        )
    }
}

private val ACTIVE_UPLOAD_STATES = setOf("pending", "transferring", "verifying", "finalizing")
