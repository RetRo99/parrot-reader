package com.retro99.epub.api

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.map
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult

/**
 * Reads an EPUB's full spine, the way an EPUB CFI counts it: its `/6/N` step addresses every
 * `<itemref>` in `<spine>`, including `linear="no"` ones such as a cover or notes, which the
 * text reading order ([EpubTextReader]) leaves out.
 */
interface EpubSpineReader {
    /**
     * Every itemref's resource in spine order, named like [EpubChapterText.href] (its path
     * inside the archive); an error when the file can't be read.
     */
    suspend fun readSpineHrefs(filePath: String): AppResult<List<String>>

    /** The reading order: the spine without `linear="no"` items, named as [readSpineHrefs] names them. */
    suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>>

    /**
     * The reading order's files with their length as stored in the archive (compressed when deflated), which Readium
     * counts its positions from: one per 1024 bytes, at least one. A fixed-layout book gets length 0 for every file: Readium gives each such file one position. A file the archive does not hold is left out, as Readium
     * gives it no position. The default says it cannot tell.
     */
    suspend fun readReadingOrderEntryLengths(filePath: String): AppResult<List<Pair<String, Long>>> =
        Err(AppError.UnknownError(UnsupportedOperationException("entry lengths")))

    /**
     * Tells this file from another that took its place under the same path: its size and a hash of its first and last
     * 64 KiB, read without opening the archive's entries. The default says it cannot tell.
     */
    suspend fun readFileFingerprint(filePath: String): AppResult<String> =
        Err(AppError.UnknownError(UnsupportedOperationException("file fingerprint")))

    /** One chapter's XHTML as it is in the book; null when the archive has no such entry. */
    suspend fun readChapterSource(filePath: String, href: String): AppResult<String?>

    /** The first [maxBytes] bytes of [readChapterSource]'s XHTML, read without taking the rest of a large entry from the archive. */
    suspend fun readChapterSourcePrefix(filePath: String, href: String, maxBytes: Int): AppResult<String?> =
        readChapterSource(filePath, href).map { it?.take(maxBytes) }

    /**
     * The table of contents in book order, nested entries flattened: the EPUB 3 navigation
     * document's `toc`, else the EPUB 2 NCX `navMap`. Empty when the book has none.
     */
    suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>>
}

data class EpubTocEntry(
    /** The resource the entry points into, named as [EpubSpineReader.readSpineHrefs] names it (no fragment). */
    val href: String,
    val title: String,
)
