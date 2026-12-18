package com.retro99.cloudaccount.domain

/** The downloaded book files on this device, as sign-out sees them. */
interface SignOutLibraryRepository {
    /** [keepEbooks]: the platform deletes a book's prepared audio with its EPUB (the web), so EPUBs stay. */
    suspend fun preview(keepEbooks: Boolean): SignOutLibraryPreview

    /**
     * Deletes the device copies that Parrot Cloud holds an identical file for, and nothing else.
     * Library rows, reading positions and unsynced changes stay. Returns how many copies went.
     */
    suspend fun removeCopiesSafeInCloud(keepEbooks: Boolean): Int
}

/** [removableCopies] are safe in Parrot Cloud; [keptCopies] exist only on this device and always stay. */
data class SignOutLibraryPreview(val removableCopies: Int = 0, val keptCopies: Int = 0)
