package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.LinkDecision
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.MediaResource
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.ServerSeriesRepository
import com.retro99.server.api.ServerType
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class ResolveSavedBookOpenUseCaseTest {
    @Test
    fun `opens a downloaded library ebook without prompting to download`() = runTest {
        assertEquals(SavedBookOpenTarget.Open("local", "book-1", BookType.EBOOK), resolve(lateRepositories = false))
    }

    /** QA-BUG-2355: the library's first emission can be empty, before its sources have loaded. */
    @Test
    fun `a book that shows up after an empty first emission is still opened`() = runTest {
        assertEquals(SavedBookOpenTarget.Open("local", "book-1", BookType.EBOOK), resolve(lateRepositories = true))
    }

    /** QA-BUG-2355: a book that is on no source ends as Unavailable after the wait, it does not hang. */
    @Test
    fun `a book on no source is unavailable after the wait`() = runTest {
        assertEquals(SavedBookOpenTarget.Unavailable, resolve(lateRepositories = false, key = "library:missing"))
    }

    /** QA-BUG-2355: one source that never answers must not hold back the books on this phone. */
    @Test
    fun `a slow server does not hold back a book on this phone`() = runTest {
        assertEquals(SavedBookOpenTarget.Open("local", "book-1", BookType.EBOOK), resolve(lateRepositories = false, slowServer = true))
    }


    /** QA-BUG-2355 round 3: a copy that lives only on a slow server resolves to that copy, not Unavailable after 2 s. */
    @Test
    fun `a slow server holding the only copy resolves to that copy`() = runTest {
        val slowWithBook = serverRepository("slow") { flow { delay(5.seconds); emit(Ok(listOf(serverBook("slow")))); awaitCancellation() } }
        val target = resolveFrom(listOf(localRepository(withBook = false), slowWithBook), key = "storyteller:book-1")
        assertEquals(SavedBookOpenTarget.Download("slow", "book-1", "Slow book"), target)
        assertEquals(5_000L, testScheduler.currentTime)
    }

    @Test
    fun `a saved cloud library copy waits for the local library session to restore`() = runTest {
        val cloudOnly = serverBook("local").copy(title = "Cloud-only book", mediaResources = emptyList())
        val local = serverRepository(
            id = "local",
            book = { uuid ->
                assertEquals(cloudOnly.uuid, uuid)
                flow {
                    delay(10.seconds)
                    emit(Ok(cloudOnly))
                }
            },
        ) {
            flow {
                emit(Ok(emptyList()))
                delay(10.seconds)
                emit(Ok(listOf(cloudOnly)))
                awaitCancellation()
            }
        }

        val target = resolveFrom(listOf(local), key = "library:book-1")

        assertEquals(SavedBookOpenTarget.Download("local", "book-1", "Cloud-only book"), target)
        assertEquals(10_000L, testScheduler.currentTime)
    }

    /** QA-BUG-2355 round 3: Unavailable is said once every source has answered, a failed source counts as answered. */
    @Test
    fun `unavailable as soon as every source answered or failed`() = runTest {
        val failing = serverRepository("failing") { flow { emit(Err(AppError.NetworkError(RuntimeException("down")))); awaitCancellation() } }
        val target = resolveFrom(listOf(localRepository(withBook = false), failing), key = "library:missing")
        assertEquals(SavedBookOpenTarget.Unavailable, target)
        assertEquals(0L, testScheduler.currentTime)
    }

    /** QA-BUG-2355 round 3: an empty source list may be the placeholder before servers load, so it gets a short grace, not 30 s. */
    @Test
    fun `no sources at all is unavailable after a short grace`() = runTest {
        assertEquals(SavedBookOpenTarget.Unavailable, resolveFrom(emptyList(), key = "library:missing"))
        assertEquals(2_000L, testScheduler.currentTime)
    }

    /** QA-BUG-2355 round 3: a source that never answers ends the wait at the safety cap, it does not hang. */
    @Test
    fun `a source that never answers ends at the safety cap`() = runTest {
        val silent = serverRepository("silent") { flow { awaitCancellation() } }
        val target = resolveFrom(listOf(localRepository(withBook = false), silent), key = "library:missing")
        assertEquals(SavedBookOpenTarget.Unavailable, target)
        assertEquals(ResolveSavedBookOpenUseCase.SOURCE_ANSWER_CAP.inWholeMilliseconds, testScheduler.currentTime)
    }

    private suspend fun resolve(
        lateRepositories: Boolean,
        key: String = "library:book-1",
        slowServer: Boolean = false,
    ): SavedBookOpenTarget {
        val all = listOfNotNull(
            localRepository(withBook = true),
            if (slowServer) serverRepository("slow") { flow { awaitCancellation() } } else null,
        )
        return resolveFrom(all, key, lateRepositories)
    }

    private fun serverBook(serverId: String) = ServerBook(
        uuid = "book-1",
        serverId = serverId,
        title = if (serverId == "local") "Downloaded book" else "Slow book",
        description = null,
        coverUrl = null,
        authors = emptyList(),
        narrators = emptyList(),
        series = emptyList(),
        tags = emptyList(),
        hasEbook = true,
        hasAudiobook = false,
        hasReadaloud = false,
        isLocal = serverId == "local",
        serverType = if (serverId == "local") ServerType.Local else ServerType.Storyteller,
        libraryBookId = if (serverId == "local") "book-1" else null,
        mediaResources = if (serverId == "local") listOf(MediaResource("ebook", localPath = "/books/book-1.epub")) else emptyList(),
    )

    private fun localRepository(withBook: Boolean) = serverRepository(
        id = "local",
        book = { uuid ->
            flowOf(if (withBook && uuid == "book-1") Ok(serverBook("local")) else Err(AppError.NotFoundError("Missing book")))
        },
    ) {
        // Long-lived like the database-backed source it stands for: it answers, then keeps watching.
        flow { emit(Ok(if (withBook) listOf(serverBook("local")) else emptyList())); awaitCancellation() }
    }

    private fun serverRepository(
        id: String,
        book: (String) -> Flow<AppResult<ServerBook>> = { flow { awaitCancellation() } },
        books: () -> Flow<AppResult<List<ServerBook>>>,
    ) = object : ServerBooksRepository {
        override val serverId = id
        override fun getBooks(): Flow<AppResult<List<ServerBook>>> = books()
        override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = book(uuid)
        override suspend fun saveBook(book: ServerBook): CompletableResult = error("unused")
        override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = error("unused")
    }

    private suspend fun resolveFrom(
        all: List<ServerBooksRepository>,
        key: String,
        lateRepositories: Boolean = false,
    ): SavedBookOpenTarget {
        val provider = object : AuthenticatedRepositoryProvider {
            override fun observeBooksRepositories(): Flow<List<ServerBooksRepository>> =
                if (lateRepositories) flow { emit(emptyList()); emit(all) } else flowOf(all)
            override suspend fun getBooksRepositories(): List<ServerBooksRepository> = all
            override suspend fun getBooksRepository(serverId: String): ServerBooksRepository? = all.firstOrNull { it.serverId == serverId }
            override suspend fun getReaderRepository(serverId: String): ServerReaderRepository? = null
            override fun observeSeriesRepositories(): Flow<List<ServerSeriesRepository>> = flowOf(emptyList())
            override suspend fun getSeriesRepositories(): List<ServerSeriesRepository> = emptyList()
        }
        val links = object : BookLinksRepository {
            override fun observeLinks(): Flow<List<BookLink>> = flowOf(emptyList())
            override fun observeDecisions(): Flow<Map<String, LinkDecision>> = flowOf(emptyMap())
            override suspend fun link(first: CopyKey, second: CopyKey): AppResult<BookLink> = error("unused")
            override suspend fun unlink(copy: CopyKey, blockSuggestions: Boolean): CompletableResult = error("unused")
            override suspend fun decide(
                first: CopyKey,
                second: CopyKey,
                decision: LinkDecisionType,
            ): CompletableResult = error("unused")
        }
        val readerSettings = object : ReaderSettingsRepository {
            override suspend fun prepareEbook(
                bookUuid: String,
                ebookFilePath: String,
                bookType: BookType,
            ): AppResult<String> = error("unused")
            override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = error("unused")
            override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel): CompletableResult = error("unused")
            override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = error("unused")
            override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>): CompletableResult = error("unused")
            override suspend fun isEbookCached(bookUuid: String, bookType: BookType): Boolean = false
            override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean = false
            override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = null
            override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = flowOf(null)
            override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
            override fun clearCurrentlyReading() = Unit
        }
        val useCase = ResolveSavedBookOpenUseCase(GetBooksUseCase(provider, links), readerSettings)

        return useCase(key)
    }
}
