package com.retro99.server.api

/** A single local or remote resource belonging to a book. */
data class MediaResource(
    val mediaType: String,
    val localPath: String? = null,
    val remoteAvailability: RemoteFileAvailability = RemoteFileAvailability.None,
    val size: Long? = null,
    val contentHash: String? = null,
    val contentHashAlgorithm: String? = null,
    val localOrigin: String? = null,
    val cloudBookFileId: String? = null,
    /** This device had a copy, but its file is gone (a restore brings back the rows, not the files). */
    val localFileMissing: Boolean = false,
    /** The device copy's book kind ('epub', 'pdf', 'cbz'); null reads as EPUB. */
    val kind: String? = null,
)
