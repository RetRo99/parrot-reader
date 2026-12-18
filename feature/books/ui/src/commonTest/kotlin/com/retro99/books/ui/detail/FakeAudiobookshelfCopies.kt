package com.retro99.books.ui.detail

import com.retro99.books.domain.copy.AudiobookshelfCopies
import com.retro99.books.domain.copy.AudiobookshelfCopyTarget
import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.copy.CopyStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Book details' [AudiobookshelfCopies], recording what the view models ask; no entries unless [targets] has some. */
internal class FakeAudiobookshelfCopies : AudiobookshelfCopies {
    val jobs = MutableStateFlow<List<CopyJob>>(emptyList())
    val targets = MutableStateFlow<List<AudiobookshelfCopyTarget>>(emptyList())
    val restarted = MutableStateFlow<Set<String>>(emptySet())
    val permissions = mutableMapOf<String, Boolean?>()
    var cap: Long? = null
    var startResult: CopyStart = CopyStart.Started("abs-job")
    val started = mutableListOf<Pair<CopyRequest, Boolean>>()
    val cancelled = mutableListOf<String>()
    val retried = mutableListOf<String>()
    val dismissed = mutableListOf<String>()

    override val requestBodyCap: Long? get() = cap
    override fun observeJobs(): Flow<List<CopyJob>> = jobs
    override fun observeTargets(): Flow<List<AudiobookshelfCopyTarget>> = targets
    override fun observeRestarted(): Flow<Set<String>> = restarted
    override suspend fun canUpload(serverId: String): Boolean? = permissions.getOrElse(serverId) { true }

    override suspend fun start(request: CopyRequest, copyAnyway: Boolean): CopyStart {
        started += request to copyAnyway
        return startResult
    }

    override suspend fun cancel(jobId: String) {
        cancelled += jobId
    }

    override suspend fun retry(jobId: String) {
        retried += jobId
    }

    override suspend fun dismiss(jobId: String) {
        dismissed += jobId
    }
}
