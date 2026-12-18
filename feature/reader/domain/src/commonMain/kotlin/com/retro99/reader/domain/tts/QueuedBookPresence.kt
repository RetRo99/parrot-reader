package com.retro99.reader.domain.tts

import kotlin.coroutines.cancellation.CancellationException
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.tts.TtsPreparationJobDatabase

/**
 * RA-42: whether a book with chapters in the read-aloud queue is still on this device. Queue
 * rows carry the reader's book uuid: a library book's (Parrot Cloud or an import) lives in
 * `library_books`, a server book's (Storyteller, Audiobookshelf) in `books` under its server.
 *
 * A soft-deleted library book is gone. Throws when the answer cannot be read (no profile
 * open, a database error); the caller then keeps the rows.
 */
suspend fun queuedBookOnDevice(
    libraryBooks: LibraryBooksDatabase,
    books: BooksDatabase,
    bookId: String,
    serverId: String?,
): Boolean {
    val libraryBook = libraryBooks.getLibraryBookById(bookId)
    if (libraryBook != null && libraryBook.deletedAt == null) return true
    val server = serverId?.takeIf(String::isNotBlank)
    return if (server != null) {
        books.getBookByServerAndUuid(server, bookId) != null
    } else {
        // No server on the row: any server's copy of the uuid keeps it.
        books.getBookByUuid(bookId) != null
    }
}

/**
 * RA-42: the queued books that have certainly left this device. A book whose presence cannot
 * be read for any of its rows is kept: a row too many is harmless, a lost one is not.
 */
suspend fun queuedBooksGone(
    jobs: TtsPreparationJobDatabase,
    onDevice: suspend (bookId: String, serverId: String?) -> Boolean,
): Set<String> = jobs.queue()
    .groupBy({ row -> row.bookId }, { row -> row.serverId })
    .filter { (bookId, serverIds) ->
        serverIds.distinct().all { serverId ->
            try {
                !onDevice(bookId, serverId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }
    .keys
