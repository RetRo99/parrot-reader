package com.retro99.saved.ui.library

import androidx.lifecycle.ViewModelStore
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.LinkDecision
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudRegistrationResult
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.ResolveSavedBookOpenUseCase
import com.retro99.saved.domain.PendingSavedJump
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedFilter
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.usecase.DeleteSavedItemUseCase
import com.retro99.saved.domain.usecase.ObserveAllSavedItemsUseCase
import com.retro99.saved.domain.usecase.ObserveSavedSyncStateUseCase
import com.retro99.saved.domain.usecase.RestoreSavedItemUseCase
import com.retro99.saved.domain.usecase.SaveSavedItemsUseCase
import com.retro99.saved.domain.usecase.SetSavedItemTagUseCase
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.MediaResource
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.ServerSeriesRepository
import com.retro99.server.api.ServerType
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncStatus
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** A source that has answered with no books: the lookup ends as soon as every source answered (QA-BUG-2355). */
private val emptySource = object : ServerBooksRepository {
    override val serverId = "empty"
    override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flowOf(Ok(emptyList()))
    override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = error("unused")
    override suspend fun saveBook(book: ServerBook): CompletableResult = error("unused")
    override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = error("unused")
}

@OptIn(ExperimentalCoroutinesApi::class)
class NotesHighlightsViewModelTest {

    private class FakeSavedItemsRepository : SavedItemsRepository {
        val items = MutableSharedFlow<List<SavedItem>>(replay = 1)
        override fun observeForBook(bookKeys: Set<String>, bookUuids: Set<String>): Flow<List<SavedItem>> = items
        override fun observeAll(): Flow<List<SavedItem>> = items
        override suspend fun get(id: String): SavedItem? = null
        override suspend fun save(items: List<SavedItem>) = Unit
        override suspend fun delete(id: String): SavedItem? = null
        override suspend fun addTag(itemId: String, tag: String) = Unit
        override suspend fun removeTag(itemId: String, tag: String) = Unit
        override suspend fun getSnippetPending(bookUuid: String): List<SavedItem> = emptyList()
        override fun observePendingSyncCount(): Flow<Long> = MutableStateFlow(0L)
    }

    private class FakeCloudAccountRepository : CloudAccountRepository {
        val auth = MutableStateFlow<CloudAuthState>(CloudAuthState.SignedOut)
        override fun observeAuthState(): Flow<CloudAuthState> = auth
        override suspend fun currentAuthState(): CloudAuthState = auth.value
        override suspend fun <T> withProfileSession(localProfileId: String, operation: suspend () -> T): T = operation()
        override suspend fun register(localProfileId: String, email: String, password: String): CloudRegistrationResult = error("unused")
        override suspend fun signIn(localProfileId: String, email: String, password: String): CloudAccount = error("unused")
        override suspend fun signInWithGoogle(localProfileId: String): CloudAccount = error("unused")
        override suspend fun restoreSession(localProfileId: String): CloudAuthState = error("unused")
        override suspend fun signOut(localProfileId: String) = error("unused")
        override suspend fun deleteAccount(localProfileId: String) = error("unused")
    }

    private class FakeSyncRepository : SyncRepository {
        var requests = 0
        override suspend fun sync(): SyncResult = error("unused")
        override suspend fun requestSync(request: SyncRequest): SyncResult {
            requests++
            return SyncResult.NotConfigured
        }
        override fun observeStatus(): Flow<SyncStatus> = flowOf(SyncStatus.Idle())
    }

    private class FakeRepositoryProvider(
        private val repositories: Flow<List<ServerBooksRepository>> = flowOf(listOf(emptySource)),
    ) : AuthenticatedRepositoryProvider {
        override fun observeBooksRepositories(): Flow<List<ServerBooksRepository>> = repositories
        override suspend fun getBooksRepositories(): List<ServerBooksRepository> = emptyList()
        override suspend fun getBooksRepository(serverId: String): ServerBooksRepository? = null
        override suspend fun getReaderRepository(serverId: String): ServerReaderRepository? = null
        override fun observeSeriesRepositories(): Flow<List<ServerSeriesRepository>> = flowOf(emptyList())
        override suspend fun getSeriesRepositories(): List<ServerSeriesRepository> = emptyList()
    }

    private class FakeBookLinksRepository : BookLinksRepository {
        override fun observeLinks(): Flow<List<BookLink>> = flowOf(emptyList())
        override fun observeDecisions(): Flow<Map<String, LinkDecision>> = flowOf(emptyMap())
        override suspend fun link(first: CopyKey, second: CopyKey): AppResult<BookLink> = error("unused")
        override suspend fun unlink(copy: CopyKey, blockSuggestions: Boolean): CompletableResult = error("unused")
        override suspend fun decide(first: CopyKey, second: CopyKey, decision: LinkDecisionType): CompletableResult = error("unused")
    }

    private class FakeReaderSettingsRepository(private val cachedPath: String? = null) : ReaderSettingsRepository {
        override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> = error("unused")
        override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = flowOf(ReaderSettingsDomainModel())
        override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel): CompletableResult = error("unused")
        override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = flowOf(emptyList())
        override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>): CompletableResult = error("unused")
        override suspend fun getCachedMediaPath(bookUuid: String, bookType: BookType): String? = cachedPath
        override suspend fun isEbookCached(bookUuid: String, bookType: BookType): Boolean = false
        override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean = false
        override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = null
        override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = flowOf(null)
        override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
        override fun clearCurrentlyReading() = Unit
    }

    private class FakeSpine(private val entries: List<Pair<String, Long>> = emptyList()) : com.retro99.epub.api.EpubSpineReader {
        val paths = mutableListOf<String>()
        override suspend fun readSpineHrefs(filePath: String) = Ok(emptyList<String>())
        override suspend fun readReadingOrderHrefs(filePath: String) = Ok(emptyList<String>())
        override suspend fun readReadingOrderEntryLengths(filePath: String): AppResult<List<Pair<String, Long>>> {
            paths += filePath
            return Ok(entries)
        }
        override suspend fun readChapterSource(filePath: String, href: String) = Ok(null)
        override suspend fun readTableOfContents(filePath: String) = Ok(emptyList<com.retro99.epub.api.EpubTocEntry>())
    }

    private class FakeFileSharer(private val failing: Boolean = false) : FileSharer {
        override fun shareFile(filePath: String, mimeType: String, title: String?) = Unit
        override fun shareText(text: String, title: String?) = Unit
        override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) { if (failing) error("no app to share to") }
        override suspend fun saveImage(fileName: String, png: ByteArray) = Unit
        override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) = Unit
    }

    private val syncRepository = FakeSyncRepository()

    private fun test(
        repositoryProvider: AuthenticatedRepositoryProvider = FakeRepositoryProvider(),
        onOpenReader: (String, String, BookType) -> Unit = { _, _, _ -> },
        fileSharer: FileSharer = FakeFileSharer(),
        epubSpine: FakeSpine = FakeSpine(),
        readerSettings: FakeReaderSettingsRepository = FakeReaderSettingsRepository(),
        body: suspend TestScope.(FakeSavedItemsRepository, NotesHighlightsViewModel) -> Unit,
    ) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = FakeSavedItemsRepository()
        val viewModel = NotesHighlightsViewModel(
            initialBookKey = null,
            onBack = {},
            onOpenReader = onOpenReader,
            onOpenBookDetail = { _, _ -> },
            observeAllSavedItems = ObserveAllSavedItemsUseCase(repository),
            observeSyncState = ObserveSavedSyncStateUseCase(FakeCloudAccountRepository(), syncRepository, repository),
            deleteSavedItem = DeleteSavedItemUseCase(repository),
            restoreSavedItem = RestoreSavedItemUseCase(repository),
            resolveBookOpen = ResolveSavedBookOpenUseCase(
                GetBooksUseCase(repositoryProvider, FakeBookLinksRepository()),
                FakeReaderSettingsRepository(),
            ),
            pendingJump = PendingSavedJump(),
            fileSharer = fileSharer,
            saveSavedItems = SaveSavedItemsUseCase(repository),
            setSavedItemTag = SetSavedItemTagUseCase(repository),
            syncNow = SyncNowUseCase(syncRepository),
            epubSpine = epubSpine,
            readerSettings = readerSettings,
            bookLengths = object : com.retro99.books.domain.BookLengthsRepository {
                override fun observeAll() = flowOf(emptyMap<String, com.retro99.books.domain.BookLength>())
                override suspend fun save(bookUuid: String, length: com.retro99.books.domain.BookLength) = Unit
                override suspend fun savePositions(bookUuid: String, positions: Int) = Unit
                override suspend fun delete(bookUuid: String) = Unit
            },
        )
        val store = ViewModelStore().also { it.put("notes-highlights", viewModel) }
        try {
            body(repository, viewModel)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun savedPositionMetadataLoadsFromTheCachedBook() {
        if (!com.retro99.saved.ui.usesReadiumPositionProgression()) return
        val entries = listOf("chapter.xhtml" to 1024L, "next.xhtml" to 2048L)
        val spine = FakeSpine(entries)
        test(epubSpine = spine, readerSettings = FakeReaderSettingsRepository("/cached/book.epub")) { repository, viewModel ->
            val item = bookmark("book")
            repository.items.emit(listOf(item))
            runCurrent()
            assertEquals(entries, viewModel.viewState.value.positionEntries[item.book.key])
            assertEquals(listOf("/cached/book.epub"), spine.paths)
            repository.items.emit(emptyList())
            runCurrent()
            assertTrue(viewModel.viewState.value.positionEntries.isEmpty())
        }
    }

    @Test
    fun `loading until the first items arrive`() = test { repository, viewModel ->
        runCurrent()
        assertTrue(viewModel.viewState.value.isLoading)
        repository.items.emit(emptyList())
        runCurrent()
        assertFalse(viewModel.viewState.value.isLoading)
    }

    @Test
    fun `clear filters resets the query the type tab and the tag`() = test { repository, viewModel ->
        repository.items.emit(emptyList())
        runCurrent()
        viewModel.onIntent(NotesHighlightsIntent.Search("quote"))
        viewModel.onIntent(NotesHighlightsIntent.SetFilter(SavedFilter.Notes))
        viewModel.onIntent(NotesHighlightsIntent.SetTag("wit"))
        viewModel.onIntent(NotesHighlightsIntent.ClearFilters)
        val state = viewModel.viewState.value
        assertEquals("", state.query)
        assertEquals(SavedFilter.All, state.filter)
        assertNull(state.tag)
    }

    @Test
    fun `retry sync asks the sync domain for a manual sync`() = test { _, viewModel ->
        viewModel.onIntent(NotesHighlightsIntent.RetrySync)
        runCurrent()
        assertEquals(1, syncRepository.requests)
    }

    @Test
    fun `an older book lookup cannot move the notice away from the latest row`() {
        val held = CompletableDeferred<Unit>()
        test(holdFirstBookLookup(held)) { _, viewModel ->
            val older = bookmark("older")
            val latest = bookmark("latest")
            runCurrent()
            viewModel.onIntent(NotesHighlightsIntent.OpenItem(older))
            runCurrent()
            viewModel.onIntent(NotesHighlightsIntent.OpenItem(latest))
            runCurrent()
            assertEquals(latest.id, viewModel.viewState.value.unavailableItemId)

            held.complete(Unit)
            runCurrent()

            assertEquals(latest.id, viewModel.viewState.value.unavailableItemId)
        }
    }

    @Test
    fun `leaving a book discards a pending unavailable result`() {
        val held = CompletableDeferred<Unit>()
        test(holdFirstBookLookup(held)) { _, viewModel ->
            val item = bookmark("departed")
            runCurrent()
            viewModel.onIntent(NotesHighlightsIntent.OpenBook(item.book.key))
            viewModel.onIntent(NotesHighlightsIntent.OpenItem(item))
            runCurrent()
            viewModel.onIntent(NotesHighlightsIntent.Back)
            held.complete(Unit)
            runCurrent()

            assertNull(viewModel.viewState.value.bookKey)
            assertNull(viewModel.viewState.value.unavailableItemId)
        }
    }

    @Test
    fun `retrying the same missing book keeps its notice while the lookup runs`() {
        val entered = CompletableDeferred<Unit>()
        val held = CompletableDeferred<Unit>()
        test(secondBookLookup(entered, held)) { _, viewModel ->
            val item = bookmark("missing")
            runCurrent()
            viewModel.onIntent(NotesHighlightsIntent.OpenItem(item))
            runCurrent()
            assertEquals(item.id, viewModel.viewState.value.unavailableItemId)

            viewModel.onIntent(NotesHighlightsIntent.OpenItem(item))
            runCurrent()
            assertTrue(entered.isCompleted, "a repeat tap must still look up the book")
            assertEquals(item.id, viewModel.viewState.value.unavailableItemId)

            held.complete(Unit)
            runCurrent()
            assertEquals(item.id, viewModel.viewState.value.unavailableItemId)
        }
    }

    @Test
    fun `selecting a different item clears the earlier notice during lookup`() {
        val entered = CompletableDeferred<Unit>()
        val held = CompletableDeferred<Unit>()
        test(secondBookLookup(entered, held)) { _, viewModel ->
            val older = bookmark("older")
            val latest = bookmark("latest")
            runCurrent()
            viewModel.onIntent(NotesHighlightsIntent.OpenItem(older))
            runCurrent()
            assertEquals(older.id, viewModel.viewState.value.unavailableItemId)

            viewModel.onIntent(NotesHighlightsIntent.OpenItem(latest))
            runCurrent()
            assertTrue(entered.isCompleted)
            assertNull(viewModel.viewState.value.unavailableItemId)

            held.complete(Unit)
            runCurrent()
            assertEquals(latest.id, viewModel.viewState.value.unavailableItemId)
        }
    }

    @Test
    fun `a successful retry opens the book and clears the notice`() = retryWithBook(local = true)

    @Test
    fun `a retry that offers download clears the notice`() = retryWithBook(local = false)

    @Test
    fun `dismissing the notice for recovery discards a late reader open`() =
        retryWithBook(local = true, dismissForRecovery = true)

    private fun retryWithBook(local: Boolean, dismissForRecovery: Boolean = false) {
        val item = bookmark("recovering")
        val entered = CompletableDeferred<Unit>()
        val held = CompletableDeferred<Unit>()
        val opened = mutableListOf<Triple<String, String, BookType>>()
        val book = ServerBook(
            uuid = requireNotNull(item.book.uuid),
            serverId = "local",
            title = "Recovering book",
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
            libraryBookId = item.book.uuid,
            mediaResources = if (local) listOf(MediaResource("ebook", localPath = "/books/test.epub")) else emptyList(),
        )
        test(secondBookLookup(entered, held, book), onOpenReader = { serverId, id, type ->
            opened += Triple(serverId, id, type)
        }) { _, viewModel ->
            runCurrent()
            viewModel.onIntent(NotesHighlightsIntent.OpenItem(item))
            runCurrent()
            assertEquals(item.id, viewModel.viewState.value.unavailableItemId)

            viewModel.onIntent(NotesHighlightsIntent.OpenItem(item))
            runCurrent()
            assertTrue(entered.isCompleted)
            assertTrue(opened.isEmpty())
            assertNull(viewModel.viewState.value.downloadPrompt)

            if (dismissForRecovery) viewModel.onIntent(NotesHighlightsIntent.DismissUnavailable)
            held.complete(Unit)
            runCurrent()
            assertNull(viewModel.viewState.value.unavailableItemId)
            if (dismissForRecovery) {
                assertTrue(opened.isEmpty(), "recovery navigation should win over the held open")
                assertNull(viewModel.viewState.value.downloadPrompt)
            } else if (local) {
                assertEquals(listOf(Triple("local", item.book.uuid, BookType.EBOOK)), opened)
                assertNull(viewModel.viewState.value.downloadPrompt)
            } else {
                assertTrue(opened.isEmpty())
                assertEquals(item.book.uuid, viewModel.viewState.value.downloadPrompt?.bookUuid)
            }
        }
    }

    private fun secondBookLookup(
        entered: CompletableDeferred<Unit>,
        held: CompletableDeferred<Unit>,
        available: ServerBook? = null,
    ): AuthenticatedRepositoryProvider {
        val book = available?.let {
            object : ServerBooksRepository {
                override val serverId = "local"
                override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flowOf(Ok(listOf(it)))
                override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flowOf(Ok(it))
                override suspend fun saveBook(book: ServerBook): CompletableResult = error("unused")
                override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = error("unused")
            }
        }
        var subscriptions = 0
        return FakeRepositoryProvider(flow {
            // Library observation subscribes first, then first open and retry.
            if (++subscriptions == 3) {
                entered.complete(Unit)
                held.await()
                emit(listOfNotNull(book ?: emptySource))
            } else {
                emit(listOf(emptySource))
            }
        })
    }

    private fun holdFirstBookLookup(held: CompletableDeferred<Unit>): AuthenticatedRepositoryProvider {
        var subscriptions = 0
        return FakeRepositoryProvider(flow {
            // The first subscription observes the library. The next is the first OpenItem.
            if (++subscriptions == 2) held.await()
            emit(listOf(emptySource))
        })
    }

    private fun bookmark(id: String) = SavedItem(
        id = id,
        book = SavedBookRef(key = "library:$id", uuid = id, title = id, author = null),
        type = SavedItemType.Bookmark,
        location = SavedLocation(href = "chapter.xhtml", mediaType = null, progression = 0.5,
            totalProgression = null, position = null, chapterTitle = null),
        anchor = null,
        color = null,
        note = null,
        audio = null,
        snippetPending = false,
        createdAt = Instant.fromEpochMilliseconds(0),
        updatedAt = Instant.fromEpochMilliseconds(0),
        remoteRevision = null,
    )

    @Test
    fun `a failing export shows the failure and Export opens the sheet again`() = test(fileSharer = FakeFileSharer(failing = true)) { _, viewModel ->
        runCurrent()
        viewModel.onIntent(NotesHighlightsIntent.Export(com.retro99.saved.ui.HighlightExportFile(com.retro99.saved.domain.HighlightExportFormat.Markdown, "a.md", "text", "Highlights"), save = false))
        runCurrent()
        assertTrue(viewModel.viewState.value.exportFailed)
        assertFalse(viewModel.viewState.value.isExportVisible)

        viewModel.onIntent(NotesHighlightsIntent.OpenExport)
        runCurrent()
        assertFalse(viewModel.viewState.value.exportFailed)
        assertTrue(viewModel.viewState.value.isExportVisible)
    }
}
