package com.retro99.server.storyteller.source

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.database.api.DatabaseExecutor
import com.retro99.database.api.books.BooksDatabase
import com.retro99.server.api.ServerBook
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Implementation of ServerBooksLocalSource that uses BooksDatabase for storage.
 * Caches ServerBook data per-server using the database's server-aware methods.
 */
@Single(binds = [ServerBooksLocalSource::class])
internal class ServerBooksLocalDataSource(
    @Provided private val booksDatabase: BooksDatabase,
    @Provided private val databaseExecutor: DatabaseExecutor,
) : ServerBooksLocalSource {

    override suspend fun getBooks(serverId: String): AppResult<List<ServerBook>?> {
        return databaseExecutor.executeDatabaseOperation {
            val books = booksDatabase.getBooksByServer(serverId)
            if (books.isEmpty()) {
                null
            } else {
                books.map { it.toServerBook(baseUrl = null) }
            }
        }
    }

    override suspend fun getBook(serverId: String, uuid: String): AppResult<ServerBook?> {
        return databaseExecutor.executeDatabaseOperation {
            booksDatabase.getBookByServerAndUuid(serverId, uuid)?.toServerBook(baseUrl = null)
        }
    }

    override suspend fun saveBooks(serverId: String, books: List<ServerBook>): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            books.forEach { book -> booksDatabase.upsertBook(book.keepingStoredDetails(serverId).toEntity()) }
        }
    }

    override suspend fun saveBook(serverId: String, book: ServerBook): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            booksDatabase.upsertBook(book.keepingStoredDetails(serverId).toEntity())
        }
    }

    // A minified list item has no file paths, sizes or audio lengths; INSERT OR REPLACE would wipe
    // the stored ones. Another entry of the same server may hold the details already, so its row counts.
    private suspend fun ServerBook.keepingStoredDetails(serverId: String): ServerBook {
        val missing = audioTrackDurationsMs == null ||
            (hasEbook && ebookFilepath == null) ||
            (hasAudiobook && audiobookFilepath == null) ||
            (hasReadaloud && readaloudFilepath == null)
        if (!missing) return this
        val stored = booksDatabase.getBookByServerAndUuid(serverId, uuid)
            ?: booksDatabase.getBookByUuid(uuid)?.takeIf { it.serverType == serverType?.identifier }
            ?: return this
        return copy(
            audioTrackDurationsMs = audioTrackDurationsMs ?: stored.audioTrackDurationsMs,
            ebookFilepath = ebookFilepath ?: stored.ebook?.filepath.takeIf { hasEbook },
            ebookFileSize = ebookFileSize ?: stored.ebook?.size.takeIf { hasEbook },
            audiobookFilepath = audiobookFilepath ?: stored.audiobook?.filepath.takeIf { hasAudiobook },
            audiobookFileSize = audiobookFileSize ?: stored.audiobook?.size.takeIf { hasAudiobook },
            readaloudFilepath = readaloudFilepath ?: stored.readaloud?.filepath.takeIf { hasReadaloud },
        )
    }

    override suspend fun clearCache(serverId: String): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            booksDatabase.deleteBooksByServer(serverId)
        }
    }
}

