package com.retro99.epub.api

import com.retro99.base.result.AppResult

/** The web reader's view of an EPUB, read from the packed file (book-import.mjs keeps what it gets). */
interface EpubWebManifestReader {
    /**
     * JSON `{ "manifest": <Readium web publication manifest>, "types": { <zip path>: <media type> } }`:
     * reading order, resources, table of contents, layout and metadata as the phones' Readium
     * reads them; an error when the file can't be read or is no EPUB.
     */
    suspend fun readWebManifest(filePath: String): AppResult<String>

    /** The package's `dc:language`, or null when it names none; an error when the file can't be read or is no EPUB. Reads the package document only. */
    suspend fun readLanguage(filePath: String): AppResult<String?>
}
