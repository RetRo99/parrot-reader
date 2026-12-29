package com.retro99.books.ui.edit

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.BookDetailsOverride
import com.retro99.books.domain.BookOverridesRepository
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.ServerBookDetailsRepository
import com.retro99.books.domain.ServerSaveFailure
import com.retro99.books.domain.StoredBookOverride
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.ui.links.fakeRepositoryProvider
import com.retro99.books.ui.links.fakeServerBook
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals

/** Opening book details must not ask the server for the book again just to look for old on-device edits. */
@OptIn(ExperimentalCoroutinesApi::class)
class SendEditsOfferTest {
    private val abs = fakeServerBook("a1", ServerType.Audiobookshelf, serverId = "abs")
    private var bookReads = 0
    private var stored: StoredBookOverride? = null

    private val counting = object : ServerBooksRepository {
        override val serverId = "abs"
        override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flowOf(Ok(listOf(abs)))
        override fun getBook(uuid: String): Flow<AppResult<ServerBook>> {
            bookReads++
            return flowOf(Ok(abs))
        }
        override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
        override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(emptyList())
    }

    private val provider = object : AuthenticatedRepositoryProvider by fakeRepositoryProvider(abs) {
        override suspend fun getOriginalBooksRepository(serverId: String): ServerBooksRepository = counting
        override suspend fun getBooksRepository(serverId: String): ServerBooksRepository = counting
    }

    private val overrides = object : BookOverridesRepository {
        override suspend fun get(serverId: String, bookUuid: String) = stored
        override suspend fun save(serverId: String, bookUuid: String, override: BookDetailsOverride, cover: CoverEdit) = Unit
        override suspend fun reset(serverId: String, bookUuid: String) = Unit
    }

    private val server = object : ServerBookDetailsRepository {
        override suspend fun permission(serverId: String) = DetailsEditPermission.Allowed
        override suspend fun save(
            serverId: String, bookUuid: String, original: BookDetailsFields, edited: BookDetailsFields, cover: CoverEdit,
        ): ServerSaveFailure? = null
        override suspend fun sendDeviceEdits(serverId: String, bookUuid: String): ServerSaveFailure? = null
        override fun isSendOfferDeclined(serverId: String, bookUuid: String) = false
        override fun declineSendOffer(serverId: String, bookUuid: String) = Unit
    }

    private fun viewModel() = SendEditsOfferViewModel("abs", "a1", GetBookByUuidUseCase(provider), overrides, server)

    private fun viewModelTest(block: suspend kotlinx.coroutines.test.TestScope.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            block()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `a book with no edits on this device is not read from the server`() = viewModelTest {
        val offer = viewModel()
        advanceUntilIdle()
        assertEquals(0, bookReads)
        assertEquals(SendEditsOfferState.Step.Hidden, offer.viewState.value.step)
    }

    @Test
    fun `a book with edits on this device is read once and offered`() = viewModelTest {
        stored = StoredBookOverride(BookDetailsOverride(title = "Mine"), hasCover = false)
        val offer = viewModel()
        advanceUntilIdle()
        assertEquals(1, bookReads)
        assertEquals(SendEditsOfferState.Step.Offer, offer.viewState.value.step)
    }
}
