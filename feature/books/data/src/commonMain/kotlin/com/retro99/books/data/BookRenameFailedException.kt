package com.retro99.books.data

/** [LibraryIdentityReconciler.reconcile] renamed every book it could; these ones failed and are tried again next pass. */
internal class BookRenameFailedException(val bookIds: List<String>, cause: Throwable?) :
    Exception("Could not rename ${bookIds.size} book(s) to the id their file names: ${bookIds.joinToString()}", cause)
