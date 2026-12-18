package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookFinishMarksRepository
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.fakes.FakeBookLengths
import com.retro99.reader.domain.fakes.FakeRepositoryProvider
import com.retro99.reader.domain.fakes.serverPosition
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ObserveCurrentlyReadingUseCaseTest {

    @Test
    fun `deleting the book from the library takes away its continue-reading card`() = runTest {
        val reading = reading(LOCAL_SERVER_ID)
        val library = MutableStateFlow(listOf(reading.bookUuid, "other-book"))
        val useCase = useCase(FakeReaderSettings(reading), library, cleared = false)
        val seen = mutableListOf<CurrentlyReadingDomainModel?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { useCase().toList(seen) }

        library.value = listOf("other-book")

        assertEquals(listOf(reading, null), seen)
    }

    @Test
    fun `a book from another server keeps its card`() = runTest {
        val reading = reading("audiobookshelf")
        val useCase = useCase(FakeReaderSettings(reading), MutableStateFlow(emptyList()))

        assertEquals(reading, useCase().first())
    }

    @Test
    fun `a book of a removed server is not offered and the last-read library book stands in`() = runTest {
        val registry = Registry("dropbox-1")
        val useCase = useCase(
            FakeReaderSettings(reading("dropbox-1")),
            MutableStateFlow(listOf("old")),
            positions = listOf(position("old", at = 100, progression = 0.2)),
            registry = registry,
        )
        val seen = mutableListOf<CurrentlyReadingDomainModel?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { useCase().toList(seen) }
        assertEquals(reading("dropbox-1").bookUuid, seen.last()?.bookUuid)

        registry.servers.value = emptyList()

        assertEquals(fallback("old", 0.2), seen.last())
    }

    @Test
    fun `a book of a removed server with nothing else read shows no card`() = runTest {
        val useCase = useCase(FakeReaderSettings(reading("dropbox-1")), MutableStateFlow(emptyList()), registry = Registry())

        assertNull(useCase().first())
    }

    @Test
    fun `a registered server that is signed out keeps its card`() = runTest {
        // Registered, but the provider has no repository for it (signed out, offline or an expired token).
        val reading = reading("dropbox-1")
        val useCase = useCase(FakeReaderSettings(reading), MutableStateFlow(listOf("old")), registry = Registry("dropbox-1"))

        assertEquals(reading, useCase().first())
    }

    @Test
    fun `with no current book saved the last-read library book stands in`() = runTest {
        val useCase = useCase(
            FakeReaderSettings(null),
            MutableStateFlow(listOf("old", "new")),
            positions = listOf(position("old", at = 100, progression = 0.2), position("new", at = 200, progression = 0.4)),
        )

        assertEquals(fallback("new", 0.4), useCase().first())
    }

    @Test
    fun `a started Dropbox book stands in with no current book saved`() = runTest {
        val dropbox = CachedServerRepository("dropbox-1", listOf("dbx-book"))
        val useCase = ObserveCurrentlyReadingUseCase(
            FakeReaderSettings(null),
            FakeRepositoryProvider(books = listOf(LibraryRepository(MutableStateFlow(listOf("old"))), dropbox)),
            FakePositions(
                listOf(
                    position("old", at = 100, progression = 0.2),
                    serverPosition(bookUuid = "dbx-book", serverId = "dropbox-1", totalProgression = 0.01, timestamp = 200),
                ),
            ),
            FakeMarks(),
            FakeBookLengths(emptyMap()),
            Registry("dropbox-1"),
        )

        val seen = mutableListOf<CurrentlyReadingDomainModel?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { useCase().toList(seen) }

        assertEquals(fallback("dbx-book", 0.01).copy(serverId = "dropbox-1"), seen.last())
    }

    @Test
    fun `a saved current book wins over a newer reading position`() = runTest {
        val reading = reading(LOCAL_SERVER_ID)
        val useCase = useCase(
            FakeReaderSettings(reading),
            MutableStateFlow(listOf(reading.bookUuid, "newer")),
            positions = listOf(position(reading.bookUuid, at = 100), position("newer", at = 900)),
        )

        assertEquals(reading, useCase().first())
    }

    @Test
    fun `the fallback never shows a deleted book`() = runTest {
        val library = MutableStateFlow(listOf("old", "new"))
        val useCase = useCase(
            FakeReaderSettings(null),
            library,
            positions = listOf(position("old", at = 100), position("new", at = 200), position("deleted", at = 300)),
        )
        val seen = mutableListOf<CurrentlyReadingDomainModel?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { useCase().toList(seen) }

        library.value = listOf("old")
        library.value = emptyList()

        assertEquals(listOf(fallback("new"), fallback("old"), null), seen)
    }

    @Test
    fun `a current book cleared on purpose gets no fallback`() = runTest {
        val useCase = useCase(
            FakeReaderSettings(null),
            MutableStateFlow(listOf("book")),
            positions = listOf(position("book", at = 100)),
            cleared = true,
        )

        assertNull(useCase().first())
    }

    @Test
    fun `the card follows the book's newest reading position`() = runTest {
        // Given: the target was saved at 6% and reading went on to 12%
        val reading = reading(LOCAL_SERVER_ID).copy(totalProgression = 0.06)
        val positions = FakePositions(listOf(position(reading.bookUuid, at = 100, progression = 0.12)))
        val useCase = ObserveCurrentlyReadingUseCase(
            FakeReaderSettings(reading),
            FakeRepositoryProvider(books = listOf(LibraryRepository(MutableStateFlow(listOf(reading.bookUuid))))),
            positions,
            FakeMarks(),
            FakeBookLengths(),
            Registry(),
        )
        val seen = mutableListOf<CurrentlyReadingDomainModel?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { useCase().toList(seen) }

        // When: a later page is saved
        positions.state.value = listOf(position(reading.bookUuid, at = 200, progression = 0.2))

        // Then: the card shows each newer progress, not the 6% saved with the target
        assertEquals(listOf(0.12, 0.2), seen.map { it?.totalProgression })
    }

    @Test
    fun `a finished current book gives way to the most recently read unfinished book`() = runTest {
        val reading = reading(LOCAL_SERVER_ID)
        val useCase = useCase(
            FakeReaderSettings(reading),
            MutableStateFlow(listOf(reading.bookUuid, "old", "new")),
            positions = listOf(
                position("old", at = 100, progression = 0.2),
                position("new", at = 200, progression = 0.3),
                position(reading.bookUuid, at = 300, progression = 0.99),
            ),
        )

        assertEquals(fallback("new", 0.3), useCase().first())
    }

    @Test
    fun `a book finished by its stored words or by hand is passed over`() = runTest {
        // The Gift of the Magi: 5115 words, the last 2908 a licence, so 71% raw is the story's end.
        val magi = BookLength(words = 5115, backMatterWords = 2908)
        val useCase = useCase(
            FakeReaderSettings(null),
            MutableStateFlow(listOf("magi", "marked", "open")),
            positions = listOf(
                position("open", at = 100, progression = 0.2),
                position("marked", at = 200, progression = 0.4),
                position("magi", at = 300, progression = 0.71),
            ),
            marks = mapOf("marked" to BookFinishMark(finished = true, atMillis = 250)),
            lengths = mapOf("magi" to magi),
        )

        assertEquals(fallback("open", 0.2), useCase().first())
    }

    @Test
    fun `with every book finished Continue has no book`() = runTest {
        val reading = reading(LOCAL_SERVER_ID)
        val useCase = useCase(
            FakeReaderSettings(reading),
            MutableStateFlow(listOf(reading.bookUuid, "other")),
            positions = listOf(position(reading.bookUuid, at = 300, progression = 1.0), position("other", at = 100, progression = 0.99)),
        )

        assertNull(useCase().first())
    }

    @Test
    fun `the card carries the stored length for its shown percent`() = runTest {
        val magi = BookLength(words = 5115, backMatterWords = 2908)
        val reading = reading(LOCAL_SERVER_ID).copy(totalProgression = 0.3)
        val useCase = useCase(FakeReaderSettings(reading), MutableStateFlow(listOf(reading.bookUuid)), lengths = mapOf(reading.bookUuid to magi))

        val shown = useCase().first()
        assertEquals(magi, shown?.length)
        assertEquals(69, shown?.shownPercent)
    }

    private fun useCase(
        settings: FakeReaderSettings,
        library: MutableStateFlow<List<String>>,
        positions: List<ServerPosition> = emptyList(),
        cleared: Boolean = false,
        marks: Map<String, BookFinishMark> = emptyMap(),
        lengths: Map<String, BookLength> = emptyMap(),
        registry: ServerRegistry = Registry("audiobookshelf", "dropbox-1"),
    ) = ObserveCurrentlyReadingUseCase(
        settings.also { it.cleared = cleared },
        FakeRepositoryProvider(books = listOf(LibraryRepository(library))),
        FakePositions(positions),
        FakeMarks(marks),
        FakeBookLengths(lengths),
        registry,
    )

    private class Registry(vararg ids: String) : ServerRegistry {
        val servers = MutableStateFlow(ids.map { ServerConfig(it, it, ServerType.Dropbox, "", 0) })
        override fun observeAllServers(): Flow<List<ServerConfig>> = servers
        override suspend fun getAllServers() = servers.value
        override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = TODO()
        override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = TODO()
        override suspend fun updateServer(config: ServerConfig) = TODO()
        override suspend fun removeServer(serverId: String) = TODO()
        override suspend fun getServer(serverId: String): ServerConfig? = TODO()
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = TODO()
        override fun observeAuthState(serverId: String): Flow<ServerAuthState> = TODO()
        override suspend fun isAuthenticated(serverId: String): Boolean = TODO()
        override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = TODO()
        override suspend fun getAuthenticatedServers(): List<ServerConfig> = TODO()
        override suspend fun saveCredentials(credentials: ServerCredentials) = TODO()
        override suspend fun getCredentials(serverId: String): ServerCredentials? = TODO()
        override suspend fun clearCredentials(serverId: String) = TODO()
        override suspend fun clearAllCredentials() = TODO()
        override suspend fun deactivateServer(serverId: String) = TODO()
    }

    private class FakeMarks(marks: Map<String, BookFinishMark> = emptyMap()) : BookFinishMarksRepository {
        val state = MutableStateFlow(marks)
        override suspend fun mark(bookUuids: Collection<String>, finished: Boolean): Map<String, String?> = emptyMap()
        override suspend fun restore(previous: Map<String, String?>) = Unit
        override fun observe(bookUuid: String): Flow<BookFinishMark?> = state.map { it[bookUuid] }
        override fun observeAll(): Flow<Map<String, BookFinishMark>> = state
    }

    private fun position(uuid: String, at: Long, progression: Double? = null) =
        serverPosition(bookUuid = uuid, serverId = LOCAL_SERVER_ID, totalProgression = progression, timestamp = at)

    private fun fallback(uuid: String, progression: Double? = null) = CurrentlyReadingDomainModel(
        serverId = LOCAL_SERVER_ID,
        bookUuid = uuid,
        bookType = BookType.EBOOK,
        bookTitle = "Book",
        coverUrl = null,
        totalProgression = progression,
    )

    private class FakePositions(positions: List<ServerPosition>) : ServerPositionLocalSource {
        val state = MutableStateFlow(positions)
        override suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?> = Ok(null)
        override suspend fun savePosition(position: ServerPosition): CompletableResult = Ok(Unit)
        override suspend fun savePositionWithSync(position: ServerPosition, remoteAccountId: String): CompletableResult =
            Ok(Unit)
        override suspend fun getAllPositions(): AppResult<List<ServerPosition>> = Ok(state.value)
        override suspend fun deletePosition(bookUuid: String): CompletableResult = Ok(Unit)
        override fun observePosition(bookUuid: String): Flow<ServerPosition?> =
            state.map { all -> all.firstOrNull { it.bookUuid == bookUuid } }
        override fun observeAllPositions(): Flow<List<ServerPosition>> = state
    }

    private fun reading(serverId: String) = CurrentlyReadingDomainModel(
        serverId = serverId,
        bookUuid = "book-1",
        bookType = BookType.EBOOK,
        bookTitle = "Book",
        coverUrl = null,
        totalProgression = 0.65,
    )

    /** Same contract as the real library: a book it no longer lists is not found. */
    private class LibraryRepository(private val uuids: MutableStateFlow<List<String>>) : ServerBooksRepository {
        override val serverId = LOCAL_SERVER_ID
        override fun getBooks(): Flow<AppResult<List<ServerBook>>> = uuids.map { listed -> Ok(listed.map(::book)) }
        override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = uuids.map { listed ->
            if (uuid in listed) Ok(book(uuid)) else Err(AppError.NotFoundError("Book not found: $uuid"))
        }
        override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
        override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(emptyList())

        private fun book(uuid: String) = ServerBook(
            uuid = uuid,
            serverId = LOCAL_SERVER_ID,
            title = "Book",
            description = null,
            coverUrl = null,
            authors = emptyList(),
            narrators = emptyList(),
            series = emptyList(),
            tags = emptyList(),
            hasEbook = true,
            hasAudiobook = false,
            hasReadaloud = false,
            serverType = ServerType.Local,
        )
    }

    private class CachedServerRepository(override val serverId: String, private val uuids: List<String>) : ServerBooksRepository {
        override val answersFromCache = true
        private fun book(uuid: String) = ServerBook(
            uuid = uuid, serverId = serverId, title = "Book", description = null, coverUrl = null, authors = emptyList(),
            narrators = emptyList(), series = emptyList(), tags = emptyList(), hasEbook = true, hasAudiobook = false,
            hasReadaloud = false, serverType = ServerType.Dropbox,
        )
        override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flowOf(Ok(uuids.map(::book)))
        override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flowOf(Ok(book(uuid)))
        override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
        override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(emptyList())
    }

    private class FakeReaderSettings(private val reading: CurrentlyReadingDomainModel?) : ReaderSettingsRepository {
        var cleared = false
        override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> =
            error("not used")
        override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = emptyFlow()
        override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel) = Ok(Unit)
        override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = emptyFlow()
        override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>) = Ok(Unit)
        override suspend fun isEbookCached(bookUuid: String, bookType: BookType) = false
        override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType) = false
        override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = reading
        override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = flowOf(reading)
        override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
        override fun clearCurrentlyReading() = Unit
        override fun observeCurrentlyReadingCleared(): Flow<Boolean> = flowOf(cleared)
    }
}
