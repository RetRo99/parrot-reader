package com.retro99.database.implementation.dao.library

import co.touchlab.kermit.Logger
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.database.implementation.AppDatabase

/**
 * The one rule for a write keyed by a library book id, for a reader that stays open across a rename, a merge or a delete
 * (QA-BUG-1109, 1110). The book row is there, or the id never was a library book (a Dropbox or Audiobookshelf key): write
 * as asked. The row is gone and a redirect names a live book: the id it became. Gone with no live target, or deleted by the
 * library (its row is a tombstone, or the redirect's target is): null, the write is dropped.
 */
internal fun AppDatabase.bookWriteTarget(bookId: String): String? {
    val redirects = LibraryBookRedirects.snapshot()
    val into = redirects.target(bookId)
    // Nothing moved or deleted: the answer is the id whether or not its row exists, so a plain write reads nothing first
    // (a read before the write upgrades the lock, and concurrent writers on the file database then hit SQLITE_BUSY).
    if (into == null && !redirects.wasDeleted(bookId)) return bookId
    val row = libraryBookQueries.getLibraryBookById(bookId).executeAsOneOrNull()
    if (row != null) {
        if (row.deleted_at == null) return bookId
        Logger.w { "Dropped a write for a book the library deleted" }
        return null
    }
    if (into != null) {
        val target = libraryBookQueries.getLibraryBookById(into).executeAsOneOrNull()
        if (target != null && target.deleted_at == null) return into
        Logger.w { "Dropped a write for a book that was renamed and then deleted" }
        return null
    }
    Logger.w { "Dropped a write for a book the library deleted" }
    return null
}

/**
 * [write] under [bookId], for a writer that also builds keys or outbox rows from the id. When the book was renamed away the
 * row is written as asked and then moved by the merge's own rules, which also rewrite the outbox rows naming the old id.
 */
internal fun AppDatabase.writeForBook(bookId: String, write: () -> Unit) {
    transaction {
        val into = bookWriteTarget(bookId) ?: return@transaction
        write()
        if (into != bookId) mergeLibraryBookRows(bookId, into)
    }
}

private const val LIBRARY_KEY_PREFIX = "library:"

/**
 * A copy job's key after a rename: "library:<new id>". A job outlives its book, so for a deleted book (or a key that never was
 * a library book) the key stays as asked and the job can still end; dropping its writes left it Running for ever (QA-BUG-1117).
 */
internal fun AppDatabase.copyJobKey(key: String?): String? {
    if (key == null || !key.startsWith(LIBRARY_KEY_PREFIX)) return key
    val into = bookWriteTarget(key.removePrefix(LIBRARY_KEY_PREFIX)) ?: return key
    return LIBRARY_KEY_PREFIX + into
}

/** [writeForBook] for a "library:<id>" key; any other key (or none) is written as asked. */
internal fun AppDatabase.writeForLibraryKey(key: String?, write: () -> Unit) {
    if (key == null || !key.startsWith(LIBRARY_KEY_PREFIX)) write() else writeForBook(key.removePrefix(LIBRARY_KEY_PREFIX), write)
}
