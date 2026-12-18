package com.retro99.reader.domain.linked

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecision
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.reader.domain.fakes.FakeRepositoryProvider
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BookLinkedCopiesSourceTest {
    @Test
    fun `known linked copies are returned without waiting for an unrelated catalogue`() = runTest {
        val library = CopyKey(CopySource.Library, "library")
        val server = CopyKey(CopySource.Storyteller, "server")
        val links = object : BookLinksRepository {
            override fun observeLinks() = flowOf(listOf(BookLink("link", setOf(library, server))))
            override fun observeDecisions() = flowOf(emptyMap<String, LinkDecision>())
            override suspend fun link(first: CopyKey, second: CopyKey) = error("Unexpected link write")
            override suspend fun unlink(copy: CopyKey, blockSuggestions: Boolean) = error("Unexpected unlink")
            override suspend fun decide(first: CopyKey, second: CopyKey, decision: LinkDecisionType) = error("Unexpected decision")
        }
        val provider = FakeRepositoryProvider(books = listOf(
            repository("local", ServerType.Local, "library"),
            repository("storyteller", ServerType.Storyteller, "server"),
            repository("unrelated", ServerType.Storyteller, null),
        ))
        val source = BookLinkedCopiesSource(GetBooksUseCase(provider, links), links)

        val lookup = async { source.linkedCopies("local", "library") }
        runCurrent()

        assertTrue(lookup.isCompleted)
        assertEquals(listOf(server), lookup.await()?.others?.map { it.key })
    }

    private fun repository(id: String, type: ServerType, bookId: String?) = object : ServerBooksRepository {
        override val serverId = id
        private val book = bookId?.let { uuid ->
            ServerBook(
                uuid = uuid, serverId = id, title = "Book", authors = emptyList(), narrators = emptyList(),
                series = emptyList(), tags = emptyList(), description = null, coverUrl = null,
                hasEbook = true, hasAudiobook = false, hasReadaloud = false,
                isLocal = type == ServerType.Local, serverType = type,
            )
        }
        override fun getBooks() = if (book == null) MutableSharedFlow<AppResult<List<ServerBook>>>() else flowOf(Ok(listOf(book)))
        override fun getBook(uuid: String) = flowOf(Ok(requireNotNull(book)))
        override suspend fun saveBook(book: ServerBook): CompletableResult = error("Unexpected book write")
        override suspend fun searchBooks(query: String) = error("Unexpected search")
    }
}
