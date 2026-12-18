package com.retro99.books.ui.edit

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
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
import com.retro99.books.ui.links.fakeServerBook
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.ServerSeriesRepository
import com.retro99.server.api.ServerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
import kotlin.test.assertTrue

/** R5: Edit details on Storyteller and Audiobookshelf books saves to the server. */
@OptIn(ExperimentalCoroutinesApi::class)
class EditDetailsServerSaveTest {

    private val server = FakeServerDetails()
    private val local = FakeLocalOverrides()
    private var done = 0

    @Test
    fun `allowed and unknown permissions leave the form editable missing makes it read-only`() = runViewModelTest {
        for ((permission, readOnly) in listOf(
            DetailsEditPermission.Allowed to false,
            DetailsEditPermission.Unknown to false,
            DetailsEditPermission.Missing to true,
        )) {
            server.permission = permission
            val vm = viewModel(ServerType.Storyteller)
            advanceUntilIdle()
            assertEquals(permission, vm.viewState.value.permission)
            assertEquals(readOnly, vm.viewState.value.readOnly, "$permission")
        }
    }

    @Test
    fun `read-only Save does nothing`() = runViewModelTest {
        server.permission = DetailsEditPermission.Missing
        val vm = viewModel(ServerType.Audiobookshelf)
        advanceUntilIdle()
        vm.onIntent(EditDetailsIntent.OnFieldsChanged(vm.viewState.value.fields.copy(title = "New")))
        vm.onIntent(EditDetailsIntent.OnSave)
        advanceUntilIdle()
        assertTrue(server.saves.isEmpty())
        assertEquals(0, done)
    }

    @Test
    fun `a server book saves to the server and never to the device`() = runViewModelTest {
        val vm = viewModel(ServerType.Storyteller)
        advanceUntilIdle()
        vm.onIntent(EditDetailsIntent.OnFieldsChanged(vm.viewState.value.fields.copy(title = "New")))
        vm.onIntent(EditDetailsIntent.OnSave)
        advanceUntilIdle()
        assertEquals("New", server.saves.single().title)
        assertEquals("Old", server.originals.single().title)
        assertEquals(0, local.saves)
        assertEquals(1, done)
    }

    @Test
    fun `offline shows Not saved and keeps the form Retry then saves`() = runViewModelTest {
        server.failure = ServerSaveFailure.Offline
        val vm = viewModel(ServerType.Audiobookshelf)
        advanceUntilIdle()
        vm.onIntent(EditDetailsIntent.OnFieldsChanged(vm.viewState.value.fields.copy(title = "New")))
        vm.onIntent(EditDetailsIntent.OnSave)
        advanceUntilIdle()

        val failed = vm.viewState.value
        assertEquals(ServerSaveFailure.Offline, failed.notSaved)
        assertEquals("New", failed.fields.title)
        assertFalse(failed.isSaving)
        assertEquals(0, done)
        assertEquals(0, local.saves, "nothing is saved silently on the device")

        server.failure = null
        vm.onIntent(EditDetailsIntent.OnRetry)
        advanceUntilIdle()
        assertEquals(2, server.saves.size)
        assertEquals(1, done)
    }

    @Test
    fun `old device edits are offered and sent Retry resends them`() = runViewModelTest {
        local.stored = StoredBookOverride(BookDetailsOverride(title = "Device"), hasCover = false)
        server.failure = ServerSaveFailure.Refused
        val vm = viewModel(ServerType.Storyteller)
        advanceUntilIdle()
        assertTrue(vm.viewState.value.canSendEdits)
        assertTrue(vm.viewState.value.canReset, "Reset stays while the edit is still local")

        vm.onIntent(EditDetailsIntent.OnSendEdits)
        advanceUntilIdle()
        assertEquals(ServerSaveFailure.Refused, vm.viewState.value.notSaved)

        server.failure = null
        vm.onIntent(EditDetailsIntent.OnRetry)
        advanceUntilIdle()
        assertEquals(2, server.sends)
        assertTrue(server.saves.isEmpty())
        assertEquals(1, done)
    }

    @Test
    fun `a downloaded Storyteller book still says it saves to Storyteller`() = runViewModelTest {
        // Found on Parrot_A: once downloaded the book maps to a LibraryBook, and the note went missing.
        val vm = EditDetailsViewModel("st", "b", { done++ }, getBook(ServerType.Storyteller, downloaded = true), local, server, NoServers, LinkedEditHolder(), NoBooks)
        advanceUntilIdle()
        assertTrue(vm.viewState.value.savesToServer)
        assertEquals(ServerType.Storyteller.displayName, vm.viewState.value.sourceName)
    }

    @Test
    fun `library books keep saving on the device`() = runViewModelTest {
        val vm = viewModel(ServerType.Local)
        advanceUntilIdle()
        assertFalse(vm.viewState.value.savesToServer)
        vm.onIntent(EditDetailsIntent.OnFieldsChanged(vm.viewState.value.fields.copy(title = "New")))
        vm.onIntent(EditDetailsIntent.OnSave)
        advanceUntilIdle()
        assertEquals(1, local.saves)
        assertTrue(server.saves.isEmpty())
        assertNull(server.askedPermission)
    }

    @Test
    fun `a book that never turns up still fails to load`() = runViewModelTest {
        val vm = EditDetailsViewModel("st", "b", { done++ }, getBook(ServerType.Local, missing = true), local, server, NoServers, LinkedEditHolder(), NoBooks)
        advanceUntilIdle()
        assertTrue(vm.viewState.value.loadFailed)
    }

    @Test
    fun `the book details offer shows once and Not now is final`() = runViewModelTest {
        local.stored = StoredBookOverride(BookDetailsOverride(title = "Device"), hasCover = false)
        val offer = SendEditsOfferViewModel("st", "b", getBook(ServerType.Storyteller), local, server)
        advanceUntilIdle()
        assertEquals(SendEditsOfferState.Step.Offer, offer.viewState.value.step)
        offer.onIntent(SendEditsOfferIntent.OnNotNow)
        assertEquals(SendEditsOfferState.Step.Hidden, offer.viewState.value.step)

        val again = SendEditsOfferViewModel("st", "b", getBook(ServerType.Storyteller), local, server)
        advanceUntilIdle()
        assertEquals(SendEditsOfferState.Step.Hidden, again.viewState.value.step)
    }

    @Test
    fun `the offer sends and a failure can be tried again`() = runViewModelTest {
        local.stored = StoredBookOverride(BookDetailsOverride(title = "Device"), hasCover = false)
        server.failure = ServerSaveFailure.Offline
        val offer = SendEditsOfferViewModel("st", "b", getBook(ServerType.Audiobookshelf), local, server)
        advanceUntilIdle()
        offer.onIntent(SendEditsOfferIntent.OnSend)
        advanceUntilIdle()
        assertEquals(SendEditsOfferState.Step.Failed, offer.viewState.value.step)
        server.failure = null
        offer.onIntent(SendEditsOfferIntent.OnSend)
        advanceUntilIdle()
        assertEquals(SendEditsOfferState.Step.Sent, offer.viewState.value.step)
    }

    @Test
    fun `no offer without device edits or without permission`() = runViewModelTest {
        val none = SendEditsOfferViewModel("st", "b", getBook(ServerType.Storyteller), local, server)
        advanceUntilIdle()
        assertEquals(SendEditsOfferState.Step.Hidden, none.viewState.value.step)

        local.stored = StoredBookOverride(BookDetailsOverride(title = "Device"), hasCover = false)
        server.permission = DetailsEditPermission.Missing
        val refused = SendEditsOfferViewModel("st", "b", getBook(ServerType.Storyteller), local, server)
        advanceUntilIdle()
        assertEquals(SendEditsOfferState.Step.Hidden, refused.viewState.value.step)
    }

    private fun viewModel(type: ServerType) =
        EditDetailsViewModel("st", "b", { done++ }, getBook(type), local, server, NoServers, LinkedEditHolder(), NoBooks)

    private fun getBook(
        type: ServerType,
        downloaded: Boolean = false,
        missing: Boolean = false,
    ): GetBookByUuidUseCase {
        val book = fakeServerBook("b", type, title = "Old", serverId = "st", author = "Ann Lee").let { if (downloaded) it.copy(isLocal = true) else it }
        val repository = object : ServerBooksRepository {
            override val serverId = "st"
            override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flowOf(Ok(listOf(book)))
            override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flow {
                if (missing) emit(Err(AppError.NotFoundError(uuid)))
                if (missing) awaitCancellation()
                delay(100)
                emit(Ok(book))
            }
            override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
            override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(emptyList())
        }
        return GetBookByUuidUseCase(object : AuthenticatedRepositoryProvider {
            override fun observeBooksRepositories(): Flow<List<ServerBooksRepository>> = flowOf(listOf(repository))
            override suspend fun getBooksRepositories(): List<ServerBooksRepository> = listOf(repository)
            override suspend fun getBooksRepository(serverId: String) = repository
            override suspend fun getReaderRepository(serverId: String): ServerReaderRepository? = null
            override fun observeSeriesRepositories(): Flow<List<ServerSeriesRepository>> = flowOf(emptyList())
            override suspend fun getSeriesRepositories(): List<ServerSeriesRepository> = emptyList()
        })
    }

    private fun runViewModelTest(block: suspend TestScope.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            block()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class FakeServerDetails : ServerBookDetailsRepository {
        var permission = DetailsEditPermission.Allowed
        var askedPermission: String? = null
        var failure: ServerSaveFailure? = null
        val saves = mutableListOf<BookDetailsFields>()
        val originals = mutableListOf<BookDetailsFields>()
        var sends = 0
        private val declined = mutableSetOf<String>()
        override suspend fun permission(serverId: String) = permission.also { askedPermission = serverId }
        override suspend fun save(
            serverId: String, bookUuid: String, original: BookDetailsFields, edited: BookDetailsFields, cover: CoverEdit,
        ): ServerSaveFailure? {
            saves += edited
            originals += original
            return failure
        }
        override suspend fun sendDeviceEdits(serverId: String, bookUuid: String): ServerSaveFailure? {
            sends++
            return failure
        }
        override fun isSendOfferDeclined(serverId: String, bookUuid: String) = "$serverId|$bookUuid" in declined
        override fun declineSendOffer(serverId: String, bookUuid: String) { declined += "$serverId|$bookUuid" }
    }

    private class FakeLocalOverrides : BookOverridesRepository {
        var stored: StoredBookOverride? = null
        var saves = 0
        override suspend fun get(serverId: String, bookUuid: String) = stored
        override suspend fun save(serverId: String, bookUuid: String, override: BookDetailsOverride, cover: CoverEdit) { saves++ }
        override suspend fun reset(serverId: String, bookUuid: String) { stored = null }
    }
}
