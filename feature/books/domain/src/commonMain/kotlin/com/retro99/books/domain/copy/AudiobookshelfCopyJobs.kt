package com.retro99.books.domain.copy

import com.github.michaelbull.result.getOrElse
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.server.api.AudiobookshelfBookUploader
import com.retro99.server.api.AudiobookshelfUploadFailure
import com.retro99.server.api.AudiobookshelfUploadFile
import com.retro99.server.api.AudiobookshelfUploadFolder
import com.retro99.server.api.AuthenticatedRepositoryProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Copies one book to the user's Audiobookshelf: get the EPUB onto this device, send it in one
 * multipart upload, then wait for ABS to add the item and link it. ABS answers the upload with
 * no id, so the item is found by its folder. Shares [CopyJobQueue] with the other runners.
 * See `docs/cross-server-copy-r3-plan.md` (D1: what the columns hold).
 */
@OptIn(ExperimentalUuidApi::class)
@Single
class AudiobookshelfCopyJobs(
    @Provided private val jobs: CopyJobRepository,
    @Provided private val fetcher: CopySourceFetcher,
    @Provided private val libraryFiles: LibraryCopyFiles,
    @Provided private val transferManager: BookFileTransferManager,
    @Provided private val uploader: AudiobookshelfBookUploader,
    @Provided private val links: BookLinksRepository,
    private val matches: CopyTargetMatches,
    @Provided private val repositories: Lazy<AuthenticatedRepositoryProvider>,
    private val queue: CopyJobQueue,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clock: Clock = Clock.System,
    private val requestBodyCap: Long? = copyRequestBodyCap(),
) {
    private val runner = CopyJobRunner(
        target = CopySource.Audiobookshelf,
        jobs = jobs,
        fetcher = fetcher,
        links = links,
        queue = queue,
        scope = scope,
        clock = clock,
        process = ::process,
        // F1: the wait (Linking) runs outside the queue, so it holds neither its lock nor the keep-alive.
        outsideQueue = CopyJobState.Linking to ::wait,
    )
    private val restarted = MutableStateFlow<Set<String>>(emptySet())

    fun observeJobs(): Flow<List<CopyJob>> = jobs.observe()

    /** Jobs whose upload started again from zero (N56). */
    fun observeRestarted(): Flow<Set<String>> = restarted

    fun observeHeld(): Flow<Set<String>> = queue.held

    /**
     * Starts a copy unless the duplicate rules or the folder on ABS stop it (D4, D9).
     * [copyAnyway] skips rule 3 after the user saw the match.
     */
    suspend fun start(request: CopyRequest, copyAnyway: Boolean = false): CopyStart {
        if (request.source.source == CopySource.Audiobookshelf) return CopyStart.Refused(CopyRefusal.SameSource)
        runner.duplicate(request)?.let { duplicate -> return duplicate }
        if (!copyAnyway) {
            matches.suggestions().firstNotNullOfOrNull { suggestion ->
                val pair = listOf(suggestion.first.key, suggestion.second.key)
                pair.firstOrNull { key -> key.source == CopySource.Audiobookshelf }?.takeIf { request.source in pair }
            }?.let { match -> return CopyStart.MatchOnTarget(match) }
        }
        // D4: never write into a folder that is there. No answer: the job asks again before its upload.
        val serverId = request.targetServerId
        if (serverId != null) {
            uploader.uploadFolder(serverId).getOrElse { null }?.let { folder ->
                val exists = uploader.folderExists(serverId, folder, uploader.relPath(request.title, request.authors))
                if (exists.getOrElse { false }) return CopyStart.FolderExists
            }
        }
        val now = now()
        return runner.begin(CopyJob(jobId = Uuid.random().toString(), request = request, state = CopyJobState.Queued, createdAt = now, updatedAt = now))
    }

    /**
     * Stops the copy (an upload's request is aborted, D7) and deletes its staged file. A copy whose
     * request had started keeps its folder in `upload_url`: its row says ABS may keep a partial
     * folder (N60/N61) until [dismiss]. Once the upload ended (Linking) the copy is "Copied, not
     * linked yet" (F4, N63/N64).
     */
    suspend fun cancel(jobId: String) {
        runner.stop(jobId)
        val job = jobs.get(jobId) ?: return
        if (job.state.isFinished) return
        if (job.state == CopyJobState.Linking) {
            save(job.copy(state = CopyJobState.Done, uploadUrl = null, uploadedBytes = null))
            return
        }
        job.stagingPath?.let { path -> if (fetcher.exists(path)) fetcher.delete(path) }
        restarted.update { ids -> ids - jobId }
        save(job.copy(state = CopyJobState.Cancelled, stagingPath = null, downloadedBytes = null, uploadedBytes = null))
    }

    /** The cancelled notice's OK (N62). */
    suspend fun dismiss(jobId: String) {
        val job = jobs.get(jobId) ?: return
        if (job.state == CopyJobState.Cancelled) save(job.copy(uploadUrl = null))
    }

    /** Runs a failed or cancelled copy again; D3's find-first runs when a request may have reached ABS. */
    suspend fun retry(jobId: String) = runner.retry(jobId)

    /** Picks up every copy to Audiobookshelf a closed or crashed app left unfinished (D3). */
    suspend fun recoverOnStart() = runner.recoverOnStart()

    /** Sign-out of everything: stops every copy to Audiobookshelf and deletes its staged files. */
    suspend fun clearAll() = runner.clearAll()

    /** Sign-out of one server: stops and forgets the copies to Audiobookshelf that use it. */
    suspend fun clearServer(serverId: String) = runner.clearServer(serverId)

    /** Runs the copy up to the end of its upload; returns the job saved as Linking when it is to wait. */
    private suspend fun process(start: CopyJob): CopyJob? {
        var job = start
        val request = job.request
        val serverId = request.targetServerId ?: return failed(job, CopyJobFailure.ServerOffline)
        // Killed while waiting: only the time left.
        if (job.state == CopyJobState.Linking) return job
        if (requestBodyCap != null && (request.sizeBytes ?: 0) > requestBodyCap) return failed(job, CopyJobFailure.TooBigForWeb)
        val folder = uploader.uploadFolder(serverId).getOrElse { failure -> return failed(job, failure.toCopyFailure()) }
        val relPath = uploader.relPath(request.title, request.authors)
        val uploadUrl = "${folder.libraryId}/${folder.folderId}/$relPath"
        job.uploadUrl?.let { stored ->
            // D3: a request may have reached ABS.
            val (libraryId, folderId, storedPath) = stored.split('/', limit = 3)
            val found = uploader.findItem(serverId, libraryId, folderId, storedPath)
                .getOrElse { return failed(job, CopyJobFailure.ServerOffline) }
            if (found != null) {
                linkAndFinish(job, serverId, found)
                return null
            }
        }
        // D4 before every upload, a restart's too (F2): never write into a folder that is there.
        val exists = uploader.folderExists(serverId, folder, relPath)
            .getOrElse { failure -> return failed(job, failure.toCopyFailure()) }
        // D3: the restart's own folder is there: wait as if the upload had ended.
        if (exists && job.uploadUrl == uploadUrl) return save(job.copy(state = CopyJobState.Linking))
        if (exists) return failed(job, CopyJobFailure.FolderExists)
        if (job.uploadUrl != null) restarted.update { ids -> ids + job.jobId }
        val path = if (request.source.source == CopySource.Library) {
            runner.libraryFile(job, libraryFiles, transferManager) ?: return null
        } else {
            val staging = fetcher.stagingPath(job.jobId)
            if (job.stagingPath != staging || job.downloadedBytes == null || !fetcher.exists(staging)) {
                job = save(job.copy(state = CopyJobState.Downloading, stagingPath = staging, downloadedBytes = null))
                val size = fetcher.fetch(request, staging).getOrElse { return failed(job, CopyJobFailure.DownloadFailed) }
                job = save(job.copy(downloadedBytes = size))
            }
            staging
        }
        job = save(job.copy(state = CopyJobState.Uploading, uploadUrl = uploadUrl, uploadedBytes = 0))
        var current = job
        // F3: about 16 saves for a small book, once per MiB from 16 MiB up; the Linking save is the end.
        val step = ((request.sizeBytes ?: Long.MAX_VALUE) / 16).coerceIn(MIN_PROGRESS_STEP, MAX_PROGRESS_STEP)
        var savedBytes = 0L
        val name = request.title.replace('/', '_').replace('\\', '_') + ".epub"
        val failure = uploader.upload(
            serverId = serverId,
            folder = folder,
            title = request.title,
            authors = request.authors,
            file = AudiobookshelfUploadFile(path, name),
            maxBodyBytes = requestBodyCap,
            onProgress = { bytes ->
                current = current.copy(uploadedBytes = bytes)
                if (bytes - savedBytes >= step) {
                    savedBytes = bytes
                    current = save(current)
                }
            },
        )
        job = current
        restarted.update { ids -> ids - job.jobId }
        if (failure != null) {
            // Refused before anything was written: a retry uploads fresh (no find-first).
            val nothingWritten = failure != AudiobookshelfUploadFailure.Offline && failure != AudiobookshelfUploadFailure.Failed
            return failed(if (nothingWritten) job.copy(uploadUrl = null) else job, failure.toCopyFailure())
        }
        job.stagingPath?.let { staged -> fetcher.delete(staged) }
        // D1: updated_at is the upload's end from here; the wait doesn't save again.
        return save(job.copy(state = CopyJobState.Linking, stagingPath = null, downloadedBytes = null))
    }

    /** Polls for the item until `updated_at + 10 min`; then "Copied, not linked yet" (N63). */
    private suspend fun wait(job: CopyJob) {
        val serverId = job.request.targetServerId ?: return fail(job, CopyJobFailure.ServerOffline)
        val stored = job.uploadUrl?.split('/', limit = 3)
        if (stored == null) {
            save(job.copy(state = CopyJobState.Done))
            return
        }
        val (libraryId, folderId, relPath) = stored
        val deadline = Instant.parse(job.updatedAt) + WAIT
        val ended = deadline - WAIT
        for (at in POLLS) {
            val left = deadline - clock.now()
            if (left <= Duration.ZERO) break
            val next = ended + at - clock.now()
            if (next > left) {
                delay(left)
                break
            }
            if (next > Duration.ZERO) delay(next)
            uploader.findItem(serverId, libraryId, folderId, relPath).getOrElse { null }
                ?.let { itemId -> return linkAndFinish(job, serverId, itemId) }
        }
        // The deadline passed: one last look.
        uploader.findItem(serverId, libraryId, folderId, relPath).getOrElse { null }
            ?.let { itemId -> return linkAndFinish(job, serverId, itemId) }
        save(job.copy(state = CopyJobState.Done, uploadUrl = null, uploadedBytes = null))
    }

    /** D9: linked as soon as found, then ABS's list is read again so the book shows. */
    private suspend fun linkAndFinish(job: CopyJob, serverId: String, itemId: String) {
        val target = CopyKey(CopySource.Audiobookshelf, itemId)
        val linking = if (job.state == CopyJobState.Linking) job else save(job.copy(state = CopyJobState.Linking))
        links.link(job.request.source, target).getOrElse { return fail(linking, CopyJobFailure.LinkRefused) }
        refresh(serverId)
        job.stagingPath?.let { staged -> if (fetcher.exists(staged)) fetcher.delete(staged) }
        restarted.update { ids -> ids - job.jobId }
        save(linking.copy(state = CopyJobState.Done, targetKey = target, uploadUrl = null, uploadedBytes = null, stagingPath = null))
    }

    private suspend fun refresh(serverId: String) {
        try {
            repositories.value.getBooksRepository(serverId)?.getBooks()?.first()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
        }
    }

    private suspend fun fail(job: CopyJob, failure: CopyJobFailure) = runner.fail(job, failure)

    private suspend fun failed(job: CopyJob, failure: CopyJobFailure): CopyJob? {
        fail(job, failure)
        return null
    }

    private suspend fun save(job: CopyJob): CopyJob = runner.save(job)

    private fun now(): String = runner.now()

    private companion object {
        val WAIT = 10.minutes
        const val MIN_PROGRESS_STEP = 64L * 1024
        const val MAX_PROGRESS_STEP = 1024L * 1024

        /** Polls at 2, 4, 8 and 15 s after the upload's end, then every 30 s up to the deadline. */
        val POLLS = listOf(2, 4, 8, 15).map { seconds -> seconds.seconds } + (1..20).map { step -> (15 + step * 30).seconds }
    }
}

private fun AudiobookshelfUploadFailure.toCopyFailure(): CopyJobFailure = when (this) {
    AudiobookshelfUploadFailure.NoPermission -> CopyJobFailure.NoPermission
    AudiobookshelfUploadFailure.Offline -> CopyJobFailure.ServerOffline
    AudiobookshelfUploadFailure.FileMissing -> CopyJobFailure.FileMissing
    AudiobookshelfUploadFailure.TooBig -> CopyJobFailure.TooBigForWeb
    AudiobookshelfUploadFailure.NoLibrary, AudiobookshelfUploadFailure.Failed -> CopyJobFailure.UploadFailed
}
