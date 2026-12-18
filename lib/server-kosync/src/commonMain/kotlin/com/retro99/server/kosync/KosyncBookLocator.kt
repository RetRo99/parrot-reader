package com.retro99.server.kosync

/** A book on this device with the KOReader document id of its original file. */
data class KosyncLocatedBook(val documentId: String, val book: KosyncBook)

/**
 * Finds the original file of a Parrot book, whatever source it came from (local import, Storyteller, Audiobookshelf,
 * Dropbox, OPDS, Parrot Cloud copy), and its document id. Implemented where the library and the reader cache are known.
 */
fun interface KosyncConvertedBooks {
    /** True for an EPUB that Parrot made from a MOBI or AZW3: KOReader has the original, so the ids never match. */
    suspend fun isConverted(bookUuid: String): Boolean
}

fun interface KosyncBookLocator {
    /** Null for a book with no EPUB or PDF file on this device (audiobook, comic, cloud only, unreadable). */
    suspend fun locate(bookUuid: String): KosyncLocatedBook?
}
