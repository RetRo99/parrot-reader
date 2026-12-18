package com.retro99.books.domain

/**
 * Where a library audiobook (a folder of tracks) stands with Parrot Cloud, for the backup and
 * restore rows (LA4 draws them). Track numbers count from 1, as the user reads them.
 */
sealed interface LibraryAudiobookCloudState {
    data object NotInCloud : LibraryAudiobookCloudState

    /** Track [track] of [trackCount] is going up; the bytes are the whole book's. */
    data class Uploading(
        val track: Int,
        val trackCount: Int,
        val bytesTransferred: Long,
        val totalBytes: Long,
    ) : LibraryAudiobookCloudState

    /** Stopped part-way (space taken by another device, or a refusal): Resume or Remove. */
    data class PartlyInCloud(val tracksInCloud: Int, val trackCount: Int) : LibraryAudiobookCloudState

    /** Refused before anything went up; the book stays on this device. */
    data class NotEnoughSpace(val neededBytes: Long, val freeBytes: Long) : LibraryAudiobookCloudState

    data class Downloading(
        val track: Int,
        val trackCount: Int,
        val bytesTransferred: Long,
        val totalBytes: Long,
    ) : LibraryAudiobookCloudState

    /** A restore stopped part-way: the tracks it has stay, downloading again continues. */
    data class PartlyOnDevice(val tracksOnDevice: Int, val trackCount: Int) : LibraryAudiobookCloudState

    data class InCloud(val trackCount: Int, val totalBytes: Long) : LibraryAudiobookCloudState
}

/** The whole audiobook was refused before any track went up: it needs more than is free. */
class ParrotCloudSpaceRefusedException(
    val neededBytes: Long,
    val freeBytes: Long,
) : BookFileTransferRejectedException("quota_exceeded")
