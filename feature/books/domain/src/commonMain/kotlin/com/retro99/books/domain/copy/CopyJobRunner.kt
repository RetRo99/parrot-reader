package com.retro99.books.domain.copy

import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.usecase.downloadFromParrotCloud
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * What the copies to Parrot Cloud, Storyteller and Audiobookshelf share: the running jobs on
 * [CopyJobQueue], duplicate rules 1-2, retry, restart recovery and sign-out. Each target keeps
 * only its own [process]. A job [process] returns goes on outside the queue in [outsideQueue]
 * (Audiobookshelf's wait for the new item, F1), as does a job saved in that state.
 */
internal class CopyJobRunner(
    private val target: CopySource,
    private val jobs: CopyJobRepository,
    private val fetcher: CopySourceFetcher,
    private val links: BookLinksRepository,
    private val queue: CopyJobQueue,
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val process: suspend (CopyJob) -> CopyJob?,
    private val outsideQueue: Pair<CopyJobState, suspend (CopyJob) -> Unit>? = null,
) {
    private val runningLock = Mutex()
    private val running = mutableMapOf<String, Job>()

    /** Rules 1-2: a link holds one copy on [target], and a copy already running is that one. */
    suspend fun duplicate(request: CopyRequest): CopyStart? {
        links.observeLinks().first()
            .firstOrNull { link -> request.source in link.members }
            ?.members?.firstOrNull { key -> key.source == target }
            ?.let { linked -> return CopyStart.AlreadyLinked(linked) }
        return jobs.unfinished().firstOrNull { job -> job.request.source == request.source && job.request.target == target }
            ?.let { running -> CopyStart.Started(running.jobId) }
    }

    suspend fun begin(job: CopyJob): CopyStart {
        jobs.save(job)
        launch(job)
        return CopyStart.Started(job.jobId)
    }

    /** Stops the job's coroutine, if it runs, and waits until it has. */
    suspend fun stop(jobId: String) {
        runningLock.withLock { running.remove(jobId) }?.cancelAndJoin()
    }

    /** Runs a failed or cancelled copy again from what it already holds. */
    suspend fun retry(jobId: String) {
        val job = jobs.get(jobId) ?: return
        if (job.state != CopyJobState.Failed && job.state != CopyJobState.Cancelled) return
        val queued = job.copy(state = CopyJobState.Queued, failure = null, updatedAt = now())
        jobs.save(queued)
        launch(queued)
    }

    /** Picks up every copy to [target] a closed or crashed app left unfinished. */
    suspend fun recoverOnStart() {
        jobs.unfinished().filter { job -> job.request.target == target }.forEach { job -> launch(job) }
    }

    /** Sign-out of everything: stops every copy to [target], then deletes every staged file and every job. */
    suspend fun clearAll() {
        runningLock.withLock { running.values.toList().also { running.clear() } }.forEach { job -> job.cancelAndJoin() }
        jobs.observe().first().forEach { job -> deleteStaged(job) }
        jobs.deleteAll()
    }

    /** Signing out of one server: the same for the copies to [target] that read from or write to it. */
    suspend fun clearServer(serverId: String) {
        val gone = jobs.observe().first().filter { job ->
            job.request.target == target && (job.request.sourceServerId == serverId || job.request.targetServerId == serverId)
        }
        gone.forEach { job -> stop(job.jobId) }
        forget(gone)
    }

    private suspend fun forget(gone: List<CopyJob>) {
        gone.forEach { job ->
            deleteStaged(job)
            jobs.delete(job.jobId)
        }
    }

    private suspend fun deleteStaged(job: CopyJob) {
        job.stagingPath?.let { path -> if (fetcher.exists(path)) fetcher.delete(path) }
    }

    private suspend fun launch(queued: CopyJob) {
        val jobId = queued.jobId
        runningLock.withLock {
            if (running[jobId]?.isActive == true) return
            running[jobId] = if (outsideQueue != null && queued.state == outsideQueue.first) {
                scope.launch { outsideQueue.second(queued) }
            } else {
                queue.launch(scope, queued) {
                    val next = jobs.get(jobId)?.takeUnless { job -> job.state.isFinished }?.let { job -> process(job) }
                    if (next != null && outsideQueue != null) {
                        runningLock.withLock { if (jobId in running) running[jobId] = scope.launch { outsideQueue.second(next) } }
                    }
                }
            }
        }
    }

    suspend fun save(job: CopyJob): CopyJob = job.copy(updatedAt = now()).also { updated -> jobs.save(updated) }

    suspend fun fail(job: CopyJob, failure: CopyJobFailure) {
        save(job.copy(state = CopyJobState.Failed, failure = failure))
    }

    fun now(): String = clock.now().toString()
}

private val COPY_DOWNLOAD_NO_PROGRESS_LIMIT = 10.minutes

/** The library book's device file; a book only in Parrot Cloud is downloaded first. Null: the job failed. */
internal suspend fun CopyJobRunner.libraryFile(job: CopyJob, libraryFiles: LibraryCopyFiles, transferManager: BookFileTransferManager): String? {
    val bookId = job.request.source.id
    val mediaType = job.request.mediaType
    libraryFiles.deviceFile(bookId, mediaType)?.let { path -> return path }
    val downloading = save(job.copy(state = CopyJobState.Downloading))
    // Longer than the reader's 30 s: a copy runs in the background, but one stuck offline or in
    // retries must not hold its queue slot on "Downloading" for good.
    if (!transferManager.downloadFromParrotCloud(bookId, mediaType, noProgressLimit = COPY_DOWNLOAD_NO_PROGRESS_LIMIT)) {
        fail(downloading, CopyJobFailure.DownloadFailed)
        return null
    }
    return libraryFiles.deviceFile(bookId, mediaType) ?: run { fail(downloading, CopyJobFailure.FileMissing); null }
}
