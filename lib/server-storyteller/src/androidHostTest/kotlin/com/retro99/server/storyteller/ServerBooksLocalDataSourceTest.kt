package com.retro99.server.storyteller

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.database.api.DatabaseExecutor
import com.retro99.database.api.books.BookEntity
import com.retro99.database.api.books.BooksDatabase
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerType
import com.retro99.server.storyteller.model.StorytellerBookApiModel
import com.retro99.server.storyteller.model.toDomain
import com.retro99.server.storyteller.source.ServerBooksLocalDataSource
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A minified Audiobookshelf list item carries no audio file lengths and no file paths. Saving it
 * must not wipe what a full item stored: without the lengths the player cannot place a book time,
 * without the paths the book cannot be downloaded.
 */
class ServerBooksLocalDataSourceTest {

    private val stored = mutableMapOf<String, BookEntity>()

    // Only the three book calls the data source makes are answered; any other call fails loudly.
    private val database = Proxy.newProxyInstance(
        BooksDatabase::class.java.classLoader,
        arrayOf(BooksDatabase::class.java),
    ) { _, method, args ->
        when (method.name) {
            "upsertBook" -> stored[(args[0] as BookEntity).uuid] = args[0] as BookEntity
            "getBookByServerAndUuid" -> stored[args[1] as String]?.takeIf { it.serverId == args[0] }
            "getBookByUuid" -> stored[args[0] as String]
            else -> error("unexpected call ${method.name}")
        }
    } as BooksDatabase

    private val executor = object : DatabaseExecutor {
        override suspend fun <T> executeDatabaseOperation(
            reportException: Boolean,
            operation: suspend () -> T,
        ): AppResult<T> = Ok(operation())
    }

    private val source = ServerBooksLocalDataSource(database, executor)

    private fun book(lengths: List<Long>?): ServerBook =
        StorytellerBookApiModel(uuid = "abs-1", title = "Pocahontas")
            .toDomain(serverId = "server-1", baseUrl = "http://example.com")
            .copy(audioTrackDurationsMs = lengths)

    private fun storedLengths() = stored.getValue("abs-1").audioTrackDurationsMs

    @Test
    fun `saving a book without lengths keeps the stored lengths`() = runTest {
        source.saveBook("server-1", book(listOf(1_000L, 2_000L)))
        source.saveBook("server-1", book(null))

        assertEquals(listOf(1_000L, 2_000L), storedLengths())
    }

    @Test
    fun `saving a book with new lengths replaces the stored lengths`() = runTest {
        source.saveBook("server-1", book(listOf(1_000L, 2_000L)))
        source.saveBook("server-1", book(listOf(3_000L)))

        assertEquals(listOf(3_000L), storedLengths())
    }

    @Test
    fun `a minified list item after a full item keeps the lengths`() = runTest {
        source.saveBook("server-1", book(listOf(1_000L, 2_000L)))
        source.saveBooks("server-1", listOf(book(null)))

        assertEquals(listOf(1_000L, 2_000L), storedLengths())
    }

    @Test
    fun `a book never seen with lengths stays without`() = runTest {
        source.saveBooks("server-1", listOf(book(null)))

        assertNull(storedLengths())
    }

    private fun absBook(serverId: String, ebookPath: String?): ServerBook =
        book(if (ebookPath == null) null else listOf(1_000L)).copy(
            serverId = serverId,
            hasEbook = true,
            ebookFilepath = ebookPath,
            ebookFileSize = ebookPath?.let { 42L },
            serverType = ServerType.Audiobookshelf,
        )

    @Test
    fun `a minified list item keeps the stored file path`() = runTest {
        source.saveBook("server-1", absBook("server-1", "/api/items/abs-1/file/7"))
        source.saveBooks("server-1", listOf(absBook("server-1", null)))

        assertEquals("/api/items/abs-1/file/7", stored.getValue("abs-1").ebook?.filepath)
        assertEquals(42L, stored.getValue("abs-1").ebook?.size)
    }

    @Test
    fun `a second entry of the same server keeps what the first one stored`() = runTest {
        // Two entries of one server share the book's row; the minified save comes from the other entry.
        source.saveBook("server-1", absBook("server-1", "/api/items/abs-1/file/7"))
        source.saveBooks("server-2", listOf(absBook("server-2", null)))

        val row = stored.getValue("abs-1")
        assertEquals("/api/items/abs-1/file/7", row.ebook?.filepath)
        assertEquals(listOf(1_000L), row.audioTrackDurationsMs)
    }
}
