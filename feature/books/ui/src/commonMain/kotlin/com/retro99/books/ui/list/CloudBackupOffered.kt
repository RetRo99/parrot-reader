package com.retro99.books.ui.list

/**
 * Whether the app offers to put books into Parrot Cloud at all: a linked, signed-in account, a
 * transfer engine that uploads, and the server's book-storage flag on (off is sync-only mode).
 */
internal fun cloudBackupOffered(
    parrotActive: Boolean,
    uploadsSupported: Boolean,
    bookStorageEnabled: Boolean,
): Boolean = parrotActive && uploadsSupported && bookStorageEnabled
