package com.retro99.base.book

/**
 * What Parrot Cloud may be told about a book. A Dropbox book's title, author, ISBN, file name and path never reach
 * Parrot Cloud (migration 20261105000000, the privacy text): wherever a payload names the book, it is built with these.
 * Every other book sends its real facts. The one placeholder is shared by every path, the library twin of a Dropbox copy
 * included.
 */
object CloudBookIdentity {
    const val DROPBOX_TITLE = "Dropbox book"

    fun title(realTitle: String, dropbox: Boolean): String = if (dropbox) DROPBOX_TITLE else realTitle

    /** A Dropbox book has no author, ISBN or file name on Parrot Cloud, so the same goes for each of them. */
    fun <T : Any> detail(real: T?, dropbox: Boolean): T? = if (dropbox) null else real
}
