package com.retro99.books.domain.usecase

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.github.michaelbull.result.Ok
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.LinkDecision
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.model.links.testLink
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveLinkedCopiesUseCaseTest {

    @Test
    fun `linked copies follow the links`() = runTest {
        // Given
        val links = MutableStateFlow(emptyList<BookLink>())
        val classUnderTest = ObserveLinkedCopiesUseCase(
            getBooksUseCase = GetBooksUseCase(
                repositoryProvider = provider(
                    repository("st-1", ServerType.Storyteller, "s1" to "Book s1"),
                    repository("abs-1", ServerType.Audiobookshelf, "a1" to "Book a1"),
                ),
                bookLinksRepository = FakeLinksRepository(links),
            ),
            bookLinksRepository = FakeLinksRepository(links),
        )

        // When
        val before = classUnderTest("st-1", "s1").first()
        links.value = listOf(testLink("link-1", "storyteller:s1", "audiobookshelf:a1"))
        val after = classUnderTest("st-1", "s1").first()

        // Then
        assertEquals(emptyList(), before)
        assertEquals(listOf("abs-1" to "a1"), after.map { copy -> copy.serverId to copy.uuid })
    }

    @Test
    fun `a book that is not linked does not load the book lists`() = runTest {
        // Given: a link exists, but for other books
        val links = MutableStateFlow(
            listOf(testLink("link-1", "storyteller:other", "audiobookshelf:a1")),
        )
        var listLoads = 0
        val countingRepository = object : ServerBooksRepository by repository(
            "st-1",
            ServerType.Storyteller,
            "s1" to "Book s1",
        ) {
            override fun getBooks(): Flow<AppResult<List<ServerBook>>> {
                listLoads++
                return flowOf(Ok(emptyList()))
            }
        }
        val classUnderTest = ObserveLinkedCopiesUseCase(
            getBooksUseCase = GetBooksUseCase(
                repositoryProvider = provider(countingRepository),
                bookLinksRepository = FakeLinksRepository(links),
            ),
            bookLinksRepository = FakeLinksRepository(links),
        )

        // When
        val copies = classUnderTest("st-1", "s1").first()

        // Then
        assertEquals(emptyList(), copies)
        assertEquals(0, listLoads)
    }

    private class FakeLinksRepository(
        private val links: Flow<List<BookLink>>,
    ) : BookLinksRepository {
        override fun observeLinks(): Flow<List<BookLink>> = links

        override fun observeDecisions(): Flow<Map<String, LinkDecision>> = flowOf(emptyMap())

        override suspend fun link(first: CopyKey, second: CopyKey): AppResult<BookLink> =
            error("not used")

        override suspend fun unlink(copy: CopyKey, blockSuggestions: Boolean): CompletableResult = error("not used")

        override suspend fun decide(
            first: CopyKey,
            second: CopyKey,
            decision: LinkDecisionType,
        ): CompletableResult = error("not used")
    }
}
