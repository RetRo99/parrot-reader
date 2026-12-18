package com.retro99.books.domain

/** The first lines of a book, as the setup's book card shows them (QA-BUG-2877). */
sealed interface BookExcerpt {
    /** The opening: [section] is the name of the part they come from (a chapter or story title), when the book names it. */
    data class Lines(val section: String?, val text: String) : BookExcerpt

    /** A PDF with no text on its first pages: scanned pages. */
    data object NoText : BookExcerpt
}

/** Reads the first lines of a book file on this device. */
interface BookExcerptReader {
    /** Null when this platform cannot read the text, or the file does not open: the card then shows no excerpt block. */
    suspend fun read(filePath: String, isPdf: Boolean): BookExcerpt?
}
