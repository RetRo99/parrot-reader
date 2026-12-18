package com.retro99.database.api.library

import com.retro99.database.api.sync.SyncOutboxEntry

interface LibraryBookMergeDatabase {
    /**
     * Moves everything that belongs to [fromId] onto [intoId] and deletes [fromId],
     * in one transaction. Used when Parrot Cloud reports that [fromId] duplicates [intoId].
     *
     * @return paths of device files that became redundant. Delete them after this returns.
     */
    suspend fun mergeLibraryBook(fromId: String, intoId: String): List<String>

    /**
     * Gives the book [fromId] the id [intoId] in one transaction: everything keyed by the old id moves,
     * and [firstUpsert] queues the book as new to the server. When [intoId] already exists this is
     * [mergeLibraryBook] and nothing is queued.
     *
     * @return paths of device files that became redundant. Delete them after this returns.
     */
    suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry): List<String>

    /**
     * Whether a library book row with [libraryBookId] exists. After a restart it tells whether a rename or merge of that
     * book was committed (the old row is gone) or not. The default says it exists, which is the safe answer.
     */
    suspend fun libraryBookExists(libraryBookId: String): Boolean = true
}
