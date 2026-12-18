package com.retro99.reader.domain.model

/**
 * A book's length read from its file on this device, before the reader opens it: pages (exact
 * from the EPUB's printed page list, or [pagesEstimated] from its words) and a read-along's
 * narration time.
 */
data class BookFileLength(
    val pages: Int?,
    val pagesEstimated: Boolean,
    val audioDurationMs: Long?,
)
