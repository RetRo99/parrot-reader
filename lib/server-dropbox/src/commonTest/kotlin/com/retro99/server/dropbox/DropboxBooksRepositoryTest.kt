package com.retro99.server.dropbox

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.result.AppError
import com.retro99.base.server.ServerType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import com.retro99.base.result.AppResult
import com.retro99.server.api.ServerBook
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DropboxBooksRepositoryTest {
    private object NoAnalytics : Analytics {
        @Deprecated("test", level = DeprecationLevel.HIDDEN)
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    @BeforeTest fun start() { startKoin { modules(module { single<Analytics> { NoAnalytics } }) } }
    @AfterTest fun stop() = stopKoin()

    private suspend fun Harness.filled(): DropboxBooksRepository {
        dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"), fileJson("id:B1", "Beta.pdf", "/books/Beta.pdf"))))
        library.changeFolder("/books")
        clock += 16 * 60_000
        return DropboxBooksRepository(library)
    }

    // Collects the live shelf in the test scope until nothing more happens, then stops it.
    private suspend fun TestScope.collectIdle(repository: DropboxBooksRepository): List<AppResult<List<ServerBook>>> {
        val seen = mutableListOf<AppResult<List<ServerBook>>>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repository.getBooks().toList(seen) }
        testScheduler.advanceUntilIdle()
        // The fake HTTP client answers on real threads, so wait in real time: for the first item, then for any stray one.
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { while (seen.isEmpty()) delay(10) }
            delay(300)
        }
        job.cancel()
        return seen
    }

    @Test
    fun `the shelf comes from the cache when Dropbox cannot be reached`() = runTest {
        val h = Harness()
        val repository = h.filled()
        h.dropbox.networkDown = true
        val emissions = collectIdle(repository)
        assertEquals(1, emissions.size, "only the cache answers: $emissions")
        assertEquals(listOf("Alpha", "Beta"), emissions.single().get()!!.map { it.title })
        assertEquals(SERVER, repository.serverId)
    }

    @Test
    fun `an empty cache and a failed fetch is an error without names`() = runTest {
        val h = Harness()
        h.states.update(SERVER) { it.copy(folderPath = "/Private") }
        h.dropbox.networkDown = true
        val emissions = collectIdle(DropboxBooksRepository(h.library))
        assertEquals(1, emissions.size, "one error and nothing after: $emissions")
        val error = assertIs<AppError>(emissions.single().getError())
        assertFalse((error.toString() + error.message).contains("Private"))
    }

    @Test
    fun `a good fetch answers with the cache and then the fresh shelf`() = runTest {
        val h = Harness()
        val repository = h.filled()
        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:C1", "Gamma.epub", "/books/Gamma.epub"))))
        val emissions = repository.getBooks().take(2).toList()
        assertEquals(listOf(listOf("Alpha", "Beta"), listOf("Alpha", "Beta", "Gamma")), emissions.map { it.get()!!.map { b -> b.title } })
    }

    @Test
    fun `a book is read from the cache and nothing can be saved or searched in Dropbox`() = runTest {
        val h = Harness()
        val repository = h.filled()
        val id = uuidOf("id:A1")
        assertEquals("Alpha", repository.getBook(id).first().get()!!.title)
        assertEquals(ServerType.Dropbox, repository.getBook(id).first().get()!!.serverType)
        assertIs<AppError>((repository.saveBook(h.cache.books.getValue(id))).getError())
        assertEquals(listOf("Beta"), repository.searchBooks("bet").get()!!.map { it.title })
        assertTrue(h.dropbox.fake.requests.none { it.route.contains("delete") })
    }

    @Test
    fun `the shelf and a book page follow the cache after the first answer`() = runTest {
        val h = Harness()
        val repository = h.filled()
        h.dropbox.networkDown = true
        val id = uuidOf("id:A1")
        val shelf = mutableListOf<List<String>>()
        val page = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.getBooks().collect { shelf += it.get()!!.map { b -> b.title } }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.getBook(id).collect { page += it.get()!!.title }
        }

        h.cache.save(SERVER, listOf(h.cache.books.getValue(id).copy(title = "Real title")))
        h.cache.save(SERVER, listOf(h.cache.books.getValue(id).copy(uuid = "new-one", title = "New one")))

        assertEquals("Real title", page.last())
        assertTrue(shelf.last().containsAll(listOf("Real title", "New one", "Beta")), "shelf: $shelf")
    }
}
