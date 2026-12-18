package com.retro99.server.dropbox

import kotlin.random.Random
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.base.server.ServerType
import com.retro99.database.api.dropbox.DropboxFileEntity
import com.retro99.database.api.dropbox.DropboxFileState
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.server.api.ServerBook
import co.touchlab.kermit.Logger
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

sealed interface DropboxSyncResult {
    data object Synced : DropboxSyncResult
    data object Fresh : DropboxSyncResult
    data object NeedsReconnect : DropboxSyncResult
    data object NoFolder : DropboxSyncResult
    data object FolderMissing : DropboxSyncResult
    /** The folder was changed (or the source removed) while this scan ran, so it wrote nothing; the next sync lists again. */
    data object Superseded : DropboxSyncResult
    class Failed(val error: DropboxException) : DropboxSyncResult {
        override fun toString() = "Failed"
    }
}

/**
 * One Dropbox server's shelf: scans the chosen folder, follows it by cursor and keeps the books in
 * the shared server-book cache. A file is a server book, never a library row. Nothing here writes
 * to Dropbox, and no error carries a file name or id.
 */
/** A folder the picker offers; [path] is what [DropboxLibrary.changeFolder] takes. Both are the owner's, so [toString] hides them. */
class DropboxFolder(val name: String, val path: String) {
    override fun toString() = "DropboxFolder"
}

class DropboxLibrary(
    val serverId: String,
    private val accountId: String,
    private val api: DropboxApi,
    private val files: DropboxFilesDatabase,
    private val cache: DropboxBookCache,
    private val states: DropboxStateStore,
    private val device: DropboxDevice = NoDropboxDevice,
    /** Reads one EPUB through Range requests: the file id and its size. Tests put their own here. */
    coverProbe: (suspend (String, Long) -> DropboxProbeResult)? = null,
    network: DropboxNetwork = DropboxNetwork { false },
    private val nowMs: () -> Long,
) {
    private val mutex = Mutex()

    private val covers = DropboxCovers(
        serverId, files, cache, states, device, network, nowMs,
        probe = coverProbe ?: { path, size ->
            val epub = DropboxEpubProbe(size) { first, last -> api.readRange(path, first, last) }
            val started = nowMs()
            try {
                epub.read()
            } finally {
                Logger.withTag("DropboxCovers").i { "book read: requests=${epub.requests}, bytes=${epub.bytes}, ms=${nowMs() - started}" }
            }
        },
        commit = { block -> mutex.withLock { block() } },
    )
    private val coversRunning = Mutex()
    private var coversJob: Deferred<DropboxCoversRun>? = null

    /**
     * Reads title, author and cover of EPUB books that have only their file name, through Range requests (see
     * [DropboxCovers]). Does not take the sync lock while it reads, so the shelf, a download and Disconnect never
     * wait for it. One pass at a time. Cancellation is passed on.
     */
    suspend fun enrichCovers(): DropboxCoversRun {
        if (!coversRunning.tryLock()) return DropboxCoversRun(DropboxCoversRun.Outcome.Busy)
        try {
            return coroutineScope {
                val job = async { covers.run() }
                coversJob = job
                try {
                    job.await()
                } finally {
                    coversJob = null
                }
            }
        } finally {
            coversRunning.unlock()
        }
    }

    /** Ends a running cover pass and waits until it has stopped: Disconnect calls this before it clears anything. */
    suspend fun stopCovers() {
        coversJob?.cancelAndJoin()
    }

    /** Ticks whenever the shelf's cache is written, by a scan or a download. */
    val changes get() = cache.changes

    // Books whose file was already looked at in this process: a file with nothing to read is not read again.
    // A read that failed (null) is tried again, up to MAX_READS times. Guarded by triedLock.
    private val metadataTried = mutableSetOf<String>()
    private val metadataFailures = mutableMapOf<String, Int>()
    private val triedLock = Mutex()

    /**
     * The shelf. A book that left Dropbox stays while its download is on this device; a downloaded book
     * with nothing but its file name gets title, author and cover read from the file, once.
     */
    suspend fun books(): List<ServerBook> = try {
        // A running sync tidies by itself, and a tidy beside it could write back an older row.
        if (mutex.tryLock()) {
            try {
                tidy(cache.all(serverId), files.getAll(serverId).associateBy { it.bookUuid })
            } finally {
                mutex.unlock()
            }
        }
        val all = cache.all(serverId)
        val rows = files.getAll(serverId).associateBy { it.bookUuid }
        all.filter { book -> rows[book.uuid]?.state != DropboxFileState.Gone || device.copyPath(book.uuid) != null }
            .map { book -> readMetadata(book, rows[book.uuid], refresh = false) }
            .sortedBy { it.title.lowercase() }
    } catch (_: DropboxException.Storage) {
        emptyList()
    }

    /** What the shelf and the book page say about the book's copy on this device. */
    suspend fun copyState(bookUuid: String): DropboxCopyState {
        val row = files.getAll(serverId).firstOrNull { it.bookUuid == bookUuid } ?: return DropboxCopyState.Missing
        val hasCopy = device.copyPath(bookUuid) != null
        return when {
            row.state == DropboxFileState.Gone -> if (hasCopy) DropboxCopyState.Gone else DropboxCopyState.Missing
            !hasCopy -> DropboxCopyState.NotDownloaded
            row.stale -> DropboxCopyState.Stale
            else -> DropboxCopyState.Current
        }
    }

    /**
     * Fetches the newer file over a stale copy. The old copy stays when the fetch fails or the file is
     * protected or damaged. On success the book's details are read again and its prepared audio goes.
     */
    suspend fun updateCopy(bookUuid: String): DropboxUpdateResult {
        val row = files.getAll(serverId).firstOrNull { it.bookUuid == bookUuid }
        if (row == null || row.state != DropboxFileState.Present || !row.stale || device.copyPath(bookUuid) == null) {
            return DropboxUpdateResult.NothingToUpdate
        }
        return try {
            val book = cache.get(serverId, bookUuid) ?: return DropboxUpdateResult.NothingToUpdate
            val oldCopy = device.copyPath(bookUuid)
            val fetched = device.fetch(serverId, bookUuid, book.ebookFilepath ?: downloadPath(row.fileId))
            val error = fetched.getError()
            if (error != null) return DropboxUpdateResult.Failed(error)
            val newCopy = fetched.get()
            // A PDF that replaced an EPUB is saved under another name: the old file would be found first.
            if (oldCopy != null && newCopy != null && oldCopy != newCopy) device.discardCopyFile(oldCopy)
            val now = mutex.withLock {
                // A sync during the fetch may have found a still newer file: then the copy is stale again.
                val latest = files.getAll(serverId).firstOrNull { it.bookUuid == bookUuid } ?: row
                if (latest.contentHash == row.contentHash) files.apply(serverId, listOf(latest.copy(stale = false)), emptyList())
                latest
            }
            // Reading the file takes long; the sync lock is not held for it.
            // The file is already replaced: a title or cover that cannot be read must not stop the book opening.
            try {
                readMetadata(book, now, refresh = true, path = newCopy)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            device.forgetPreparedAudio(bookUuid)
            DropboxUpdateResult.Updated
        } catch (e: CancellationException) {
            throw e
        } catch (e: DropboxException) {
            DropboxUpdateResult.Failed(AppError.UnknownError(e))
        }
    }

    private suspend fun readMetadata(
        book: ServerBook,
        row: DropboxFileEntity?,
        refresh: Boolean,
        path: String? = null,
    ): ServerBook {
        val copy = path ?: device.copyPath(book.uuid) ?: return book
        // Details read through Range come from a file that was not downloaded: the real file replaces them, once.
        val fromRange = states.coverLedger.entries(serverId)[book.uuid]?.fromRange == true
        val known = !fromRange && (book.authors.isNotEmpty() || book.description != null || book.coverUrl != null)
        if (!refresh && (known || !triedLock.withLock { metadataTried.add(book.uuid) })) return book
        val meta = device.metadata(book.uuid, copy) ?: run {
            triedLock.withLock {
                val failures = (metadataFailures[book.uuid] ?: 0) + 1
                metadataFailures[book.uuid] = failures
                if (failures < MAX_READS) metadataTried.remove(book.uuid)
            }
            return book
        }
        val untouched = fromRange || (row != null && book.title == titleOf(row.name))
        val read = book.copy(
            title = meta.title?.takeIf { it.isNotBlank() && (untouched || refresh) } ?: book.title,
            authors = meta.authors.ifEmpty { book.authors },
            description = meta.description ?: book.description,
            coverUrl = meta.coverUrl ?: book.coverUrl,
        )
        return try {
            cache.save(serverId, listOf(read))
            if (fromRange) states.coverLedger.record(serverId, book.uuid, DropboxCoverEntry(row?.rev.orEmpty(), DropboxCoverVerdict.Skipped))
            read
        } catch (_: DropboxException.Storage) {
            book
        }
    }

    /** A stale flag means a copy here is older; with no copy it means nothing. A gone book without a copy leaves the cache. */
    private suspend fun tidy(cached: List<ServerBook>, rows: Map<String, DropboxFileEntity>) {
        val noCopy = rows.values.filter { device.copyPath(it.bookUuid) == null }
        val cachedIds = cached.map { it.uuid }.toSet()
        val leave = noCopy.filter { it.state == DropboxFileState.Gone && it.bookUuid in cachedIds }.map { it.bookUuid }
        val fresh = noCopy.filter { it.stale }.map { it.copy(stale = false) }
        if (leave.isNotEmpty()) cache.remove(serverId, leave)
        if (fresh.isNotEmpty()) files.apply(serverId, fresh, emptyList())
    }

    suspend fun sync(force: Boolean = false): DropboxSyncResult = mutex.withLock {
        try {
            tidy(cache.all(serverId), files.getAll(serverId).associateBy { it.bookUuid })
        } catch (e: DropboxException.Storage) {
            return DropboxSyncResult.Failed(e)
        }
        val state = states.get(serverId)
        val folder = state.folderPath ?: return DropboxSyncResult.NoFolder
        if (state.needsReconnect) return DropboxSyncResult.NeedsReconnect
        val unfinished = !state.firstScanDone || state.rescan || state.cursor == null
        // A stop between the cache and table writes can leave a row without its book; a full scan rebuilds it.
        val damaged = !unfinished && shelfIsDamaged()
        if (!force && !unfinished && !damaged && nowMs() - state.lastSyncMs < FRESH_MS) return DropboxSyncResult.Fresh
        run(state, folder, damaged)
    }

    /** The folders directly under [path] ("" is the root), for the folder picker. Changes nothing. */
    suspend fun folders(path: String): List<DropboxFolder> {
        val found = mutableListOf<DropboxFolder>()
        var page = api.listFolder(path, recursive = false)
        while (true) {
            page.entries.filter { it.kind == DropboxEntry.Kind.Folder }
                .forEach { found += DropboxFolder(it.name.orEmpty(), it.pathLower.orEmpty()) }
            if (!page.hasMore) break
            page = api.listFolderContinue(page.cursor)
        }
        return found.sortedBy { it.name.lowercase() }
    }

    /** Chooses [path] ("" is the whole Dropbox) and lists it; books of the old folder leave once the new scan is done. */
    suspend fun changeFolder(path: String, name: String? = null, setName: Boolean = false): DropboxSyncResult = mutex.withLock {
        val before = states.get(serverId)
        if (before.needsReconnect) return DropboxSyncResult.NeedsReconnect
        val reconcile = before.folderPath != null
        val state = states.update(serverId) {
            it.copy(
                folderPath = path,
                // The name moves with the path in one write, so a refused change leaves the old name.
                folderName = if (setName) name else it.folderName,
                cursor = null,
                rescan = reconcile,
                firstScanDone = if (reconcile) it.firstScanDone else false,
                folderMissing = false,
                folderEpoch = Random.nextLong(),
            )
        }
        run(state, path)
    }

    private suspend fun shelfIsDamaged(): Boolean {
        val cached = cache.all(serverId).map { it.uuid }.toSet()
        return files.getAll(serverId).any { it.state == DropboxFileState.Present && it.bookUuid !in cached }
    }

    /** The folder and its epoch the running scan started on; a pulled folder change (QA-BUG-1957) or a removed source makes its writes stale. */
    private var scanFolder: String? = null
    private var scanEpoch = 0L

    private suspend fun settle(change: (DropboxServerState) -> DropboxServerState): Boolean =
        states.updateIf(serverId) { if (it.folderPath == scanFolder && it.folderEpoch == scanEpoch) change(it) else null }

    private suspend fun run(state: DropboxServerState, folder: String, damaged: Boolean = false): DropboxSyncResult = try {
        scanFolder = folder
        scanEpoch = state.folderEpoch
        val resumable = !state.firstScanDone && !state.rescan
        when {
            resumable -> try {
                firstScan(folder, state.cursor)
            } catch (_: DropboxException.CursorReset) {
                // The saved cursor is no longer accepted: list everything again, keeping the rows.
                // rescan, so a failed reconcile still ends in one at the next sync, not in a plain first scan.
                settle { it.copy(cursor = null, rescan = true) }
                reconcile(folder)
            }
            state.rescan || damaged || state.cursor == null -> reconcile(folder)
            else -> delta(folder, state.cursor)
        }
        if (settle { it.copy(folderMissing = false, lastSyncMs = nowMs()) }) DropboxSyncResult.Synced else DropboxSyncResult.Superseded
    } catch (e: CancellationException) {
        throw e
    } catch (e: DropboxException.ReconnectRequired) {
        // The token is per account: set for a new folder too, but never recreate a removed source (QA-BUG-2092).
        states.updateIfPresent(serverId) { it.copy(needsReconnect = true) }
        DropboxSyncResult.NeedsReconnect
    } catch (e: DropboxException.PathNotFound) {
        if (settle { it.copy(folderMissing = true) }) DropboxSyncResult.FolderMissing else DropboxSyncResult.Superseded
    } catch (e: DropboxException) {
        DropboxSyncResult.Failed(e)
    }

    /** The first listing: every page is applied and its cursor saved, so a stop resumes from there. */
    private suspend fun firstScan(folder: String, resume: String?) {
        var page = if (resume != null) api.listFolderContinue(resume) else api.listFolder(folder)
        while (true) {
            val rows = files.getAll(serverId)
            apply(Batch(folder, page.entries, rows, reconcile = false))
            settle { it.copy(cursor = page.cursor) }
            if (!page.hasMore) break
            page = api.listFolderContinue(page.cursor)
        }
        settle { it.copy(firstScanDone = true, rescan = false) }
    }

    /** Lists everything again; what is no longer there is marked gone. The cursor is saved only at the end. */
    private suspend fun reconcile(folder: String) {
        val entries = mutableListOf<DropboxEntry>()
        var page = api.listFolder(folder)
        while (true) {
            entries += page.entries
            if (!page.hasMore) break
            page = api.listFolderContinue(page.cursor)
        }
        apply(Batch(folder, entries, files.getAll(serverId), reconcile = true))
        settle { it.copy(cursor = page.cursor, firstScanDone = true, rescan = false) }
    }

    /** Follows the cursor to the end first, then applies the changes at once, so a move split across pages is a move. */
    private suspend fun delta(folder: String, cursor: String) {
        val entries = mutableListOf<DropboxEntry>()
        var last = cursor
        try {
            var page = api.listFolderContinue(cursor)
            while (true) {
                entries += page.entries
                last = page.cursor
                if (!page.hasMore) break
                page = api.listFolderContinue(page.cursor)
            }
        } catch (_: DropboxException.CursorReset) {
            return reconcile(folder)
        }
        val rows = files.getAll(serverId)
        if (needsFullScan(entries, rows)) return reconcile(folder)
        apply(Batch(folder, entries, rows, reconcile = false))
        settle { it.copy(cursor = last) }
    }

    /** A deleted folder (or many files at once) says nothing about where its books went. */
    private fun needsFullScan(entries: List<DropboxEntry>, rows: List<DropboxFileEntity>): Boolean {
        val present = rows.filter { it.state == DropboxFileState.Present }
        return entries.filter { it.kind == DropboxEntry.Kind.Deleted }.any { gone ->
            val path = gone.pathLower?.takeIf { it.isNotEmpty() } ?: return@any false
            present.none { it.pathLower == path } && present.any { it.pathLower.startsWith("$path/") }
        }
    }

    private class Batch(
        val folder: String,
        val entries: List<DropboxEntry>,
        val rows: List<DropboxFileEntity>,
        val reconcile: Boolean,
    )

    private suspend fun apply(batch: Batch) {
        val root = batch.folder.lowercase().trimEnd('/')
        val byFile = batch.rows.associateBy { it.fileId }
        val present = batch.rows.filter { it.state == DropboxFileState.Present }
        // The last word on each file, in the order Dropbox sent it: a later delete undoes an earlier add.
        val latest = LinkedHashMap<String, DropboxEntry>()
        val deletedPaths = mutableSetOf<String>()
        for (entry in batch.entries) {
            when (entry.kind) {
                DropboxEntry.Kind.File -> entry.id?.let { latest[it] = entry }
                DropboxEntry.Kind.Deleted -> {
                    // Without a path it names nothing: an empty one would match every path in the batch.
                    val path = entry.pathLower?.takeIf { it.isNotEmpty() } ?: continue
                    deletedPaths += path
                    latest.values.removeAll { it.pathLower == path || it.pathLower.orEmpty().startsWith("$path/") }
                }
                DropboxEntry.Kind.Folder -> Unit
            }
        }
        val listed = latest.values.filter { isBook(it, root) }
        val listedIds = listed.mapNotNull { it.id }.toSet()

        // A known file that is no longer a book (renamed to another kind, moved into a dot folder) is gone too.
        val goneByDelete = (
            present.filter { it.pathLower in deletedPaths } +
                latest.values.filter { !isBook(it, root) }.mapNotNull { byFile[it.id] }.filter { it.state == DropboxFileState.Present }
            ).filter { it.fileId !in listedIds }.distinctBy { it.fileId }
        // Rows that may lend their book id to a new file with the same bytes.
        val lenders = (
            batch.rows.filter { it.state == DropboxFileState.Gone } + goneByDelete +
                if (batch.reconcile) present.filter { it.fileId !in listedIds } else emptyList()
            ).distinctBy { it.bookUuid }.toMutableList()

        val upserts = mutableListOf<DropboxFileEntity>()
        val saved = mutableListOf<ServerBook>()
        val added = mutableListOf<String>()
        // The books this batch changes that were already on the shelf, as they were, to put back on a failed write.
        val originals = mutableListOf<ServerBook>()
        for (entry in listed) {
            val id = entry.id!!
            val known = byFile[id]
            // No hash, no proof the bytes are the same: an empty hash never lends or borrows an id.
            val adopted = if (known == null && !entry.contentHash.isNullOrEmpty()) {
                lenders.firstOrNull { it.contentHash == entry.contentHash.orEmpty() && it.size == (entry.size ?: 0) }
                    ?.also { lenders.remove(it) }
            } else {
                null
            }
            val uuid = known?.bookUuid ?: adopted?.bookUuid ?: DropboxBookIds.bookUuid(accountId, id)
            val hash = entry.contentHash.orEmpty()
            val before = known ?: adopted
            val row = DropboxFileEntity(
                bookUuid = uuid,
                serverId = serverId,
                fileId = id,
                rev = entry.rev.orEmpty(),
                contentHash = hash,
                pathLower = entry.pathLower.orEmpty(),
                size = entry.size ?: 0,
                name = entry.name.orEmpty(),
                state = DropboxFileState.Present,
                stale = before != null && device.copyPath(uuid) != null && (before.stale || before.contentHash != hash),
            )
            upserts += row
            val cached = cache.get(serverId, uuid)
            if (cached == null) added += uuid else originals += cached
            saved += (cached ?: newBook(uuid, row)).let { book ->
                // A title nobody changed follows the file's name; one a download filled in stays.
                val untouched = cached != null && before != null && cached.title == titleOf(before.name)
                book.copy(
                    title = if (untouched) titleOf(row.name) else book.title,
                    ebookFilepath = downloadPath(id),
                    ebookFileSize = row.size,
                    ebookKind = kindOf(row.name),
                )
            }
        }
        val upsertedUuids = upserts.map { it.bookUuid }.toSet()
        val gone = (goneByDelete + if (batch.reconcile) present.filter { it.fileId !in listedIds } else emptyList())
            .map { it.bookUuid }.distinct().filter { it !in upsertedUuids }

        // Under the state lock, so a pulled folder change cannot slip in between the check and the writes.
        states.updateIf(serverId) { state ->
            if (state.folderPath != scanFolder || state.folderEpoch != scanEpoch) return@updateIf null
            // Saves and row writes are undone together: a failure (cancellation too) removes the books this batch
            // added and puts back the ones it changed, so cache and rows stay together (QA-BUG-2091). Removals wait
            // until the rows are written; one that fails then leaves Gone rows, which tidy() removes from the cache.
            try {
                cache.save(serverId, saved)
                files.apply(serverId, upserts, gone)
            } catch (e: Throwable) {
                withContext(NonCancellable) {
                    runCatching { cache.remove(serverId, added) }.onFailure { e.addSuppressed(it) }
                    if (originals.isNotEmpty()) runCatching { cache.save(serverId, originals) }.onFailure { e.addSuppressed(it) }
                }
                throw e
            }
            // A book that left Dropbox but has its file here stays on the shelf (section 2 of the plan).
            cache.remove(serverId, gone.filter { device.copyPath(it) == null })
            state
        }
    }

    private fun isBook(entry: DropboxEntry, root: String): Boolean {
        val path = entry.pathLower.orEmpty()
        val relative = if (root.isNotEmpty() && path.startsWith("$root/")) path.removePrefix("$root/") else path.trimStart('/')
        if (relative.split('/').any { it.startsWith(".") }) return false
        return kindOfName(entry.name.orEmpty()) in SUPPORTED
    }

    private fun newBook(uuid: String, row: DropboxFileEntity) = ServerBook(
        uuid = uuid,
        serverId = serverId,
        title = titleOf(row.name),
        description = null,
        coverUrl = null,
        authors = emptyList(),
        narrators = emptyList(),
        series = emptyList(),
        tags = emptyList(),
        hasEbook = true,
        hasAudiobook = false,
        hasReadaloud = false,
        isLocal = false,
        serverType = ServerType.Dropbox,
    )

    private fun titleOf(name: String) = name.substringBeforeLast('.')
    private fun kindOfName(name: String) = name.substringAfterLast('.', "").lowercase()
    private fun kindOf(name: String): String? = kindOfName(name).takeIf { it != "epub" }

    private companion object {
        const val FRESH_MS = 15 * 60 * 1000L
        const val MAX_READS = 3
        val SUPPORTED = setOf("epub", "pdf", "cbz")

        /** The path the download seam splits into `2/files/download` and its `arg`; a file id never needs the folder. */
        fun downloadPath(fileId: String) = """2/files/download?arg={"path":"$fileId"}"""
    }
}
