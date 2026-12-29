package com.retro99.books.domain.copy

import com.github.michaelbull.result.getOrElse
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.BillingAnalyticsEvent
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedBookImportManager
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.usecase.StartBookFileUploadUseCase
import com.retro99.cloudaccount.domain.CloudStorageUsageRepository
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Copies one server book into Parrot Cloud: download, import as a library book, link
 * it to the source, then hand it to the existing backup. One copy runs at a time. See
 * `docs/cross-server-copy-job-plan.md`.
 */
@OptIn(ExperimentalUuidApi::class)
@Single
class ParrotCloudCopyJobs(
    @Provided private val jobs: CopyJobRepository,
    @Provided private val fetcher: CopySourceFetcher,
    @Provided private val importer: StagedBookImportManager,
    @Provided private val links: BookLinksRepository,
    private val startUpload: StartBookFileUploadUseCase,
    @Provided private val transferManager: BookFileTransferManager,
    @Provided private val attestations: UploadRightsAttestationRepository,
    @Provided private val storageUsage: CloudStorageUsageRepository,
    private val queue: CopyJobQueue,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val uploadRetryDelay: Duration = 10.seconds,
    private val uploadAttempts: Int = 12,
    @Provided private val analytics: Analytics? = null,
) : CopyJobs {
    private val runner = CopyJobRunner(
        target = CopySource.Library,
        jobs = jobs,
        fetcher = fetcher,
        links = links,
        queue = queue,
        scope = scope,
        clock = Clock.System,
        process = { job -> process(job); null },
    )

    override fun observeJobs(): Flow<List<CopyJob>> = jobs.observe()

    override fun observeHeld(): Flow<Set<String>> = queue.held

    override suspend fun start(request: CopyRequest): CopyStart {
        refusal(request)?.let { reason -> return CopyStart.Refused(reason) }
        // Duplicate rules 1-2: a link holds one library copy, so a linked source is done.
        runner.duplicate(request)?.let { duplicate -> return duplicate }
        val now = now()
        return runner.begin(CopyJob(jobId = Uuid.random().toString(), request = request, state = CopyJobState.Queued, createdAt = now, updatedAt = now))
    }

    override suspend fun cancel(jobId: String) {
        runner.stop(jobId)
        val job = jobs.get(jobId) ?: return
        // A failed copy is dropped too, with the file it kept for Try again.
        if (job.state == CopyJobState.Done || job.state == CopyJobState.Cancelled) return
        job.stagingPath?.let { path -> if (fetcher.exists(path)) fetcher.delete(path) }
        jobs.save(job.copy(state = CopyJobState.Cancelled, downloadedBytes = null, updatedAt = now()))
    }

    /** Runs a failed or cancelled copy again from what it already holds. */
    override suspend fun retry(jobId: String) = runner.retry(jobId)

    /** Picks up every copy a closed or crashed app left unfinished. */
    suspend fun recoverOnStart() {
        importer.settleInterruptedImports()
        runner.recoverOnStart()
    }

    /** Sign-out of everything: stops every copy, deletes the files they staged and forgets them all. */
    suspend fun clearAll() = runner.clearAll()

    /** Sign-out of one server: stops and forgets the copies into Parrot Cloud that read from it. */
    suspend fun clearServer(serverId: String) = runner.clearServer(serverId)

    private suspend fun refusal(request: CopyRequest): CopyRefusal? = when {
        request.source.source == CopySource.Library -> CopyRefusal.SameSource
        request.mediaType != BookType.EBOOK.value && request.mediaType != BookType.READALOUD.value ->
            CopyRefusal.AudiobookNotSupported
        !transferManager.supportsUpload(PARROT_CLOUD_SERVER_ID) -> CopyRefusal.ParrotCloudUnavailable
        attestations.requiresReattestation(request.localProfileId) -> CopyRefusal.RightsAttestationRequired
        else -> null
    }

    private suspend fun process(start: CopyJob) {
        var job = start
        val libraryKey = job.targetKey ?: run {
            val staging = job.stagingPath ?: fetcher.stagingPath(job.jobId)
            if (job.downloadedBytes == null || !fetcher.exists(staging)) {
                job.request.sizeBytes?.let { size -> quotaFailure(size)?.let { failure -> return fail(job, failure) } }
                job = save(job.copy(state = CopyJobState.Downloading, stagingPath = staging, downloadedBytes = null))
                val size = fetcher.fetch(job.request, staging).getOrElse { return fail(job, CopyJobFailure.DownloadFailed) }
                if (job.request.sizeBytes == null) quotaFailure(size)?.let { failure -> return fail(job, failure) }
                job = save(job.copy(downloadedBytes = size))
            }
            job = save(job.copy(state = CopyJobState.Importing))
            val imported = importer.importStagedEpub(StagedBookFile(staging, BookFileOrigin.Import))
                .getOrElse { return fail(job, CopyJobFailure.ImportFailed) }
            val key = CopyKey(CopySource.Library, imported.libraryBookId)
            job = save(job.copy(state = CopyJobState.Linking, targetKey = key, targetMediaType = imported.mediaType))
            key
        }
        if (job.state != CopyJobState.Linking) job = save(job.copy(state = CopyJobState.Linking))
        links.link(job.request.source, libraryKey).getOrElse { return fail(job, CopyJobFailure.LinkRefused) }
        job = save(job.copy(state = CopyJobState.Uploading))
        upload(job, libraryKey.id)
    }

    /**
     * Hands the book to the existing backup. A just-imported book's details reach Parrot
     * Cloud with the next sync, and the engine takes no file before that, so this waits.
     * After [uploadAttempts] the job stays [CopyJobState.Uploading] for the next start.
     */
    private suspend fun upload(job: CopyJob, libraryBookId: String) {
        repeat(uploadAttempts) { attempt ->
            if (attestations.requiresReattestation(job.request.localProfileId)) {
                return fail(job, CopyJobFailure.RightsAttestationRequired)
            }
            try {
                val transferId = startUpload(
                    serverId = PARROT_CLOUD_SERVER_ID,
                    libraryBookId = libraryBookId,
                    mediaType = job.targetMediaType ?: job.request.mediaType,
                    localProfileId = job.request.localProfileId,
                )
                save(job.copy(state = CopyJobState.Done, transferId = transferId))
                return
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: BookFileTransferRejectedException) {
                return fail(job, CopyJobFailure.UploadRejected)
            } catch (_: Exception) {
                // Metadata not synced yet, or Parrot Cloud not reachable: try again.
            }
            if (attempt < uploadAttempts - 1) delay(uploadRetryDelay)
        }
    }

    /** Checked before downloading, so a book that cannot fit fails early (default quota 25 MiB). */
    private suspend fun quotaFailure(sizeBytes: Long): CopyJobFailure? {
        val usage = try {
            storageUsage.getStorageUsage()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            return CopyJobFailure.ParrotCloudUnreachable
        }
        return if (sizeBytes > usage.availableBytes) CopyJobFailure.OutOfParrotCloudSpace else null
    }

    private suspend fun fail(job: CopyJob, failure: CopyJobFailure) {
        if (failure == CopyJobFailure.OutOfParrotCloudSpace) {
            analytics?.logEvent(BillingAnalyticsEvent.LimitReached(BillingAnalyticsEvent.LimitReached.CLOUD_STORAGE))
        }
        runner.fail(job, failure)
    }

    private suspend fun save(job: CopyJob): CopyJob = runner.save(job)

    private fun now(): String = runner.now()
}
