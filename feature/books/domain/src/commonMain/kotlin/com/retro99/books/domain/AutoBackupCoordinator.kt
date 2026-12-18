package com.retro99.books.domain

/**
 * "Add new books automatically": what happens to a book the moment it is
 * imported, and to one whose backup could not be queued yet.
 *
 * A book imported with the file picker is written locally first and pushed to
 * Parrot Cloud by the next sync. Until that push lands the book has no cloud
 * identity, and the transfer engine refuses its file: "Book metadata must sync
 * before its file can be backed up". The import must not fail for that, so the
 * book is remembered and queued once its metadata has synced -- including after
 * the app has been restarted in between.
 */
interface AutoBackupCoordinator {

    /**
     * Decides what automatic backup does with a freshly imported book. Never
     * throws: an import is local-first and an unreachable cloud says nothing.
     */
    suspend fun onBookImported(libraryBookId: String, mediaType: String): AutoBackupImportOutcome

    /**
     * Tries every remembered book again, and returns how many were queued.
     * Called at startup and after each completed sync.
     */
    suspend fun promoteWaiting(): Int

    /**
     * Stops waiting for this book: its backup was removed by hand, or the book
     * itself is gone.
     */
    suspend fun forget(libraryBookId: String)

    /** The books waiting for their metadata to sync, oldest first. */
    suspend fun waitingBookIds(): List<String>
}

/** What [AutoBackupCoordinator.onBookImported] did. */
enum class AutoBackupImportOutcome {
    /**
     * Nothing to do: no account, this server takes no uploads, or the user has
     * automatic backup switched off.
     */
    NotWanted,

    /**
     * The upload rights have to be accepted again before anything is queued.
     * The caller asks; accepting leads back here.
     */
    NeedsAttestation,

    /** The book's file is queued for upload. */
    Queued,

    /** Remembered until the book's metadata has synced. */
    Waiting,
}
