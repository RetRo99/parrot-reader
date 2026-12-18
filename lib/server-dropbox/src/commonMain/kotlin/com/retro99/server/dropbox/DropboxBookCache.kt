package com.retro99.server.dropbox

import com.github.michaelbull.result.getOrElse
import com.retro99.database.api.books.BooksDatabase
import com.retro99.server.api.ServerBook
import com.retro99.server.storyteller.source.ServerBooksLocalSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The books of a Dropbox shelf, in the same cache every server uses, so the shelf works offline. */
interface DropboxBookCache {
    /** Counts every write (save, remove, clear), so a reader of the shelf knows when to read it again. */
    val changes: StateFlow<Int>
    suspend fun all(serverId: String): List<ServerBook>
    suspend fun get(serverId: String, uuid: String): ServerBook?
    suspend fun save(serverId: String, books: List<ServerBook>)
    suspend fun remove(serverId: String, uuids: List<String>)
    suspend fun clear(serverId: String)
}

@Single(binds = [DropboxBookCache::class])
class DropboxBookCacheImpl(
    @Provided private val local: ServerBooksLocalSource,
    @Provided private val books: BooksDatabase,
) : DropboxBookCache {
    private val written = MutableStateFlow(0)
    override val changes: StateFlow<Int> = written

    // A read or save that fails stops the sync (DropboxException.Storage): carrying on would write over
    // what a download filled in, or leave rows whose books were never saved.
    override suspend fun all(serverId: String) = local.getBooks(serverId).getOrElse { throw DropboxException.Storage() }.orEmpty()
    override suspend fun get(serverId: String, uuid: String) = local.getBook(serverId, uuid).getOrElse { throw DropboxException.Storage() }
    override suspend fun save(serverId: String, books: List<ServerBook>) {
        local.saveBooks(serverId, books).getOrElse { throw DropboxException.Storage() }
        written.update { it + 1 }
    }
    override suspend fun remove(serverId: String, uuids: List<String>) {
        uuids.forEach { books.deleteBook(it) }
        written.update { it + 1 }
    }
    override suspend fun clear(serverId: String) {
        local.clearCache(serverId)
        written.update { it + 1 }
    }
}
