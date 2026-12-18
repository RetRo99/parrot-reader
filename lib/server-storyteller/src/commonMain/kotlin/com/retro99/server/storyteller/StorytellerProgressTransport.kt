package com.retro99.server.storyteller

import com.github.michaelbull.result.fold
import com.github.michaelbull.result.get
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.storyteller.model.StorytellerAudioTrackApiModel
import com.retro99.server.storyteller.model.StorytellerAudiobookManifestApiModel
import com.retro99.server.storyteller.model.StorytellerPositionApiModel
import com.retro99.server.storyteller.model.toStorytellerApiModel
import com.retro99.sync.domain.ProgressChangePage
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSyncTransport
import com.retro99.sync.domain.ProgressTransportCapabilities
import com.retro99.sync.domain.RemoteProgressSnapshot
import retro99.network.api.get
import retro99.network.api.post
import kotlin.math.roundToLong

/** Milliseconds as seconds the way JavaScript prints them: 40000 → "40", 40500 → "40.5". */
private fun Long.toSecondsText(): String = (this / 1000.0).toString().removeSuffix(".0")

/**
 * Storyteller's progress-only transport.
 *
 * The v2 positions endpoint exposes absolute snapshots, but no opaque
 * revision, change feed, or idempotency token. The shared engine must not
 * infer those capabilities from the endpoint shape.
 */
class StorytellerProgressTransport(
    private val networkClient: ServerNetworkClient,
) : ProgressSyncTransport {

    override val capabilities = ProgressTransportCapabilities(
        supportsBatching = false,
        maxBatchSize = 1,
        supportsConditionalWrites = false,
        supportsIdempotency = false,
        supportsChangeFeed = false,
        supportsRemoteFetch = true,
    )

    override suspend fun fetchProgress(
        remoteBookIds: Set<String>,
    ): Map<String, RemoteProgressSnapshot> {
        return remoteBookIds.mapNotNull { remoteBookId ->
            val result: AppResult<StorytellerPositionApiModel?> = networkClient
                .get(path = "/api/v2/books/$remoteBookId/positions")
            result.fold(
                success = { apiModel ->
                    if (apiModel == null) {
                        null
                    } else {
                        remoteBookId to apiModel.withParrotAudiobookPlace(remoteBookId).toRemoteProgressSnapshot(
                            remoteBookId = remoteBookId,
                            serverId = networkClient.serverId,
                        )
                    }
                },
                failure = { error ->
                    // Storyteller answers 404 "No position found" until a book's first position is written.
                    if (error is AppError.ApiError && error.code == HTTP_NOT_FOUND) {
                        null
                    } else {
                        throw IllegalStateException("Storyteller progress fetch failed: $error")
                    }
                },
            )
        }.toMap()
    }

    override suspend fun fetchChanges(cursor: String?, limit: Int): ProgressChangePage {
        throw UnsupportedOperationException(
            "Storyteller does not expose a progress change feed",
        )
    }

    override suspend fun pushProgress(
        mutations: List<ProgressMutation>,
    ): List<ProgressPushResult> {
        return mutations.map { mutation ->
            val result: CompletableResult = networkClient.post(
                path = "/api/v2/books/${mutation.remoteBookId}/positions",
                body = mutation.toStorytellerServerPosition(networkClient.serverId)
                    .toStorytellerApiModel()
                    .withStorytellerAudioTrack(mutation.remoteBookId),
            )
            result.fold(
                success = {
                    ProgressPushResult.Accepted(
                        mutationId = mutation.mutationId,
                        version = null,
                    )
                },
                failure = { error ->
                    if (error is AppError.ApiError && error.code == HTTP_CONFLICT) {
                        conflictOf(mutation)
                    } else {
                        ProgressPushResult.Rejected(
                            mutationId = mutation.mutationId,
                            reason = error.toString(),
                        )
                    }
                },
            )
        }
    }

    /**
     * Storyteller answers 409 when it already holds a position with a newer timestamp. That
     * is a conflict, not a failure to retry: take the server's position, which stops the
     * retries. If it can't be fetched, wait long before trying again.
     */
    private suspend fun conflictOf(mutation: ProgressMutation): ProgressPushResult {
        val current: AppResult<StorytellerPositionApiModel?> = networkClient
            .get(path = "/api/v2/books/${mutation.remoteBookId}/positions")
        val remote = current.get()?.toRemoteProgressSnapshot(
            remoteBookId = mutation.remoteBookId,
            serverId = networkClient.serverId,
        )
        return if (remote != null) {
            ProgressPushResult.Conflict(mutationId = mutation.mutationId, remote = remote)
        } else {
            ProgressPushResult.Rejected(
                mutationId = mutation.mutationId,
                reason = "Storyteller holds a newer position, which could not be fetched",
                retryAfterMillis = CONFLICT_RETRY_AFTER_MILLIS,
            )
        }
    }

    /**
     * The player saves an audiobook place as track index and offset, without a href. Storyteller's
     * apps find the track by its href in the audiobook manifest and seek to the `t=` fragment
     * (BookService.getAudiobookLocator), so both are added; Parrot's own fields stay.
     * Without the manifest, or when its tracks don't match Parrot's (one m4b file), it goes as before.
     */
    private suspend fun StorytellerPositionApiModel.withStorytellerAudioTrack(
        bookId: String,
    ): StorytellerPositionApiModel {
        val locations = locator?.locations ?: return this
        if (locator.href != null) return this
        val trackIndex = locations.chapterIndex ?: return this
        val offsetMs = locations.audioTimestampMs ?: return this
        val tracks = audioTracks(bookId)?.takeIf { tracks -> tracks.size == locations.totalChapters }
        val track = tracks?.getOrNull(trackIndex) ?: return this
        return copy(
            locator = locator.copy(
                href = track.href,
                type = track.type,
                locations = locations.copy(fragments = listOf("t=${offsetMs.toSecondsText()}")),
            ),
        )
    }

    /**
     * An audio place read back in the shape the player writes (no href), so Parrot's own write is
     * the same place again. One written by Storyteller's apps gets its track index from the href
     * and its offset from the `t=` fragment.
     */
    private suspend fun StorytellerPositionApiModel.withParrotAudiobookPlace(
        bookId: String,
    ): StorytellerPositionApiModel {
        val audio = locator?.takeIf { locator -> locator.type?.startsWith("audio/") == true } ?: return this
        val locations = audio.locations ?: return this
        val place = if (locations.chapterIndex != null && locations.audioTimestampMs != null) {
            locations
        } else {
            val offsetMs = locations.fragments.orEmpty()
                .firstNotNullOfOrNull { fragment -> fragment.removePrefix("t=").takeIf { fragment.startsWith("t=") } }
                ?.toDoubleOrNull()
                ?.let { seconds -> (seconds * 1000).roundToLong() }
                ?: return this
            val trackIndex = audioTracks(bookId)
                ?.indexOfFirst { track -> track.href == audio.href }
                ?.takeIf { index -> index >= 0 }
                ?: return this
            locations.copy(chapterIndex = trackIndex, audioTimestampMs = offsetMs)
        }
        return copy(locator = audio.copy(href = null, type = null, locations = place))
    }

    private suspend fun audioTracks(bookId: String): List<StorytellerAudioTrackApiModel>? {
        val manifest: AppResult<StorytellerAudiobookManifestApiModel?> = networkClient
            .get(path = "/api/v2/books/$bookId/listen/manifest.json")
        return manifest.get()?.readingOrder
    }

    companion object {
        private const val HTTP_CONFLICT = 409
        private const val HTTP_NOT_FOUND = 404

        /** How long a 409 waits when the server's position couldn't be fetched. */
        const val CONFLICT_RETRY_AFTER_MILLIS = 15L * 60 * 1000
    }
}
