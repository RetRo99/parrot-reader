package com.retro99.books.ui.links

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.usecase.DecideLinkUseCase
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.books.domain.usecase.LinkBooksUseCase
import com.retro99.books.domain.usecase.ObserveBookLinksUseCase
import com.retro99.books.domain.usecase.ObserveLinkSuggestionsUseCase
import com.retro99.books.domain.usecase.UnlinkCopyUseCase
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
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class LinkReviewViewModelTest {

    private val hobbitStoryteller = CopyKey(CopySource.Storyteller, "s1")
    private val hobbitLibrary = CopyKey(CopySource.Library, "b1")
    private val duneStoryteller = CopyKey(CopySource.Storyteller, "s2")
    private val duneAudiobookshelf = CopyKey(CopySource.Audiobookshelf, "a2")

    private val links = FakeBookLinksRepository()
    private val analytics = RecordingAnalytics()

    @Test
    fun `the screen lists each suggestion with both books and its reason`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel()

        // When
        advanceUntilIdle()

        // Then
        val state = classUnderTest.currentViewState()
        assertEquals(
            listOf(
                Triple("audiobookshelf:a2|storyteller:s2", true, "Dune"),
                Triple("library:b1|storyteller:s1", true, "Hobbit"),
                Triple("audiobookshelf:a3|storyteller:s3", false, "Emma"),
            ),
            state.suggestions.map { suggestion ->
                Triple(suggestion.pairKey, suggestion.isConfident, suggestion.first.title)
            },
        )
        assertEquals(2, state.confidentCount)
    }

    @Test
    fun `Link links both copies of that suggestion`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel()
        advanceUntilIdle()

        // When
        classUnderTest.onIntent(LinkReviewIntent.OnLinkClicked("library:b1|storyteller:s1"))
        advanceUntilIdle()

        // Then
        assertEquals(listOf(hobbitLibrary to hobbitStoryteller), links.linked)
        assertEquals(emptyList(), links.decided)
        assertEquals(listOf("started", "succeeded"), analytics.events.map { it.parameters["outcome"] })
    }

    @Test
    fun `Not the same book records a never decision`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel()
        advanceUntilIdle()

        // When
        classUnderTest.onIntent(
            LinkReviewIntent.OnNotSameBookClicked("library:b1|storyteller:s1"),
        )
        advanceUntilIdle()

        // Then
        assertEquals(
            listOf(Triple(hobbitLibrary, hobbitStoryteller, LinkDecisionType.Never)),
            links.decided,
        )
        assertEquals(emptyList(), links.linked)
    }

    @Test
    fun `Skip records a skip decision`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel()
        advanceUntilIdle()

        // When
        classUnderTest.onIntent(LinkReviewIntent.OnSkipClicked("library:b1|storyteller:s1"))
        advanceUntilIdle()

        // Then
        assertEquals(
            listOf(Triple(hobbitLibrary, hobbitStoryteller, LinkDecisionType.Skip)),
            links.decided,
        )
    }

    @Test
    fun `Link all confident links only matches with the same ISBN and reports the count`() =
        runViewModelTest {
            // Given: one of the two confident links fails
            links.failingLinks = setOf(duneAudiobookshelf to duneStoryteller)
            val classUnderTest = viewModel()
            advanceUntilIdle()
            assertNull(classUnderTest.currentViewState().linkedCount)

            // When
            classUnderTest.onIntent(LinkReviewIntent.OnLinkAllConfidentClicked)
            advanceUntilIdle()

            // Then: Emma (no shared ISBN) is review-only and is not linked
            assertEquals(
                listOf(
                    duneAudiobookshelf to duneStoryteller,
                    hobbitLibrary to hobbitStoryteller,
                ),
                links.linked,
            )
            assertEquals(1, classUnderTest.currentViewState().linkedCount)
            assertEquals(listOf("started", "partial"), analytics.events.map { it.parameters["outcome"] })
            assertEquals(listOf("bulk_link", "bulk_link"), analytics.events.map { it.parameters["usage_action"] })

            // When
            classUnderTest.onIntent(LinkReviewIntent.OnMessageDismissed)

            // Then
            assertNull(classUnderTest.currentViewState().linkedCount)
        }

    @Test
    fun `Link on the last suggestion goes back once its Undo has gone instead of leaving an empty screen`() = runViewModelTest {
        // Given: one suggestion left
        val classUnderTest = viewModel(onlyHobbit = true)
        advanceUntilIdle()

        // When: Link, and the repository then holds the link
        classUnderTest.onIntent(LinkReviewIntent.OnLinkClicked("library:b1|storyteller:s1"))
        advanceUntilIdle()
        links.links.value = listOf(BookLink("link-1", setOf(hobbitLibrary, hobbitStoryteller)))
        advanceUntilIdle()

        // Then: Undo is offered first
        assertEquals("Hobbit", classUnderTest.currentViewState().undoLinkTitle)
        assertEquals(0, backCount)

        // When
        classUnderTest.onIntent(LinkReviewIntent.OnUndoLinkTimedOut)

        // Then
        assertEquals(1, backCount)
    }

    @Test
    fun `Undo after Link leaves no link and does not block the suggestion`() = runViewModelTest {
        // Given: Hobbit was just linked
        val classUnderTest = viewModel(onlyHobbit = true)
        advanceUntilIdle()
        classUnderTest.onIntent(LinkReviewIntent.OnLinkClicked("library:b1|storyteller:s1"))
        advanceUntilIdle()
        links.links.value = listOf(BookLink("link-1", setOf(hobbitLibrary, hobbitStoryteller)))
        advanceUntilIdle()

        // When
        classUnderTest.onIntent(LinkReviewIntent.OnUndoLinkClicked)
        advanceUntilIdle()

        // Then: the link is gone, no never-decision, and the pair is back for review
        assertEquals(emptyList(), links.links.value)
        assertEquals(listOf(hobbitStoryteller to false), links.unlinked)
        assertEquals(emptyList(), links.decided)
        assertNull(classUnderTest.currentViewState().undoLinkTitle)
        assertEquals(listOf("library:b1|storyteller:s1"), classUnderTest.currentViewState().suggestions.map { it.pairKey })
        assertEquals(0, backCount)
    }

    @Test
    fun `Same book on copies already in two links offers no Undo`() = runViewModelTest {
        // Given: the pair is listed
        val classUnderTest = viewModel(onlyHobbit = true)
        advanceUntilIdle()

        // When: Same book, while each Hobbit copy has just joined its own link (for example from a sync)
        classUnderTest.onIntent(LinkReviewIntent.OnLinkClicked("library:b1|storyteller:s1"))
        links.links.value = listOf(
            BookLink("link-1", setOf(hobbitLibrary, CopyKey(CopySource.Audiobookshelf, "x1"))),
            BookLink("link-2", setOf(hobbitStoryteller, CopyKey(CopySource.Audiobookshelf, "x2"))),
        )
        advanceUntilIdle()
        classUnderTest.onIntent(LinkReviewIntent.OnUndoLinkClicked)
        advanceUntilIdle()

        // Then: the merge cannot be split back, so there was no Undo and nothing was unlinked
        assertEquals(listOf(hobbitLibrary to hobbitStoryteller), links.linked)
        assertNull(classUnderTest.currentViewState().undoLinkTitle)
        assertEquals(emptyList(), links.unlinked)
    }

    @Test
    fun `Link with more suggestions left stays on the screen`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel()
        advanceUntilIdle()

        // When
        classUnderTest.onIntent(LinkReviewIntent.OnLinkClicked("library:b1|storyteller:s1"))
        advanceUntilIdle()
        links.links.value = listOf(BookLink("link-1", setOf(hobbitLibrary, hobbitStoryteller)))
        advanceUntilIdle()

        // Then
        assertEquals(0, backCount)
        assertEquals(2, classUnderTest.currentViewState().suggestions.size)
    }

    @Test
    fun `Link all on the last matches goes back only after its message`() = runViewModelTest {
        // Given
        val classUnderTest = viewModel(onlyHobbit = true)
        advanceUntilIdle()

        // When: the link lands and the list empties
        classUnderTest.onIntent(LinkReviewIntent.OnLinkAllConfidentClicked)
        links.links.value = listOf(BookLink("link-1", setOf(hobbitLibrary, hobbitStoryteller)))
        advanceUntilIdle()

        // Then: the count is shown first
        assertEquals(1, classUnderTest.currentViewState().linkedCount)
        assertEquals(0, backCount)

        // When
        classUnderTest.onIntent(LinkReviewIntent.OnMessageDismissed)

        // Then
        assertEquals(1, backCount)
    }

    @Test
    fun `opening with nothing to review does not go back by itself`() = runViewModelTest {
        // Given: the only pair is already linked
        links.links.value = listOf(BookLink("link-1", setOf(hobbitLibrary, hobbitStoryteller)))
        viewModel(onlyHobbit = true)

        // When
        advanceUntilIdle()

        // Then
        assertEquals(0, backCount)
    }

    private var backCount = 0

    private fun TestScope.viewModel(onlyHobbit: Boolean = false): LinkReviewViewModel {
        val hobbit = listOf(
            fakeServerBook("s1", ServerType.Storyteller, "The Hobbit", isbn = "9780261102217"),
            fakeServerBook("b1", ServerType.Local, "Hobbit", isbn = "0-261-10221-4"),
        )
        val provider = if (onlyHobbit) fakeRepositoryProvider(*hobbit.toTypedArray()) else fakeRepositoryProvider(
            *hobbit.toTypedArray(),
            fakeServerBook("s2", ServerType.Storyteller, "Dune", author = "Frank Herbert", isbn = "9780441172719"),
            fakeServerBook("a2", ServerType.Audiobookshelf, "Dune", author = "Frank Herbert", isbn = "9780441172719"),
            fakeServerBook("s3", ServerType.Storyteller, "Emma", author = "Jane Austen"),
            fakeServerBook("a3", ServerType.Audiobookshelf, "Emma", author = "Someone Else"),
        )
        val suggestions = ObserveLinkSuggestionsUseCase(
            getBooksUseCase = GetBooksUseCase(provider, links),
            bookLinksRepository = links,
        ).also { useCase -> useCase.dispatcher = StandardTestDispatcher(testScheduler) }
        return LinkReviewViewModel(
            onBack = { backCount++ },
            observeLinkSuggestionsUseCase = suggestions,
            linkBooksUseCase = LinkBooksUseCase(links),
            decideLinkUseCase = DecideLinkUseCase(links),
            observeBookLinksUseCase = ObserveBookLinksUseCase(links),
            unlinkCopyUseCase = UnlinkCopyUseCase(links),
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
