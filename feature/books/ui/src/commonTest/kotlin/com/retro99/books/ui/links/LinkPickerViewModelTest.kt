package com.retro99.books.ui.links

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.sameSourceLinkError
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.books.domain.usecase.LinkBooksUseCase
import com.retro99.books.domain.usecase.ObserveBookLinksUseCase
import com.retro99.server.api.ServerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class LinkPickerViewModelTest {

    private val links = FakeBookLinksRepository()
    private val analytics = RecordingAnalytics()
    private var backCount = 0

    @Test
    fun `the list excludes the current book's source`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel()

        // When
        advanceUntilIdle()

        // Then
        val state = classUnderTest.currentViewState()
        assertFalse(state.isLoading)
        assertEquals(listOf("a1", "b1"), state.books.map { book -> book.uuid })
    }

    @Test
    fun `search narrows the list by title and author`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel()
        advanceUntilIdle()

        // When
        classUnderTest.onIntent(LinkPickerIntent.OnSearchQueryChanged("tolkien"))

        // Then
        assertEquals(
            listOf("b1"),
            classUnderTest.currentViewState().filteredBooks.map { book -> book.uuid },
        )
    }

    @Test
    fun `picking a book asks first - and confirming links both copies and goes back`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel()
        advanceUntilIdle()

        // When
        classUnderTest.onIntent(LinkPickerIntent.OnBookPicked(serverId = "audiobookshelf", "a1"))
        advanceUntilIdle()

        // Then: nothing is linked until the user confirms
        assertEquals("a1", classUnderTest.currentViewState().pendingBook?.uuid)
        assertEquals(emptyList(), links.linked)

        // When
        classUnderTest.onIntent(LinkPickerIntent.OnConfirmLink)
        advanceUntilIdle()

        // Then
        assertEquals(
            listOf(
                CopyKey(CopySource.Storyteller, "s1") to CopyKey(CopySource.Audiobookshelf, "a1"),
            ),
            links.linked,
        )
        assertEquals(1, backCount)
        assertEquals(listOf("started", "succeeded"), analytics.events.map { it.parameters["outcome"] })
        assertEquals(listOf("manual_link", "manual_link"), analytics.events.map { it.parameters["usage_action"] })
        assertNull(classUnderTest.currentViewState().sameSourceError)
    }

    @Test
    fun `a same-source error is shown and the picker stays open`() = runViewModelTest {
        // Given
        links.linkError = sameSourceLinkError(CopySource.Library)
        val classUnderTest = viewModel()
        advanceUntilIdle()

        // When
        classUnderTest.onIntent(LinkPickerIntent.OnBookPicked(serverId = "audiobookshelf", "a1"))
        classUnderTest.onIntent(LinkPickerIntent.OnConfirmLink)
        advanceUntilIdle()

        // Then
        assertEquals(CopySource.Library, classUnderTest.currentViewState().sameSourceError)
        assertEquals(0, backCount)
        assertEquals(listOf("started", "failed"), analytics.events.map { it.parameters["outcome"] })

        // When
        classUnderTest.onIntent(LinkPickerIntent.OnErrorDismissed)

        // Then
        assertNull(classUnderTest.currentViewState().sameSourceError)
    }

    private fun viewModel(): LinkPickerViewModel {
        val provider = fakeRepositoryProvider(
            fakeServerBook("s1", ServerType.Storyteller, title = "The Hobbit"),
            fakeServerBook("s2", ServerType.Storyteller, title = "Dune"),
            fakeServerBook("a1", ServerType.Audiobookshelf, title = "Dune"),
            fakeServerBook("b1", ServerType.Local, title = "Hobbit", author = "J. R. R. Tolkien"),
        )
        return LinkPickerViewModel(
            serverId = "storyteller",
            bookUuid = "s1",
            onBack = { backCount++ },
            getBooksUseCase = GetBooksUseCase(provider, links),
            observeBookLinksUseCase = ObserveBookLinksUseCase(links),
            linkBooksUseCase = LinkBooksUseCase(links),
            analytics = analytics,
        )
    }

    private fun runViewModelTest(block: suspend TestScope.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            block()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
