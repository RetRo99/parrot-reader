package com.retro99.books.ui.edit

import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.BookDetailsOverride
import com.retro99.books.domain.BookOverridesRepository
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.ServerBookDetailsRepository
import com.retro99.books.domain.ServerSaveFailure
import com.retro99.books.domain.StoredBookOverride
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.books.domain.usecase.ObserveLinkedCopiesUseCase
import com.retro99.books.ui.links.FakeBookLinksRepository
import com.retro99.books.ui.links.fakeRepositoryProvider
import com.retro99.books.ui.links.fakeServerBook
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** R6: after Save, book details offers the same change to the book's linked copies (N80-N86). */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkedEditsOfferTest {

    private val storyteller = fakeServerBook("b", ServerType.Storyteller, title = "Old", serverId = "st", author = "Ann Lee")
    private val abs = fakeServerBook("a1", ServerType.Audiobookshelf, title = "Old (audio)", serverId = "abs", author = "A. Lee")
    private val library = fakeServerBook("l1", ServerType.Local, title = "Old", serverId = "local", author = "Ann Lee")
    private val provider = fakeRepositoryProvider(storyteller, abs, library)
    private val links = FakeBookLinksRepository(
        listOf(
            BookLink(
                "link-1",
                setOf(CopyKey(CopySource.Storyteller, "b"), CopyKey(CopySource.Audiobookshelf, "a1"), CopyKey(CopySource.Library, "l1")),
            ),
        ),
    )
    private val holder = LinkedEditHolder()
    private val server = RecordingServerDetails()
    private val local = RecordingOverrides()

    @Test
    fun `saving offers the linked copies and changes only the edited field on each`() = runViewModelTest {
        saveTitle("New")
        val offer = offer()
        advanceUntilIdle()
        val shown = offer.viewState.value
        assertEquals(LinkedEditsOfferState.Step.Offer, shown.step)
        assertEquals(ServerType.Storyteller.displayName, shown.savedTo)
        assertEquals(setOf(BookHome.Audiobookshelf, BookHome.ThisDevice), shown.copies.toSet())

        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Done, offer.viewState.value.step)
        val (absId, absFields) = server.saves.last()
        assertEquals("abs", absId)
        assertEquals("New", absFields.title)
        assertEquals("A. Lee", absFields.authors, "the copy keeps its own authors")
        assertEquals(BookDetailsOverride(title = "New"), local.saved.single())
    }

    @Test
    fun `a copy that fails is named and Try again changes only it`() = runViewModelTest {
        saveTitle("New")
        val offer = offer()
        advanceUntilIdle()
        server.failure = ServerSaveFailure.Offline
        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.PartlyFailed, offer.viewState.value.step)
        assertEquals(listOf(BookHome.Audiobookshelf), offer.viewState.value.copies)
        assertEquals(listOf(BookHome.ThisDevice), offer.viewState.value.changed)

        server.failure = null
        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Done, offer.viewState.value.step)
        assertEquals(1, local.saved.size, "the library copy is not changed twice")
    }

    @Test
    fun `a server copy with an edit on this device is not offered and keeps its edit`() = runViewModelTest {
        // The server save sends every field that differs from the server's and then drops the device's
        // edit: the device's authors would go out with the title, unasked, or be lost.
        local.stored["abs"] = StoredBookOverride(BookDetailsOverride(authors = "My A. Lee"), hasCover = false)
        saveTitle("New")
        val offer = offer()
        advanceUntilIdle()
        assertEquals(listOf(BookHome.ThisDevice), offer.viewState.value.copies)
        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertTrue(server.saves.none { (id, _) -> id == "abs" }, "nothing goes to Audiobookshelf")
        assertEquals(listOf(BookHome.ThisDevice), offer.viewState.value.changed)
        assertEquals(LinkedEditsOfferState.Step.Done, offer.viewState.value.step)
        assertEquals(BookDetailsOverride(authors = "My A. Lee"), local.stored["abs"]?.details, "the device edit stays")
        assertEquals(0, local.resets)
    }

    @Test
    fun `a device edit made after the offer showed leaves that copy alone and says so`() = runViewModelTest {
        saveTitle("New")
        val offer = offer()
        advanceUntilIdle()
        local.stored["abs"] = StoredBookOverride(BookDetailsOverride(authors = "My A. Lee"), hasCover = false)
        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertTrue(server.saves.none { (id, _) -> id == "abs" }, "nothing goes to Audiobookshelf")
        assertEquals(listOf(BookHome.ThisDevice), offer.viewState.value.changed)
        assertEquals(LinkedEditsOfferState.Step.Done, offer.viewState.value.step)
        assertEquals(listOf(BookHome.Audiobookshelf), offer.viewState.value.withDeviceEdits)
        assertEquals(1, local.saved.size, "only the library copy is changed")
    }

    @Test
    fun `a server copy whose server denies edits is not changed`() = runViewModelTest {
        saveTitle("New")
        val offer = offer()
        advanceUntilIdle()
        server.permission = DetailsEditPermission.Missing
        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertTrue(server.saves.none { (id, _) -> id == "abs" }, "nothing goes to Audiobookshelf")
        assertEquals(listOf(BookHome.ThisDevice), offer.viewState.value.changed)
        assertEquals(LinkedEditsOfferState.Step.Done, offer.viewState.value.step)
        assertEquals(listOf(BookHome.Audiobookshelf), offer.viewState.value.notAllowed)
    }

    @Test
    fun `a server copy whose server is known to deny edits is not offered`() = runViewModelTest {
        saveTitle("New")
        server.permission = DetailsEditPermission.Missing
        val offer = offer()
        advanceUntilIdle()
        assertEquals(listOf(BookHome.ThisDevice), offer.viewState.value.copies)
    }

    @Test
    fun `a server copy whose permission cannot be read is still offered`() = runViewModelTest {
        saveTitle("New")
        server.permissionError = IllegalStateException("offline")
        val offer = offer()
        advanceUntilIdle()
        assertEquals(listOf(BookHome.ThisDevice, BookHome.Audiobookshelf), offer.viewState.value.copies)
    }

    @Test
    fun `Not now hides it and it is offered once per save`() = runViewModelTest {
        saveTitle("New")
        val offer = offer()
        advanceUntilIdle()
        offer.onIntent(LinkedEditsOfferIntent.OnNotNow)
        assertEquals(LinkedEditsOfferState.Step.Hidden, offer.viewState.value.step)
        val again = offer()
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Hidden, again.viewState.value.step)
        assertNull(holder.take("st", "b"))
    }

    @Test
    fun `the book page open before Save shows the offer and shows it again after the next Save`() = runViewModelTest {
        // The book page's offer outlives the trip to Edit details: it is made before the save.
        val offer = offer()
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Hidden, offer.viewState.value.step)
        saveTitle("New")
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Offer, offer.viewState.value.step)
        offer.onIntent(LinkedEditsOfferIntent.OnNotNow)
        saveTitle("Newer")
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Offer, offer.viewState.value.step)
        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertEquals("Newer", server.saves.last().second.title)
    }

    @Test
    fun `a save made while the copies are changing gets its own offer`() = runViewModelTest {
        saveTitle("New")
        val offer = offer()
        advanceUntilIdle()
        val slow = CompletableDeferred<Unit>()
        server.absGate = slow
        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Changing, offer.viewState.value.step)
        saveTitle("Newer")
        slow.complete(Unit)
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Offer, offer.viewState.value.step, "the first change ending does not hide the second save")
        assertEquals(setOf(BookHome.Audiobookshelf, BookHome.ThisDevice), offer.viewState.value.copies.toSet())
        offer.onIntent(LinkedEditsOfferIntent.OnChange)
        advanceUntilIdle()
        assertEquals(LinkedEditsOfferState.Step.Done, offer.viewState.value.step)
        assertEquals("Newer", server.saves.last { (id, _) -> id == "abs" }.second.title)
        assertEquals("Newer", local.saved.last().title)
    }

    @Test
    fun `withChanges keeps the copy's fields the edit left alone`() {
        val edit = LinkedEdit("st", "b", null, BookDetailsFields("Old", "Ann"), BookDetailsFields("Old", "Ann", seriesName = "Saga", seriesNumber = "2"), CoverEdit.Keep)
        assertEquals(
            BookDetailsFields("Copy title", "A.", "Saga", "2", "Its own blurb"),
            BookDetailsFields("Copy title", "A.", "", "", "Its own blurb").withChanges(edit),
        )
    }

    private suspend fun TestScope.saveTitle(title: String) {
        val edit = EditDetailsViewModel("st", "b", {}, GetBookByUuidUseCase(provider), local, server, NoServers, holder, GetBooksUseCase(provider, links))
        advanceUntilIdle()
        edit.onIntent(EditDetailsIntent.OnFieldsChanged(edit.viewState.value.fields.copy(title = title)))
        edit.onIntent(EditDetailsIntent.OnSave)
        advanceUntilIdle()
    }

    private fun offer() = LinkedEditsOfferViewModel(
        "st", "b", holder, ObserveLinkedCopiesUseCase(GetBooksUseCase(provider, links), links),
        GetBookByUuidUseCase(provider), local, server,
    )

    private fun runViewModelTest(block: suspend TestScope.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            block()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class RecordingServerDetails : ServerBookDetailsRepository {
        var failure: ServerSaveFailure? = null
        var permission = DetailsEditPermission.Allowed
        var permissionError: Exception? = null
        var absGate: CompletableDeferred<Unit>? = null
        val saves = mutableListOf<Pair<String, BookDetailsFields>>()
        override suspend fun permission(serverId: String) = permissionError?.let { throw it } ?: permission
        override suspend fun save(
            serverId: String, bookUuid: String, original: BookDetailsFields, edited: BookDetailsFields, cover: CoverEdit,
        ): ServerSaveFailure? {
            if (serverId == "abs") absGate?.await()
            return failure.also { if (it == null) saves += serverId to edited }
        }
        override suspend fun sendDeviceEdits(serverId: String, bookUuid: String): ServerSaveFailure? = null
        override fun isSendOfferDeclined(serverId: String, bookUuid: String) = false
        override fun declineSendOffer(serverId: String, bookUuid: String) = Unit
    }

    private class RecordingOverrides : BookOverridesRepository {
        val saved = mutableListOf<BookDetailsOverride>()
        val stored = mutableMapOf<String, StoredBookOverride>()
        var resets = 0
        override suspend fun get(serverId: String, bookUuid: String): StoredBookOverride? = stored[serverId]
        override suspend fun save(serverId: String, bookUuid: String, override: BookDetailsOverride, cover: CoverEdit) { saved += override }
        override suspend fun reset(serverId: String, bookUuid: String) { resets++ }
    }
}

/** No books, so no series to suggest. */
internal val NoBooks = GetBooksUseCase(com.retro99.books.ui.links.fakeRepositoryProvider(), FakeBookLinksRepository())

/** No server is signed in; the edit screen only asks whether Parrot Cloud is. */
internal object NoServers : ServerRegistry {
    override suspend fun getAllServers(): List<ServerConfig> = emptyList()
    override fun observeAllServers(): Flow<List<ServerConfig>> = flowOf(emptyList())
    override suspend fun getServer(serverId: String): ServerConfig? = null
    override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("unused")
    override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
    override suspend fun updateServer(config: ServerConfig) = error("unused")
    override suspend fun removeServer(serverId: String) = error("unused")
    override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = flowOf(emptyMap())
    override fun observeAuthState(serverId: String): Flow<ServerAuthState> = error("unused")
    override suspend fun isAuthenticated(serverId: String): Boolean = false
    override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = flowOf(emptyList())
    override suspend fun getAuthenticatedServers(): List<ServerConfig> = emptyList()
    override suspend fun saveCredentials(credentials: ServerCredentials) = error("unused")
    override suspend fun getCredentials(serverId: String): ServerCredentials? = null
    override suspend fun clearCredentials(serverId: String) = error("unused")
    override suspend fun clearAllCredentials() = error("unused")
    override suspend fun deactivateServer(serverId: String) = error("unused")
}
