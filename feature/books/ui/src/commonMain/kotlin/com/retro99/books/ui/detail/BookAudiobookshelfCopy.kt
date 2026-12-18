package com.retro99.books.ui.detail

import com.retro99.books.domain.copy.AudiobookshelfCopyTarget
import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.server.api.ServerType

private val AUDIOBOOKSHELF = ServerType.Audiobookshelf.displayName

/** The Audiobookshelf rows of "Copy to…" for an EPUB of [sizeBytes] (R3 D5, D6). */
internal fun audiobookshelfRows(
    targets: List<AudiobookshelfCopyTarget>,
    linkedCopies: List<LinkedCopyUiModel>,
    sizeBytes: Long?,
    canUpload: Map<String, Boolean?>,
    requestBodyCap: Long?,
): List<CopyServerTarget> {
    val linked = linkedCopies.firstOrNull { copy -> CopyKey.parse(copy.key)?.source == CopySource.Audiobookshelf }
    return targets.map { target ->
        CopyServerTarget(
            serverId = target.serverId,
            name = if (targets.size > 1) "$AUDIOBOOKSHELF · ${target.name}" else AUDIOBOOKSHELF,
            sizeBytes = sizeBytes,
            status = when {
                linked?.serverId == target.serverId -> ServerTargetStatus.AlreadyThere(linked)
                canUpload[target.serverId] == false -> ServerTargetStatus.NoPermission
                requestBodyCap != null && sizeBytes != null && sizeBytes > requestBodyCap -> ServerTargetStatus.TooBigForWeb
                else -> ServerTargetStatus.Possible
            },
            kind = CopySource.Audiobookshelf,
        )
    }
}

/**
 * The row a copy to Audiobookshelf shows in the locations card; null when it shows none.
 * "Not linked yet" goes once the book has an Audiobookshelf link ([linked]).
 */
internal fun audiobookshelfProgress(job: CopyJob, restarted: Boolean, linked: Boolean): CopyProgress? = when (job.state) {
    CopyJobState.Queued, CopyJobState.Importing -> CopyProgress(job.jobId, CopyStage.Waiting)
    CopyJobState.Downloading -> CopyProgress(job.jobId, CopyStage.Getting)
    CopyJobState.Uploading -> CopyProgress(
        job.jobId, CopyStage.Sending, sentBytes = job.uploadedBytes ?: 0, totalBytes = job.request.sizeBytes, restarted = restarted,
    )
    CopyJobState.Linking -> CopyProgress(job.jobId, CopyStage.WaitingForTarget)
    CopyJobState.Failed -> CopyProgress(job.jobId, CopyStage.Failed, failure = job.failure)
    CopyJobState.Done -> CopyProgress(job.jobId, CopyStage.NotLinked).takeIf { job.targetKey == null && !linked }
    // Only a copy whose request had started may have left a folder (D7).
    CopyJobState.Cancelled -> CopyProgress(job.jobId, CopyStage.Cancelled).takeIf { job.uploadUrl != null }
}?.copy(targetKind = AUDIOBOOKSHELF)
