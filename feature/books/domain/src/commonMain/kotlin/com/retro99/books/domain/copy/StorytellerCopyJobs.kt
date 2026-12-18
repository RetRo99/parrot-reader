package com.retro99.books.domain.copy

import com.retro99.base.result.AppError
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.StorytellerBookUploader
import com.retro99.server.api.StorytellerUploadFailure
import com.retro99.server.api.StorytellerUploadFile
import com.github.michaelbull.result.getError
import com.github.michaelbull.result.getOrElse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Copies one book to the user's Storyteller server: get the file onto this device, upload it
 * with tus under a fresh book uuid, link the two copies, then (audio) send title and authors.
 * Several audio files go one at a time, each staged file deleted after its upload. Shares
 * [CopyJobQueue] with [ParrotCloudCopyJobs]. See `docs/cross-server-copy-storyteller-plan.md`.
 */
@OptIn(ExperimentalUuidApi::class)
@Single
class StorytellerCopyJobs(
    @Provided private val jobs: CopyJobRepository,
    @Provided private val fetcher: CopySourceFetcher,
    @Provided private val libraryFiles: LibraryCopyFiles,
    @Provided private val transferManager: BookFileTransferManager,
    @Provided private val uploader: StorytellerBookUploader,
    @Provided private val links: BookLinksRepository,
    private val matches: CopyTargetMatches,
    // Lazy: the provider builds every server's reader, which the copy needs only at its end.
    @Provided private val repositories: Lazy<AuthenticatedRepositoryProvider>,
    private val queue: CopyJobQueue,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val runner = CopyJobRunner(
        target = CopySource.Storyteller,
        jobs = jobs,
        fetcher = fetcher,
        links = links,
        queue = queue,
        scope = scope,
        clock = Clock.System,
        process = { job -> process(job); null },
    )
    private val resumed = MutableStateFlow<Set<String>>(emptySet())

    fun observeJobs(): Flow<List<CopyJob>> = jobs.observe()

    /** Jobs whose current upload went on from a stored tus address the server still had. */
    fun observeResumed(): Flow<Set<String>> = resumed

    /** Jobs held until Parrot is in front (R2c B1, E3). */
    fun observeHeld(): Flow<Set<String>> = queue.held

    /**
     * Starts a copy unless the duplicate rules stop it. [copyAnyway] skips rule 3 (a book on
     * Storyteller that may be the same), after the user saw the match.
     */
    suspend fun start(request: CopyRequest, copyAnyway: Boolean = false): CopyStart {
        if (request.source.source == CopySource.Storyteller) return CopyStart.Refused(CopyRefusal.SameSource)
        // Rules 1-2: a link holds one Storyteller copy, and keys carry no server.
        runner.duplicate(request)?.let { duplicate -> return duplicate }
        if (!copyAnyway) {
            matches.suggestions().firstNotNullOfOrNull { suggestion ->
                val pair = listOf(suggestion.first.key, suggestion.second.key)
                pair.firstOrNull { key -> key.source == CopySource.Storyteller }?.takeIf { request.source in pair }
            }?.let { match -> return CopyStart.MatchOnTarget(match) }
        }
        val now = now()
        return runner.begin(
            CopyJob(
                jobId = Uuid.random().toString(),
                request = request,
                state = CopyJobState.Queued,
                // The new book's id on Storyteller: never the source's.
                targetKey = CopyKey(CopySource.Storyteller, Uuid.random().toString()),
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    /** Stops the copy, deletes its unfinished tus upload and its staged file. */
    suspend fun cancel(jobId: String) {
        runner.stop(jobId)
        val job = jobs.get(jobId) ?: return
        if (job.state.isFinished) return
        discardUpload(job)
        save(job.copy(state = CopyJobState.Cancelled, uploadUrl = null, uploadedBytes = null, stagingPath = null, downloadedBytes = null))
    }

    /** Runs a failed or cancelled copy again from what it already holds. */
    suspend fun retry(jobId: String) = runner.retry(jobId)

    /** Picks up every copy to Storyteller a closed or crashed app left unfinished. */
    suspend fun recoverOnStart() = runner.recoverOnStart()

    /**
     * Sign-out of everything: stops every copy to Storyteller and deletes its staged files. Their
     * tus uploads are left: the server can no longer be asked once signed out, and @tus/server
     * expires them.
     */
    suspend fun clearAll() = runner.clearAll()

    /** Sign-out of one server: stops and forgets the copies to Storyteller that use it, as [clearAll]. */
    suspend fun clearServer(serverId: String) = runner.clearServer(serverId)

    private suspend fun discardUpload(job: CopyJob) {
        val serverId = job.request.targetServerId
        if (serverId != null) job.uploadUrl?.let { url -> uploader.cancel(serverId, url) }
        job.stagingPath?.let { path -> if (fetcher.exists(path)) fetcher.delete(path) }
    }

    private suspend fun process(start: CopyJob) {
        var job = start
        val request = job.request
        val serverId = request.targetServerId ?: return fail(job, CopyJobFailure.ServerOffline)
        val target = job.targetKey ?: return fail(job, CopyJobFailure.UploadFailed)
        val audio = request.mediaType == BookType.AUDIOBOOK.value
        val sources = if (request.source.source == CopySource.Library) listOf("") else request.sourceFilePath.split('|')
        while (job.uploadedFiles < sources.size) {
            val index = job.uploadedFiles
            val path: String
            if (request.source.source == CopySource.Library) {
                path = runner.libraryFile(job, libraryFiles, transferManager) ?: return
            } else {
                val extension = sources[index].substringAfterLast('/').substringAfterLast('.', "").ifEmpty { "audio" }
                val staging = if (audio) fetcher.stagingPath(job.jobId, index, extension) else fetcher.stagingPath(job.jobId)
                if (job.stagingPath != staging || job.downloadedBytes == null || !fetcher.exists(staging)) {
                    // A started upload counted the old file's bytes: drop it rather than resume it.
                    job.uploadUrl?.let { url -> uploader.cancel(serverId, url) }
                    job = save(
                        job.copy(
                            state = CopyJobState.Downloading,
                            stagingPath = staging,
                            downloadedBytes = null,
                            uploadUrl = null,
                            uploadedBytes = null,
                        ),
                    )
                    val size = fetcher.fetch(request.copy(sourceFilePath = sources[index]), staging)
                        .getOrElse { return fail(job, CopyJobFailure.DownloadFailed) }
                    job = save(job.copy(downloadedBytes = size))
                }
                path = staging
            }
            job = save(job.copy(state = CopyJobState.Uploading))
            val name = request.title.replace('/', '_').replace('\\', '_') +
                (if (sources.size > 1) " - ${(index + 1).toString().padStart(2, '0')}" else "") +
                "." + if (audio) path.substringAfterLast('.') else "epub"
            var current = job
            val stored = job.uploadUrl
            resumed.update { ids -> ids - job.jobId }
            // One-file copies only (B2): with several audio files the book may exist before the last one.
            val oneFile = sources.size == 1
            val file = StorytellerUploadFile(path, name, request.mediaType, totalAudioFiles = sources.size)
            // E5: a stored upload that sent every byte may have made the book; a resume from the middle needs no check.
            val before = if (oneFile && stored != null && uploader.sentEveryByte(file, job.uploadedBytes)) {
                bookCheck(serverId, target.id)
            } else {
                BookCheck.Missing
            }
            if (before == BookCheck.Unknown) return fail(job, CopyJobFailure.ServerOffline)
            val failure = if (before == BookCheck.Found) null else uploader.upload(
                serverId = serverId,
                bookUuid = target.id,
                file = file,
                resumeUrl = stored,
                onSession = { url ->
                    // The stored address comes back only once the server confirmed it (N55).
                    if (url == stored) resumed.update { ids -> ids + job.jobId }
                    current = save(current.copy(uploadUrl = url))
                },
                onProgress = { bytes -> current = save(current.copy(uploadedBytes = bytes)) },
            )
            job = current
            // E4: only a failed last PATCH may have made the book (Storyteller answers it after processing, R2c Q3).
            val madeAnyway = failure == StorytellerUploadFailure.Offline && oneFile &&
                uploader.sentEveryByte(file, job.uploadedBytes) && bookCheck(serverId, target.id) == BookCheck.Found
            if (failure != null && !madeAnyway) return fail(job, failure.toCopyFailure())
            job.stagingPath?.let { staged -> fetcher.delete(staged) }
            job = save(
                job.copy(uploadedFiles = index + 1, uploadUrl = null, uploadedBytes = null, stagingPath = null, downloadedBytes = null),
            )
        }
        if (job.state != CopyJobState.Linking) job = save(job.copy(state = CopyJobState.Linking))
        links.link(request.source, target).getOrElse { return fail(job, CopyJobFailure.LinkRefused) }
        if (audio) {
            uploader.saveDetails(serverId, target.id, request.title, request.authors)
                ?.let { return fail(job, CopyJobFailure.MetadataNotSaved) }
        }
        refresh(serverId)
        save(job.copy(state = CopyJobState.Done))
    }

    /** The target server's book list, so the new book shows up. A failure here is not the copy's. */
    private suspend fun refresh(serverId: String) {
        try {
            repositories.value.getBooksRepository(serverId)?.getBooks()?.first()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
        }
    }

    /**
     * Whether Storyteller has the book Parrot chose [uuid] for (`GET /api/v2/books/{uuid}`, never a
     * cached copy, E6). Asks at once and then with backoff (Storyteller made Q3's book 1 s after the
     * timeout) until it is there, for at most a minute in all (E4). Missing only when the last
     * answer was a definite 404; no answer is Unknown (E5).
     */
    private suspend fun bookCheck(serverId: String, uuid: String): BookCheck {
        var last = BookCheck.Unknown
        withTimeoutOrNull(BOOK_CHECK_TOTAL) {
            for (wait in BOOK_CHECK_DELAYS) {
                delay(wait)
                last = askForBook(serverId, uuid)
                if (last == BookCheck.Found) break
            }
        }
        return last
    }

    private suspend fun askForBook(serverId: String, uuid: String): BookCheck = try {
        val answer = withTimeoutOrNull(BOOK_CHECK_TIMEOUT) {
            repositories.value.getOriginalBooksRepository(serverId)?.fetchBookFromServer(uuid)
        }
        when {
            answer == null -> BookCheck.Unknown
            answer.isOk -> BookCheck.Found
            (answer.getError() as? AppError.ApiError)?.code == 404 -> BookCheck.Missing
            else -> BookCheck.Unknown
        }
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        BookCheck.Unknown
    }

    private enum class BookCheck { Found, Missing, Unknown }

    private suspend fun fail(job: CopyJob, failure: CopyJobFailure) = runner.fail(job, failure)

    private suspend fun save(job: CopyJob): CopyJob = runner.save(job)

    private fun now(): String = runner.now()

    private companion object {
        val BOOK_CHECK_TIMEOUT = 20.seconds
        val BOOK_CHECK_TOTAL = 60.seconds

        // Asks at 0, 1, 3, 7, 15, 30 and 59 s.
        val BOOK_CHECK_DELAYS = listOf(0, 1, 2, 4, 8, 15, 29).map { seconds -> seconds.seconds }
    }
}

private fun StorytellerUploadFailure.toCopyFailure(): CopyJobFailure = when (this) {
    StorytellerUploadFailure.NoPermission -> CopyJobFailure.NoPermission
    StorytellerUploadFailure.Offline -> CopyJobFailure.ServerOffline
    StorytellerUploadFailure.FileMissing -> CopyJobFailure.FileMissing
    StorytellerUploadFailure.Failed -> CopyJobFailure.UploadFailed
}
