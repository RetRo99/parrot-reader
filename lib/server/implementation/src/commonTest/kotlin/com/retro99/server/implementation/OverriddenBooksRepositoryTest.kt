@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.server.implementation

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.retro99.base.CoverOverrideUrl
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.BookOverrideSyncRow
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.api.overrides.CoverChange
import com.retro99.database.api.overrides.OverrideCover
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBookDetailsEdit
import com.retro99.server.api.ServerBookSeries
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class OverriddenBooksRepositoryTest {
    private val book = ServerBook(
        uuid = "b1", serverId = "st", title = "Pride and Prejudice", description = "<p>Old</p>",
        coverUrl = "https://st/cover.jpg", authors = listOf("Jane Austen"), narrators = emptyList(),
        series = listOf(ServerBookSeries("s1", "Austen", 2f)), tags = emptyList(),
        hasEbook = true, hasAudiobook = false, hasReadaloud = false, serverType = ServerType.Storyteller,
    )

    @Test
    fun editsReplaceOnlyTheFieldsTheyHold() {
        val edited = book.withOverride(BookOverrideEntity("storyteller:b1", title = "P&P", authors = "Ann Lee, , Bo Ray"))
        assertEquals("P&P", edited.title)
        assertEquals(listOf("Ann Lee", "Bo Ray"), edited.authors)
        assertEquals(book.series, edited.series)
        assertEquals(book.description, edited.description)
        assertEquals(book.coverUrl, edited.coverUrl)
    }

    @Test
    fun emptyEditsClearAndSeriesKeepsItsIdWhenTheNameIsTheSame() {
        val cleared = book.withOverride(BookOverrideEntity("storyteller:b1", authors = "", seriesName = "", description = ""))
        assertEquals(emptyList(), cleared.authors)
        assertEquals(emptyList(), cleared.series)
        assertNull(cleared.description)

        val renumbered = book.withOverride(BookOverrideEntity("storyteller:b1", seriesName = "austen", seriesNumber = "2.5"))
        assertEquals(listOf(ServerBookSeries("s1", "austen", 2.5f)), renumbered.series)
        val other = book.withOverride(BookOverrideEntity("storyteller:b1", seriesName = "Other", seriesNumber = ""))
        assertEquals(listOf(ServerBookSeries(null, "Other", null)), other.series)
    }

    @Test
    fun anEditedCoverGetsAnAddressThatChangesWithEverySave() {
        val first = book.withOverride(BookOverrideEntity("storyteller:b1", hasCover = true, updatedAt = 1)).coverUrl!!
        val second = book.withOverride(BookOverrideEntity("storyteller:b1", hasCover = true, updatedAt = 2)).coverUrl!!
        assertEquals("storyteller:b1", CoverOverrideUrl.parse(first))
        assertEquals(CoverOverrideUrl.parse(first), CoverOverrideUrl.parse(second))
        assertNotEquals(first, second)
    }

    @Test
    fun listsBookAndSearchReadEditsAndARefreshKeepsThem() = runTest {
        val source = SourceBooks(book)
        val overrides = FakeBookOverrides()
        val repository = OverriddenBooksRepository(source, overrides)
        overrides.saveOverride(BookOverrideEntity("storyteller:b1", title = "Mine"), CoverChange.Keep)

        assertEquals(listOf("Mine"), repository.getBooks().first().get()!!.map { it.title })
        assertEquals("Mine", repository.getBook("b1").first().get()!!.title)
        assertEquals(listOf("Mine"), repository.searchBooks("x").get()!!.map { it.title })

        // The server's details change: the edit stays, the rest follows the server.
        source.books.value = listOf(book.copy(title = "Server title", authors = listOf("New")))
        val refreshed = repository.getBooks().first().get()!!.single()
        assertEquals("Mine", refreshed.title)
        assertEquals(listOf("New"), refreshed.authors)

        overrides.deleteOverride("storyteller:b1")
        assertEquals("Server title", repository.getBooks().first().get()!!.single().title)
    }

    @Test
    fun noOpenProfileMeansNoEditsNotNoBooks() = runTest {
        val failing = object : BookOverridesDatabase by FakeBookOverrides() {
            override fun observeOverrides(): Flow<List<BookOverrideEntity>> = flow { error("No profile") }
        }
        val repository = OverriddenBooksRepository(SourceBooks(book), failing)
        assertEquals(listOf(book), repository.getBooks().first().get())
    }

    @Test
    fun editsOfAnotherSourceSameUuidDoNotApply() = runTest {
        val overrides = FakeBookOverrides()
        overrides.saveOverride(BookOverrideEntity("audiobookshelf:b1", title = "Mine"), CoverChange.Keep)
        val repository = OverriddenBooksRepository(SourceBooks(book), overrides)
        assertEquals(book.title, repository.getBooks().first().get()!!.single().title)
    }

    @Test
    fun theSourceTypeKeysBooksThatCarryNoneAndADeviceKeyStillApplies() = runTest {
        val overrides = FakeBookOverrides()
        val untyped = book.copy(serverType = null)
        overrides.saveOverride(BookOverrideEntity("storyteller:b1", title = "By type"), CoverChange.Keep)
        val typed = OverriddenBooksRepository(SourceBooks(untyped), overrides, serverType = ServerType.Storyteller)
        assertEquals("By type", typed.getBooks().first().get()!!.single().title)

        // Migration 57 keeps an edit whose source it could not tell under a device-only key.
        overrides.saveOverride(BookOverrideEntity("device:st:b1", title = "Kept"), CoverChange.Keep)
        val unknown = OverriddenBooksRepository(SourceBooks(untyped), overrides)
        assertEquals("Kept", unknown.getBooks().first().get()!!.single().title)
    }
    @Test
    fun aSavedEditMakesEveryOpenBookFlowReadTheServerAgain() = runTest {
        // Server sources read once and complete; a save must still reach screens that are already open.
        val source = object : ServerBooksRepository {
            var title = "Old"
            override val serverId = book.serverId
            override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flow { emit(Ok(listOf(book.copy(title = title)))) }
            override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flow { emit(Ok(book.copy(title = title))) }
            override suspend fun saveBook(book: ServerBook): CompletableResult = error("unused")
            override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = error("unused")
            override suspend fun saveDetails(uuid: String, edit: ServerBookDetailsEdit): CompletableResult {
                title = edit.title!!
                return Ok(Unit)
            }
        }
        val saved = MutableStateFlow(0)
        val screen = OverriddenBooksRepository(source, FakeBookOverrides(), saved)
        val seen = mutableListOf<String?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { screen.getBook(book.uuid).collect { seen += it.get()?.title } }
        assertEquals(listOf<String?>("Old"), seen)

        OverriddenBooksRepository(source, FakeBookOverrides(), saved).saveDetails(book.uuid, ServerBookDetailsEdit(title = "New"))

        assertEquals(listOf<String?>("Old", "New"), seen)
    }
}

private class SourceBooks(book: ServerBook) : ServerBooksRepository {
    val books = MutableStateFlow(listOf(book))
    override val serverId = "st"
    override fun getBooks(): Flow<AppResult<List<ServerBook>>> = books.map { Ok(it) }
    override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = books.map { Ok(it.first { b -> b.uuid == uuid }) }
    override suspend fun saveBook(book: ServerBook): CompletableResult = error("unused")
    override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(books.value)
}

internal class FakeBookOverrides : BookOverridesDatabase {
    private val rows = MutableStateFlow<List<BookOverrideEntity>>(emptyList())
    override fun observeOverrides(): Flow<List<BookOverrideEntity>> = rows
    override suspend fun getCover(key: String): OverrideCover? = null
    override suspend fun saveOverride(override: BookOverrideEntity, cover: CoverChange) {
        rows.value = rows.value.filterNot { it.key == override.key } + override
    }
    override suspend fun deleteOverride(key: String) {
        rows.value = rows.value.filterNot { it.key == key }
    }
    override suspend fun getUnsynced(): List<BookOverrideSyncRow> = emptyList()
    override suspend fun getCurrent(key: String): BookOverrideSyncRow? = null
    override suspend fun markSynced(sent: BookOverrideSyncRow, revision: Long) = Unit
    override suspend fun applyRemote(row: BookOverrideSyncRow, deleted: Boolean, revision: Long) = false
    override suspend fun clearAllData() {
        rows.value = emptyList()
    }
}
