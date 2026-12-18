package com.retro99.books.data

import com.retro99.base.result.AppResult

/**
 * Service for extracting metadata from EPUB files.
 */
interface EpubMetadataExtractor {
    /**
     * Extracts metadata from an EPUB file.
     *
     * @param filePath The path to the EPUB file
     * @return The extracted metadata, or an error if extraction fails
     */
    suspend fun extractMetadata(filePath: String): AppResult<EpubMetadata>

    /**
     * A picture from the file at [filePath] (a comic's first page) as [EpubMetadata.coverBytes]
     * carries a cover on this platform: the bytes themselves, except on web (an address).
     */
    suspend fun coverFromPicture(filePath: String, picture: ByteArray): ByteArray = picture
}

