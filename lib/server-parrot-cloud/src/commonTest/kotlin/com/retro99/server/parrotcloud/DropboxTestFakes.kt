package com.retro99.server.parrotcloud

import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.DropboxLocalCopy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** This phone's copies of Dropbox books: reading orders, table-of-contents titles and the books' own titles, by book id. */
internal class FakeDropboxCopy(
    private val orders: Map<String, List<String>> = emptyMap(),
    private val titles: Map<String, String> = emptyMap(),
    private val books: Map<String, Pair<String, String?>> = emptyMap(),
    private val elements: Map<String, List<String>> = emptyMap(),
) : DropboxLocalCopy {
    val elementReads = mutableListOf<Pair<String, String>>()
    override suspend fun elementIds(bookId: String, href: String): List<String>? {
        elementReads += bookId to href
        return elements[href]
    }
    var reads = 0
    override suspend fun readingOrder(bookId: String): List<String>? { reads++; return orders[bookId] }
    override suspend fun chapterTitle(bookId: String, href: String): String? = titles[href]
    override suspend fun titleAndAuthor(bookId: String): Pair<String, String?>? = books[bookId]
}

internal object NoDropboxCopy : DropboxLocalCopy {
    override suspend fun readingOrder(bookId: String): List<String>? = null
    override suspend fun chapterTitle(bookId: String, href: String): String? = null
    override suspend fun titleAndAuthor(bookId: String): Pair<String, String?>? = null
}

/** Stored places by book uuid; only reads. */
internal class StoredPositions(vararg places: PositionEntity) : PositionDatabase {
    private val byBook = places.associateBy { it.bookUuid }
    override suspend fun getPositionByBookUuid(bookUuid: String) = byBook[bookUuid]
    override suspend fun getAllPositions() = byBook.values.toList()
    override suspend fun upsertPosition(position: PositionEntity) = Unit
    override suspend fun upsertPositionWithMutation(position: PositionEntity, mutation: SyncOutboxEntry) = Unit
    override suspend fun updateRemoteRevision(bookUuid: String, remoteRevision: Long, expectedLocalGeneration: Long?) = Unit
    override suspend fun upsertRemotePosition(position: PositionEntity) = Unit
    override suspend fun getRemotePositionByBookUuid(bookUuid: String): PositionEntity? = null
    override suspend fun deleteRemotePosition(bookUuid: String) = Unit
    override suspend fun deletePosition(bookUuid: String) = Unit
    override fun observePositionByBookUuid(bookUuid: String): Flow<PositionEntity?> = emptyFlow()
    override fun observeAllPositions(): Flow<List<PositionEntity>> = emptyFlow()
    override suspend fun clearAllData() = Unit
}
