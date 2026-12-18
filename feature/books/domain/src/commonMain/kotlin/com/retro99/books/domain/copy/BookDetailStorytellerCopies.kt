package com.retro99.books.domain.copy

import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.StorytellerBookUploader
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** [StorytellerCopies] for book details: [StorytellerCopyJobs] plus the profile's Storyteller entries. */
@Single
class BookDetailStorytellerCopies(
    private val jobs: StorytellerCopyJobs,
    @Provided private val servers: ServerRegistry,
    @Provided private val uploader: StorytellerBookUploader,
) : StorytellerCopies {
    override fun observeJobs(): Flow<List<CopyJob>> = jobs.observeJobs()

    override fun observeTargets(): Flow<List<StorytellerCopyTarget>> = servers.observeAuthenticatedServers().map { list ->
        list.filter { server -> server.type == ServerType.Storyteller && server.enabled }
            .map { server -> StorytellerCopyTarget(server.id, server.name) }
    }

    override fun observeResumed(): Flow<Set<String>> = jobs.observeResumed()

    override fun observeHeld(): Flow<Set<String>> = jobs.observeHeld()

    override suspend fun canAddBooks(serverId: String): Boolean? = when (uploader.addPermission(serverId)) {
        DetailsEditPermission.Allowed -> true
        DetailsEditPermission.Missing -> false
        DetailsEditPermission.Unknown -> null
    }

    override suspend fun start(request: CopyRequest, copyAnyway: Boolean): CopyStart = jobs.start(request, copyAnyway)

    override suspend fun cancel(jobId: String) = jobs.cancel(jobId)

    override suspend fun retry(jobId: String) = jobs.retry(jobId)
}
