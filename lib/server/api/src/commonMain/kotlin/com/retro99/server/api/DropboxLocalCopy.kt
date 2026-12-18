package com.retro99.server.api

/**
 * This phone's own copy of a Dropbox book, or of the library twin made for one, by its book id (QA-BUG-0561). Parrot Cloud is
 * told only where a chapter sits in the reading order (`DropboxChapterRef`) and gets the placeholder title; this turns those back
 * into this copy's files and names. Every answer is null when the phone has no readable copy or does not know.
 */
interface DropboxLocalCopy {
    /** The copy's files in reading order, named as the reader's EPUB reading order names them (a comic: its pages). */
    suspend fun readingOrder(bookId: String): List<String>?

    /** The table-of-contents title of the chapter file [href]. */
    suspend fun chapterTitle(bookId: String, href: String): String?

    /** The ids of the elements of the chapter file [href], in document order; null when this phone cannot read it. */
    suspend fun elementIds(bookId: String, href: String): List<String>? = null

    /** The book's own title on this phone, and its author line. */
    suspend fun titleAndAuthor(bookId: String): Pair<String, String?>?
}
