package com.retro99.books.domain

import com.retro99.base.result.CompletableResult
import kotlinx.coroutines.flow.Flow

/** Changes to the copies of your library's books that live on this device. */
interface DeviceLibraryRepository {
    /** Deletes the book's device files and its library row. Parrot Cloud is not touched. */
    suspend fun deleteBookFromDevice(libraryBookId: String): CompletableResult

    /** Whether the account has this book (the server accepted it): its synced per-book settings then outlive a delete from this device. */
    suspend fun isInParrotCloud(libraryBookId: String): Boolean

    /** Marks the book's device files as imports, so a Parrot Cloud removal keeps them. */
    suspend fun keepDeviceFilesAsImports(libraryBookId: String): CompletableResult

    /**
     * The ids of every book in the library, also those the shelf hides for now (a Parrot Cloud
     * book while the cloud session is not active, one being re-uploaded): an id leaves only when
     * its book is deleted.
     */
    fun observeLibraryBookIds(): Flow<Set<String>>
}
