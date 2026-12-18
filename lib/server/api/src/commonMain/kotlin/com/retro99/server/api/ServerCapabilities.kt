package com.retro99.server.api

/**
 * Describes what features a server type supports.
 * Used to conditionally show/hide UI features.
 */
data class ServerCapabilities(
    val supportsEbooks: Boolean,
    val supportsAudiobooks: Boolean,
    val supportsReadAloud: Boolean,
    val supportsReadingProgress: Boolean,
    val supportsCollections: Boolean,
    val supportsSeries: Boolean,
    val supportsSearch: Boolean,
    val supportsUserLibrary: Boolean,
    val supportsBookUpload: Boolean = false,
    val supportsBookDownload: Boolean = false,
    val supportsBookDeletion: Boolean = false,
    val supportsAutomaticSync: Boolean = false,
    val supportsOfflineMutationQueue: Boolean = false,
    val supportsCloudFileStatus: Boolean = false,
    val supportsCatalogueBrowsing: Boolean = false,
    val contributesToLibrary: Boolean = true,
    val supportsReaderRepository: Boolean = true,
)

fun ServerType.getCapabilities(): ServerCapabilities = when (this) {
    ServerType.Opds, ServerType.Webdav -> ServerCapabilities(
        supportsEbooks = false,
        supportsAudiobooks = false,
        supportsReadAloud = false,
        supportsReadingProgress = false,
        supportsCollections = false,
        supportsSeries = false,
        supportsSearch = false,
        supportsUserLibrary = false,
        supportsCatalogueBrowsing = true,
        contributesToLibrary = false,
        supportsReaderRepository = false,
    )
    ServerType.Storyteller -> ServerCapabilities(
        supportsEbooks = true,
        supportsAudiobooks = true,
        supportsReadAloud = true,
        supportsReadingProgress = true,
        supportsCollections = true,
        supportsSeries = true,
        supportsSearch = true,
        supportsUserLibrary = true,
    )
    ServerType.Audiobookshelf -> ServerCapabilities(
        supportsEbooks = true,
        supportsAudiobooks = true,
        supportsReadAloud = false,
        supportsReadingProgress = true,
        supportsCollections = true,
        supportsSeries = true,
        supportsSearch = true,
        supportsUserLibrary = true,
    )
    // A read-only ebook library: the shelf is a folder, nothing is written back.
    ServerType.Dropbox -> ServerCapabilities(
        supportsEbooks = true,
        supportsAudiobooks = false,
        supportsReadAloud = false,
        supportsReadingProgress = true,
        supportsCollections = false,
        supportsSeries = false,
        supportsSearch = true,
        supportsUserLibrary = false,
    )
    ServerType.Local -> ServerCapabilities(
        supportsEbooks = true,
        supportsAudiobooks = false,
        supportsReadAloud = false,
        supportsReadingProgress = true,
        supportsCollections = false,
        supportsSeries = false,
        supportsSearch = true,
        supportsUserLibrary = false,
    )
    // Reading places only: it holds no books, so no list, shelf or repository is built for it.
    ServerType.Kosync -> ServerCapabilities(
        supportsEbooks = false,
        supportsAudiobooks = false,
        supportsReadAloud = false,
        supportsReadingProgress = true,
        supportsCollections = false,
        supportsSeries = false,
        supportsSearch = false,
        supportsUserLibrary = false,
        contributesToLibrary = false,
        supportsReaderRepository = false,
    )
    ServerType.ParrotCloud -> ServerCapabilities(
        supportsEbooks = true,
        supportsAudiobooks = false,
        supportsReadAloud = false,
        supportsReadingProgress = true,
        supportsCollections = false,
        supportsSeries = false,
        supportsSearch = true,
        supportsUserLibrary = true,
        supportsAutomaticSync = true,
        supportsOfflineMutationQueue = true,
        supportsCloudFileStatus = true,
        supportsBookDeletion = true,
    )
}

fun ServerType.isManaged(): Boolean {
    return this == ServerType.Local || this == ServerType.ParrotCloud
}
