package com.retro99.books.data.source

import kotlinx.coroutines.sync.Mutex

/**
 * Held by an import while it looks for the book a file belongs to and writes it, and by the identity rename for
 * the whole of a rename, so a rename never runs between an import's lookup and its write (QA-BUG-0556).
 *
 * An object, not an injected singleton: Koin does not inject a constructor parameter that has a default value
 * (see BooksDataModule), so a defaulted `LibraryImportLock` parameter gave the importer and the reconciler one
 * lock each (found on Parrot_A, fix-batch-a D1).
 */
internal object LibraryImportLock {
    val mutex = Mutex()
}
