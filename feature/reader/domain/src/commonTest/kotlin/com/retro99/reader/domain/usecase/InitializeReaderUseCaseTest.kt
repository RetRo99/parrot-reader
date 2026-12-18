package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.domain.usecase.ParrotCloudCopyFetcher
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.fakes.FakePositionDatabase
import com.retro99.reader.domain.fakes.FakeReaderRepository
import com.retro99.reader.domain.fakes.serverPosition
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.MediaResource
import com.retro99.server.api.RemoteFileAvailability
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.ServerSeriesRepository
import com.retro99.server.api.ServerType
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class InitializeReaderUseCaseTest {

    private val readerSettings = RecordingReaderSettingsRepository()
    private var readerRepository: ServerReaderRepository? = null
    private val syncRequests = mutableListOf<SyncRequest>()
    private val sync = object : SyncRepository {
        override suspend fun sync(): SyncResult = SyncResult.NotConfigured
        override suspend fun requestSync(request: SyncRequest): SyncResult {
            syncRequests += request
            return sync()
        }
    }

    @Test
    fun `a library book opens its device copy without the reader cache`() = runTest {
        // Given
        val classUnderTest = useCase(
            libraryBook(MediaResource(mediaType = "ebook", localPath = DEVICE_PATH)),
        )

        // When
        val result = classUnderTest(serverId = "local", bookUuid = BOOK_ID, bookType = BookType.EBOOK)

        // Then
        val data = requireNotNull(result.get())
        assertEquals(DEVICE_PATH, data.localEbookPath)
        assertEquals(BOOK_ID, data.bookUuid)
        assertTrue(readerSettings.cacheCalls.isEmpty(), "reader cache was used: ${readerSettings.cacheCalls}")
    }

    @Test
    fun `a library book without a device copy or a Parrot Cloud copy cannot be opened`() = runTest {
        // Given: no copy here and none available in Parrot Cloud
        val fetched = mutableListOf<String>()
        val classUnderTest = useCase({ libraryBook(MediaResource(mediaType = "ebook")) }) { libraryBookId, _ ->
            fetched += libraryBookId
            true
        }

        // When
        val result = classUnderTest(serverId = "local", bookUuid = BOOK_ID, bookType = BookType.EBOOK)

        // Then
        assertIs<AppError.NotFoundError>(result.getError())
        assertEquals(emptyList(), fetched)
        assertTrue(readerSettings.cacheCalls.isEmpty(), "reader cache was used: ${readerSettings.cacheCalls}")
    }

    @Test
    fun `a library book whose Parrot Cloud download fails cannot be opened`() = runTest {
        // Given
        val classUnderTest = useCase(
            libraryBook(
                MediaResource(
                    mediaType = "ebook",
                    remoteAvailability = RemoteFileAvailability.Available,
                ),
            ),
        )

        // When
        val result = classUnderTest(serverId = "local", bookUuid = BOOK_ID, bookType = BookType.EBOOK)

        // Then
        assertIs<AppError.NotFoundError>(result.getError())
        assertTrue(readerSettings.cacheCalls.isEmpty(), "reader cache was used: ${readerSettings.cacheCalls}")
    }

    @Test
    fun `a library book only in Parrot Cloud downloads and then opens`() = runTest {
        // Given: Resume on a book whose only copy is in Parrot Cloud
        var book = libraryBook(MediaResource(mediaType = "ebook", remoteAvailability = RemoteFileAvailability.Available))
        val fetched = mutableListOf<String>()
        val classUnderTest = useCase({ book }) { libraryBookId, mediaType ->
            fetched += "$libraryBookId/$mediaType"
            book = libraryBook(
                MediaResource(mediaType = "ebook", localPath = DEVICE_PATH, remoteAvailability = RemoteFileAvailability.Available),
            )
            true
        }

        // When
        val result = classUnderTest(serverId = "local", bookUuid = BOOK_ID, bookType = BookType.EBOOK)

        // Then
        assertEquals(listOf("$BOOK_ID/ebook"), fetched)
        val data = requireNotNull(result.get())
        assertEquals(DEVICE_PATH, data.localEbookPath)
        assertFalse(data.downloadedAtOpen)
        assertEquals(SyncTriggerReason.BOOK_OPEN, syncRequests.single().reason)
        assertEquals(SyncScope.Books(setOf(BOOK_ID)), syncRequests.single().scope)
    }

    @Test
    fun `a downloaded server book opens at the saved chapter without waiting for the server`() = runTest {
        // The server lists the ebook but left the file path empty and is now unreachable.
        readerSettings.cachedPath = CACHED_PATH
        val repository = FakeReaderRepository("abs", remoteDelayMs = 30_000, remoteFails = true)
        repository.local[BOOK_ID] = serverPosition(BOOK_ID, "abs", totalProgression = 0.67, href = "chapter-3.xhtml")
        readerRepository = repository
        val classUnderTest = useCase(
            ServerBook(
                uuid = BOOK_ID,
                serverId = "abs",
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
                ebookFilepath = null,
                serverType = ServerType.Audiobookshelf,
            ),
        )

        // When
        val result = classUnderTest(serverId = "abs", bookUuid = BOOK_ID, bookType = BookType.EBOOK)

        // Then
        val data = requireNotNull(result.get())
        assertEquals(CACHED_PATH, data.localEbookPath)
        assertEquals("chapter-3.xhtml", assertIs<ReadingProgressResult.Resolved>(data.progressResult).position?.locatorHref)
        assertEquals(0, repository.remoteFetches)
        assertTrue(data.downloadedAtOpen)
        assertTrue(syncRequests.isEmpty())
    }

    private fun useCase(book: ServerBook): InitializeReaderUseCase = useCase({ book }) { _, _ -> false }

    private fun useCase(book: () -> ServerBook, fetcher: ParrotCloudCopyFetcher): InitializeReaderUseCase {
        val provider = SingleBookRepositoryProvider(book, readerRepository)
        return InitializeReaderUseCase(
            getBookByUuidUseCase = GetBookByUuidUseCase(provider),
            prepareEbookUseCase = PrepareEbookUseCase(readerSettings),
            getReaderSettingsUseCase = GetReaderSettingsUseCase(readerSettings),
            getReadingProgressWithConflictUseCase = GetReadingProgressWithConflictUseCase(
                repositoryProvider = provider,
                positionDatabase = FakePositionDatabase(),
                syncOutboxDatabase = com.retro99.reader.domain.fakes.FakeSyncOutboxDatabase(),
                progressAccountResolver = com.retro99.sync.domain.ProgressAccountResolver { it }, choices = com.retro99.reader.domain.usecase.PositionChoiceStore(com.retro99.preferences.testing.InMemoryPreferences())
            ),
            parrotCloudCopyFetcher = fetcher,
            syncNowUseCase = SyncNowUseCase(sync),
        )
    }

    private fun libraryBook(resource: MediaResource) = ServerBook(
        uuid = BOOK_ID,
        serverId = "local",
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
        isLocal = true,
        serverType = ServerType.Local,
        libraryBookId = BOOK_ID,
        mediaResources = listOf(resource),
    )

    private class SingleBookRepositoryProvider(
        private val book: () -> ServerBook,
        private val readerRepository: ServerReaderRepository?,
    ) : AuthenticatedRepositoryProvider {
        private val repository = object : ServerBooksRepository {
            override val serverId = book().serverId
            override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flow { emit(Ok(listOf(book()))) }
            override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flow { emit(Ok(book())) }
            override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
            override suspend fun searchBooks(query: String) = Ok(listOf(book()))
        }

        override fun observeBooksRepositories(): Flow<List<ServerBooksRepository>> =
            flowOf(listOf(repository))
        override suspend fun getBooksRepositories() = listOf(repository)
        override suspend fun getBooksRepository(serverId: String) = repository
        override suspend fun getReaderRepository(serverId: String): ServerReaderRepository? = readerRepository
        override fun observeSeriesRepositories(): Flow<List<ServerSeriesRepository>> = emptyFlow()
        override suspend fun getSeriesRepositories(): List<ServerSeriesRepository> = emptyList()
    }

    private class RecordingReaderSettingsRepository : ReaderSettingsRepository {
        val cacheCalls = mutableListOf<String>()
        var cachedPath: String? = null

        override suspend fun prepareEbook(
            bookUuid: String,
            ebookFilePath: String,
            bookType: BookType,
        ): AppResult<String> {
            cacheCalls += "prepareEbook"
            return cachedPath?.let { Ok(it) } ?: Err(AppError.UnknownError(Throwable("reader cache")))
        }

        override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> =
            flowOf(ReaderSettingsDomainModel())
        override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel) = Ok(Unit)
        override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = emptyFlow()
        override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>) = Ok(Unit)

        override suspend fun isEbookCached(bookUuid: String, bookType: BookType): Boolean {
            cacheCalls += "isEbookCached"
            return false
        }

        override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean {
            cacheCalls += "deleteEbookCache"
            return false
        }

        override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = null
        override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = emptyFlow()
        override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
        override fun clearCurrentlyReading() = Unit
    }

    private companion object {
        const val BOOK_ID = "66666666-6666-4666-8666-666666666666"
        const val DEVICE_PATH = "/library/book_ebook.epub"
        const val CACHED_PATH = "/cache/ebooks/book-EBOOK"
    }
}
