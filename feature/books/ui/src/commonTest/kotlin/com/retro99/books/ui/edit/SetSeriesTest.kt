package com.retro99.books.ui.edit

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
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "Set series…" for several books saves each one the way Edit details does. */
class SetSeriesTest {
    private val storyteller = fakeServerBook("b", ServerType.Storyteller, title = "Red", serverId = "st", author = "Ann Lee")
    private val library = fakeServerBook("l1", ServerType.Local, title = "Blue", serverId = "local", author = "Ann Lee")
    private val getBook = GetBookByUuidUseCase(fakeRepositoryProvider(storyteller, library))
    private val server = RecordingServerDetails()
    private val local = RecordingOverrides()

    private suspend fun set(serverId: String, uuid: String) = setSeries(getBook, local, server, serverId, uuid, "Colours")

    @Test
    fun `a server book is written to its server with only the series changed`() = runTest {
        assertEquals(DetailsSave.Saved, set("st", "b"))
        val (serverId, fields) = server.saves.single()
        assertEquals("st", serverId)
        assertEquals(BookDetailsFields("Red", "Ann Lee", "Colours", ""), fields)
        assertTrue(local.saved.isEmpty())
    }

    @Test
    fun `a library book keeps an edit of its series only`() = runTest {
        assertEquals(DetailsSave.Saved, set("local", "l1"))
        assertEquals(BookDetailsOverride(seriesName = "Colours", seriesNumber = ""), local.saved.single())
        assertTrue(server.saves.isEmpty())
    }

    @Test
    fun `a server that refuses or a missing book is not saved`() = runTest {
        server.failure = ServerSaveFailure.Offline
        assertEquals(DetailsSave.Failed, set("st", "b"))
        assertEquals(DetailsSave.Failed, set("local", "gone"))
    }

    @Test
    fun `a server that does not allow edits is not written to`() = runTest {
        server.permission = DetailsEditPermission.Missing
        assertEquals(DetailsSave.NotAllowed, set("st", "b"))
        assertTrue(server.saves.isEmpty())
        assertTrue(local.saved.isEmpty())
    }

    @Test
    fun `a server book with an edit on this device sends nothing but the series`() = runTest {
        // The server save sends what differs from the server's details and then drops the device's edit:
        // a device title would go out with the series, or be lost. Such a book is left for Edit details.
        local.stored = StoredBookOverride(BookDetailsOverride(title = "My Red"), hasCover = false)
        assertEquals(DetailsSave.HasDeviceEdit, set("st", "b"))
        assertTrue(server.saves.isEmpty())
        local.stored = null
        set("st", "b")
        val (original, edited) = server.sent.single()
        assertEquals(original.copy(seriesName = "Colours", seriesNumber = ""), edited, "only the series differs from the server's own details")
    }

    @Test
    fun `a server book whose shown details cannot be read is still checked and saved`() = runTest {
        // A server save needs only the server's own details; the shown ones are for library books.
        val base = fakeRepositoryProvider(storyteller)
        val noShown = GetBookByUuidUseCase(object : AuthenticatedRepositoryProvider by base {
            override suspend fun getBooksRepository(serverId: String): ServerBooksRepository? = null
            override suspend fun getOriginalBooksRepository(serverId: String) = base.getBooksRepository(serverId)
        })
        suspend fun set() = setSeries(noShown, local, server, "st", "b", "Colours")
        server.permission = DetailsEditPermission.Missing
        assertEquals(DetailsSave.NotAllowed, set())
        server.permission = DetailsEditPermission.Allowed
        assertEquals(DetailsSave.Saved, set())
        assertEquals("Colours", server.sent.single().second.seriesName)
    }

    @Test
    fun `the notice counts each outcome and a blank name changes nothing`() = runTest {
        val outcomes = listOf(DetailsSave.Saved, DetailsSave.Failed, DetailsSave.NotAllowed, DetailsSave.HasDeviceEdit, DetailsSave.Saved)
        var at = 0
        val notice = setSeriesFor(outcomes.indices.toList(), " Colours ") { outcomes[at++] }
        assertEquals(com.retro99.books.ui.list.BulkNotice.SeriesSet(books = 2, seriesName = "Colours", failed = 1, notAllowed = 1, deviceEdits = 1), notice)
        assertEquals(null, setSeriesFor(listOf(1, 2), "  ") { error("not saved") })
        assertEquals(null, setSeriesFor(emptyList<Int>(), "Colours") { error("not saved") })
    }

    @Test
    fun `a book already in the series keeps its number and one from another series loses it`() {
        assertEquals(BookDetailsFields(seriesName = "Colours", seriesNumber = "2"), BookDetailsFields(seriesName = " colours", seriesNumber = "2").inSeries("Colours"))
        assertEquals(BookDetailsFields(seriesName = "Colours", seriesNumber = ""), BookDetailsFields(seriesName = "Shapes", seriesNumber = "2").inSeries(" Colours "))
    }

    @Test
    fun `suggestions are the known names that hold what is typed`() {
        val known = listOf("Colours", "colours", "Discworld", "The Colour of Magic", "Dune")
        assertEquals(emptyList(), seriesSuggestions(known, " "))
        assertEquals(listOf("Colours", "The Colour of Magic"), seriesSuggestions(known, "col"))
        assertEquals(listOf("Discworld", "Dune"), seriesSuggestions(known, "D"))
        assertEquals(emptyList(), seriesSuggestions(known, "colours"), "the name typed in full is not suggested")
        assertEquals(5, seriesSuggestions((1..9).map { "Saga $it" }, "saga").size)
    }

    private class RecordingServerDetails : ServerBookDetailsRepository {
        var failure: ServerSaveFailure? = null
        var permission = DetailsEditPermission.Allowed
        val saves = mutableListOf<Pair<String, BookDetailsFields>>()
        val sent = mutableListOf<Pair<BookDetailsFields, BookDetailsFields>>()
        override suspend fun permission(serverId: String) = permission
        override suspend fun save(
            serverId: String, bookUuid: String, original: BookDetailsFields, edited: BookDetailsFields, cover: CoverEdit,
        ): ServerSaveFailure? = failure.also { if (it == null) { saves += serverId to edited; sent += original to edited } }
        override suspend fun sendDeviceEdits(serverId: String, bookUuid: String): ServerSaveFailure? = null
        override fun isSendOfferDeclined(serverId: String, bookUuid: String) = false
        override fun declineSendOffer(serverId: String, bookUuid: String) = Unit
    }

    private class RecordingOverrides : BookOverridesRepository {
        val saved = mutableListOf<BookDetailsOverride>()
        var stored: StoredBookOverride? = null
        override suspend fun get(serverId: String, bookUuid: String): StoredBookOverride? = stored
        override suspend fun save(serverId: String, bookUuid: String, override: BookDetailsOverride, cover: CoverEdit) { saved += override }
        override suspend fun reset(serverId: String, bookUuid: String) = Unit
    }
}
