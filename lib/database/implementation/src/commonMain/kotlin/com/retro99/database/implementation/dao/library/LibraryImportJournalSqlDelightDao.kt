package com.retro99.database.implementation.dao.library

import com.retro99.database.api.library.LibraryImportJournalDatabase
import com.retro99.database.api.library.LibraryImportJournalEntry
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.DatabaseAccess
import com.retro99.database.implementation.FixedDatabaseAccess
import com.retro99.database.implementation.toResolvedPath
import com.retro99.database.implementation.toStoredPath

/** Reads and writes go through [access], which keeps the profile's database open while they run; [database] is that database inside them. */
internal class LibraryImportJournalSqlDelightDao(
    private val database: () -> AppDatabase,
    private val access: DatabaseAccess,
) : LibraryImportJournalDatabase {
    /** A fixed database, as tests use: reads and writes need not wait. */
    constructor(database: () -> AppDatabase) : this(database, FixedDatabaseAccess(database))

    private val queries get() = database().libraryImportJournalQueries

    private suspend fun <T> read(block: AppDatabase.() -> T): T = access.read { block() }
    private suspend fun <T> write(block: () -> T): T = access.write { block() }

    override suspend fun record(entry: LibraryImportJournalEntry) = write {
        queries.insertLibraryImportJournalEntry(
            entry_id = entry.entryId,
            library_book_id = entry.libraryBookId,
            media_type = entry.mediaType,
            library_path = entry.libraryPath.toStoredPath(),
            cover_path = entry.coverPath?.toStoredPath(),
            created_at = entry.createdAt,
        )
        Unit
    }

    override suspend fun getAll(): List<LibraryImportJournalEntry> = read {
        libraryImportJournalQueries.getLibraryImportJournalEntries().executeAsList().map { row ->
            LibraryImportJournalEntry(
                entryId = row.entry_id,
                libraryBookId = row.library_book_id,
                mediaType = row.media_type,
                libraryPath = row.library_path.toResolvedPath(),
                coverPath = row.cover_path?.toResolvedPath(),
                createdAt = row.created_at,
            )
        }
    }

    override suspend fun clear(entryId: String) = write {
        queries.deleteLibraryImportJournalEntry(entryId)
        Unit
    }
}
