package com.retro99.epub.api

import com.retro99.base.result.AppResult

/**
 * Reads an EPUB's list of print pages: the EPUB 3 navigation document's `page-list`, or else
 * the EPUB 2 NCX `pageList`.
 */
interface EpubPageListReader {
    /** The book's page list (empty when it has none); an error when the file can't be read. */
    suspend fun readPageList(filePath: String): AppResult<EpubPageList>
}

data class EpubPageList(
    /** Reading-order resources, named like [EpubChapterText.href]. */
    val readingOrder: List<String>,
    /** Print pages in book order. */
    val pages: List<EpubPageTarget>,
    /** Whether the package is fixed layout (`rendition:layout` pre-paginated). */
    val fixedLayout: Boolean = false,
    /** The EPUB body landmark, when the publisher names one. */
    val bodyStartHref: String? = null,
)

data class EpubPageTarget(
    /** The page's printed label, such as "23" or "xiv". */
    val label: String,
    /** The resource the page starts in, named like [EpubChapterText.href]. */
    val href: String,
    /** The id of the element the page starts at; null when it starts with the resource. */
    val fragment: String?,
)
