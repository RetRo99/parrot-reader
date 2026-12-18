package com.retro99.books.domain.copy

/** Where a library book's file is on this device, for copying it to another server. */
interface LibraryCopyFiles {
    /** The path of [libraryBookId]'s [mediaType] file, or null when it is not on this device. */
    suspend fun deviceFile(libraryBookId: String, mediaType: String): String?
}
