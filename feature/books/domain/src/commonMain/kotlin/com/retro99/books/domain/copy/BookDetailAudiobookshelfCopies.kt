package com.retro99.books.domain.copy

import com.retro99.server.api.AudiobookshelfBookUploader
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** [AudiobookshelfCopies] for book details: [AudiobookshelfCopyJobs] plus the profile's Audiobookshelf entries. */
@Single
class BookDetailAudiobookshelfCopies(
    private val jobs: AudiobookshelfCopyJobs,
    @Provided private val servers: ServerRegistry,
    @Provided private val uploader: AudiobookshelfBookUploader,
) : AudiobookshelfCopies {
    override fun observeJobs(): Flow<List<CopyJob>> = jobs.observeJobs()

    override fun observeTargets(): Flow<List<AudiobookshelfCopyTarget>> = servers.observeAuthenticatedServers().map { list ->
        list.filter { server -> server.type == ServerType.Audiobookshelf && server.enabled }
            .map { server -> AudiobookshelfCopyTarget(server.id, server.name) }
    }

    override fun observeRestarted(): Flow<Set<String>> = jobs.observeRestarted()

    override fun observeHeld(): Flow<Set<String>> = jobs.observeHeld()

    override suspend fun canUpload(serverId: String): Boolean? = when (uploader.addPermission(serverId)) {
        DetailsEditPermission.Allowed -> true
        DetailsEditPermission.Missing -> false
        DetailsEditPermission.Unknown -> null
    }

    override suspend fun start(request: CopyRequest, copyAnyway: Boolean): CopyStart = jobs.start(request, copyAnyway)

    override suspend fun cancel(jobId: String) = jobs.cancel(jobId)

    override suspend fun retry(jobId: String) = jobs.retry(jobId)

    override suspend fun dismiss(jobId: String) = jobs.dismiss(jobId)
}
