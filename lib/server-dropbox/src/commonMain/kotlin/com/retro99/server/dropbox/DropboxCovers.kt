package com.retro99.server.dropbox

import co.touchlab.kermit.Logger
import com.retro99.database.api.dropbox.DropboxFileEntity
import com.retro99.database.api.dropbox.DropboxFileState
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.server.api.ServerBook
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.coroutines.cancellation.CancellationException

class DropboxCoversRun(
    val outcome: Outcome,
    val enriched: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
) {
    enum class Outcome { Finished, Unreachable, Metered, Waiting, RateLimited, RangeUnsupported, NeedsReconnect, Busy, Stopped }

    override fun toString() = "DropboxCoversRun($outcome, enriched=$enriched, skipped=$skipped, failed=$failed)"
}

/**
 * Gives EPUB books that still have only their file name a title, author and cover, read from the file in Dropbox
 * through Range requests ([probe]). Gentle by design: only on an unmetered connection, four books at a time, stop at
 * the first rate limit, give up on a book after [MAX_FAILURES] failed passes. Metadata of a real download always
 * wins. Reads nothing but the shelf's own rows; the save happens under [commit], the library's sync lock.
 */
internal class DropboxCovers(
    private val serverId: String,
    private val files: DropboxFilesDatabase,
    private val cache: DropboxBookCache,
    private val states: DropboxStateStore,
    private val device: DropboxDevice,
    private val network: DropboxNetwork,
    private val nowMs: () -> Long,
    private val probe: suspend (String, Long) -> DropboxProbeResult,
    private val commit: suspend (suspend () -> Unit) -> Unit,
) {
    private val ledger get() = states.coverLedger
    private val log = Logger.withTag("DropboxCovers")

    private class Tally {
        val enriched = MutableStateFlow(0)
        val skipped = MutableStateFlow(0)
        val failed = MutableStateFlow(0)
        val stop = MutableStateFlow<DropboxCoversRun.Outcome?>(null)
    }

    suspend fun run(): DropboxCoversRun {
        if (!network.isUnmetered()) return DropboxCoversRun(DropboxCoversRun.Outcome.Metered)
        if (nowMs() < ledger.notBeforeMs(serverId)) return DropboxCoversRun(DropboxCoversRun.Outcome.Waiting)
        val state = states.get(serverId)
        if (state.folderPath == null) return DropboxCoversRun(DropboxCoversRun.Outcome.Stopped)
        if (state.needsReconnect) return DropboxCoversRun(DropboxCoversRun.Outcome.NeedsReconnect)

        val started = nowMs()
        val entries = ledger.entries(serverId)
        val cached = cache.all(serverId).associateBy { it.uuid }
        val queue = files.getAll(serverId)
            .filter { it.state == DropboxFileState.Present && it.size > 0 && it.name.substringAfterLast('.', "").lowercase() == "epub" }
            .filter { row ->
                val entry = entries[row.bookUuid]
                val book = cached[row.bookUuid] ?: return@filter false
                val pending = entry == null || entry.rev != row.rev || (entry.verdict == DropboxCoverVerdict.Failed && entry.failures < MAX_FAILURES)
                pending && eligible(book, row, entry) && device.copyPath(row.bookUuid) == null
            }
            .sortedBy { it.name.lowercase() }
        val work = Channel<DropboxFileEntity>(Channel.UNLIMITED)
        queue.forEach { work.trySend(it) }
        work.close()

        val tally = Tally()
        coroutineScope { List(CONCURRENCY) { async { worker(work, tally) } }.awaitAll() }
        val run = DropboxCoversRun(tally.stop.value ?: DropboxCoversRun.Outcome.Finished, tally.enriched.value, tally.skipped.value, tally.failed.value)
        log.i { "cover pass: ${run.outcome}, queued=${queue.size}, enriched=${run.enriched}, skipped=${run.skipped}, failed=${run.failed}, ms=${nowMs() - started}" }
        return run
    }

    private suspend fun worker(work: Channel<DropboxFileEntity>, tally: Tally) {
        for (row in work) {
            if (tally.stop.value != null) return
            if (!network.isUnmetered()) {
                tally.stop.update { it ?: DropboxCoversRun.Outcome.Metered }
                return
            }
            try {
                handle(row, tally)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DropboxException.RateLimited) {
                ledger.waitUntil(serverId, nowMs() + e.retryAfterMs)
                tally.stop.update { it ?: DropboxCoversRun.Outcome.RateLimited }
                return
            } catch (_: DropboxException.RangeUnsupported) {
                tally.stop.update { it ?: DropboxCoversRun.Outcome.RangeUnsupported }
                return
            } catch (_: DropboxException.ReconnectRequired) {
                tally.stop.update { it ?: DropboxCoversRun.Outcome.NeedsReconnect }
                return
            } catch (_: DropboxException.Forbidden) {
                tally.stop.update { it ?: DropboxCoversRun.Outcome.Stopped }
                return
            } catch (_: DropboxException.Storage) {
                tally.stop.update { it ?: DropboxCoversRun.Outcome.Stopped }
                return
            } catch (e: Exception) {
                // No answer from Dropbox says nothing about the file: leave the book for the next pass.
                if (e is DropboxException.Network || (e is DropboxException.Http && e.status >= 500)) {
                    tally.stop.update { it ?: DropboxCoversRun.Outcome.Unreachable }
                    return
                }
                fail(row, tally)
            }
        }
    }

    /** Under the sync lock like [save]: nothing is recorded for a book or a server that has gone since the pass looked. */
    private suspend fun fail(row: DropboxFileEntity, tally: Tally) = commit {
        if (stillThere(row) == null) return@commit
        val before = ledger.entries(serverId)[row.bookUuid]
        val sameRev = before?.takeIf { it.rev == row.rev }
        ledger.record(serverId, row.bookUuid, DropboxCoverEntry(row.rev, DropboxCoverVerdict.Failed, (sameRev?.failures ?: 0) + 1, before?.fromRange == true))
        tally.failed.update { it + 1 }
    }

    /** The scanned row if the server still has its folder and the file is still there at the revision the pass read. */
    private suspend fun stillThere(row: DropboxFileEntity): DropboxFileEntity? {
        if (states.get(serverId).folderPath == null) return null
        return files.getAll(serverId).firstOrNull { it.bookUuid == row.bookUuid }?.takeIf { it.state == DropboxFileState.Present && it.rev == row.rev }
    }

    private suspend fun handle(row: DropboxFileEntity, tally: Tally) {
        when (val result = probe(row.fileId, row.size)) {
            is DropboxProbeResult.Skip -> commit {
                if (stillThere(row) == null) return@commit
                val before = ledger.entries(serverId)[row.bookUuid]
                ledger.record(serverId, row.bookUuid, DropboxCoverEntry(row.rev, DropboxCoverVerdict.Skipped, range = before?.fromRange == true))
                tally.skipped.update { it + 1 }
            }
            is DropboxProbeResult.Found -> commit {
                if (save(row, result)) tally.enriched.update { it + 1 }
            }
        }
    }

    /** Under the sync lock, and only if nothing has changed since the pass looked: a download, a new revision or a disconnect wins. */
    private suspend fun save(row: DropboxFileEntity, found: DropboxProbeResult.Found): Boolean {
        val current = stillThere(row) ?: return false
        if (device.copyPath(row.bookUuid) != null) return false
        val book = cache.get(serverId, row.bookUuid) ?: return false
        val entry = ledger.entries(serverId)[row.bookUuid]
        if (!eligible(book, current, entry)) return false
        val cover = found.cover?.let { device.saveCover(row.bookUuid, it) }
        val rangeBefore = entry?.fromRange == true
        // A new revision with no cover: the picture an earlier Range read made no longer fits (a download's never gets here).
        val dropCover = found.cover == null && rangeBefore && book.coverUrl != null
        if (dropCover) device.removeCover(row.bookUuid)
        val untouched = rangeBefore || book.title == titleOf(current.name)
        cache.save(
            serverId,
            listOf(
                book.copy(
                    title = found.title?.takeIf { it.isNotBlank() && untouched } ?: book.title,
                    authors = listOfNotNull(found.author?.takeIf { it.isNotBlank() }).ifEmpty { book.authors },
                    description = found.description?.takeIf { it.isNotBlank() } ?: book.description,
                    coverUrl = cover ?: book.coverUrl.takeUnless { dropCover },
                ),
            ),
        )
        ledger.record(serverId, row.bookUuid, DropboxCoverEntry(row.rev, DropboxCoverVerdict.Range))
        return true
    }

    /** A book with nothing but its file name, or one whose details came from an earlier Range read. */
    private fun eligible(book: ServerBook, row: DropboxFileEntity, entry: DropboxCoverEntry?): Boolean =
        entry?.fromRange == true ||
            (book.authors.isEmpty() && book.description == null && book.coverUrl == null && book.title == titleOf(row.name))

    private fun titleOf(name: String) = name.substringBeforeLast('.')

    companion object {
        const val CONCURRENCY = 4
        const val MAX_FAILURES = 3
    }
}
