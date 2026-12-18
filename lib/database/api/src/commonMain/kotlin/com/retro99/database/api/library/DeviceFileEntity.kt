package com.retro99.database.api.library

/** One copy of a library book on this device, keyed by (book, media type). */
data class DeviceFileEntity(
    val libraryBookId: String,
    val mediaType: String,
    val filePath: String,
    val fileSize: Long,
    val contentHash: String?,
    val contentHashAlgorithm: String?,
    val origin: String,
    val addedAt: String,
    /** Book kind value ('epub', 'pdf', 'cbz'). Null on write keeps the stored kind; null on read means EPUB. */
    val kind: String? = null,
) {
    companion object {
        const val ORIGIN_IMPORT = "import"
        const val ORIGIN_CLOUD_DOWNLOAD = "cloud_download"
        const val ORIGIN_CATALOGUE_DOWNLOAD = "catalogue_download"
        /** Downloaded from a library server that was then removed (QA-BUG-0187). Never uploaded by itself. */
        const val ORIGIN_SERVER_DOWNLOAD = "server_download"
    }
}
