package com.retro99.books.ui

import androidx.lifecycle.ViewModelStore
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.result.AppError
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.*
import com.retro99.books.domain.usecase.*
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.ui.detail.*
import com.retro99.books.ui.links.FakeBookLinksRepository
import com.retro99.books.ui.links.fakeRepositoryProvider
import com.retro99.books.ui.links.fakeServerBook
import com.retro99.cloudaccount.domain.CloudBookStorageState
import com.retro99.cloudaccount.domain.usecase.GetCurrentUploadRightsAttestationUseCase
import com.retro99.epub.api.EpubPageList
import com.retro99.epub.api.EpubPageListReader
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.RemoveUserPreferenceUseCase
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.BookDownloadManager
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.linked.RemoteCopyPositions
import com.retro99.reader.domain.model.BookFileLength
import com.retro99.reader.domain.progress.RemotePositionStore
import com.retro99.reader.domain.queue.*
import com.retro99.reader.domain.translate.CopyContentCache
import com.retro99.reader.domain.translate.TranslationCache
import com.retro99.reader.domain.usecase.*
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.dropbox.*
import com.retro99.server.api.MediaResource
import com.retro99.server.api.RemoteFileAvailability
import com.retro99.network.implementation.HttpClientProvider
import kotlinx.serialization.json.Json
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.usecase.*
import com.retro99.user.api.UserRegistry
import com.retro99.translations.StringRes
import resources.translations.book_detail_delete_failed
import kotlinx.coroutines.CancellationException
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.Test
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailViewModelTest {
    @Test fun `failed delete carries a could not delete message and keeps the book`() = withDetail { fixture ->
        fixture.failure = IllegalStateException("no such table: cast_quote")
        fixture.confirmDelete()
        assertEquals(StringRes.book_detail_delete_failed, fixture.vm.viewState.value.deleteLocalBookError)
        assertEquals(0, fixture.backs)
        assertEquals(listOf(fixture.queued), fixture.queue.entries.value)
        assertNotNull(fixture.vm.viewState.value.book)
        assertFalse(fixture.vm.viewState.value.showDeleteLocalBookConfirmation)
    }

    @Test fun `returned delete failure carries a message and keeps up next`() = withDetail { fixture ->
        fixture.returnedError = AppError.UnknownError(IllegalStateException("no such table: cast_quote"))
        fixture.confirmDelete()
        assertEquals(StringRes.book_detail_delete_failed, fixture.vm.viewState.value.deleteLocalBookError)
        assertEquals(0, fixture.backs)
        assertEquals(listOf(fixture.queued), fixture.queue.entries.value)
    }

    @Test fun `successful delete removes the book from up next and leaves once`() = withDetail { fixture ->
        fixture.confirmDelete()
        assertEquals(listOf("book"), fixture.deleted)
        assertEquals(1, fixture.backs)
        assertTrue(fixture.queue.entries.value.isEmpty())
        assertNull(fixture.vm.viewState.value.deleteLocalBookError)
    }

    @Test fun `delete failure can be shown again and a successful retry clears it`() = withDetail { fixture ->
        fixture.returnedError = AppError.UnknownError(IllegalStateException("storage unavailable"))
        fixture.confirmDelete()
        fixture.vm.onIntent(BookDetailIntent.OnDeleteLocalBookErrorShown)
        assertNull(fixture.vm.viewState.value.deleteLocalBookError)
        fixture.confirmDelete()
        assertEquals(StringRes.book_detail_delete_failed, fixture.vm.viewState.value.deleteLocalBookError)
        assertEquals(0, fixture.backs)
        fixture.returnedError = null
        fixture.confirmDelete()
        assertNull(fixture.vm.viewState.value.deleteLocalBookError)
        assertEquals(1, fixture.backs)
        assertTrue(fixture.queue.entries.value.isEmpty())
    }

    @Test fun `cancelled deletion does not report failure or delete the book`() = withDetail { fixture ->
        fixture.failure = CancellationException("page closed")
        fixture.confirmDelete()
        assertNull(fixture.vm.viewState.value.deleteLocalBookError)
        assertEquals(0, fixture.backs)
        assertEquals(listOf(fixture.queued), fixture.queue.entries.value)
    }

    @Test fun `open book details refreshes its estimate and uses the exact reader count`() = withDetail(localLength = true) { fixture ->
        assertEquals(BookFileLength(pages = 320, pagesEstimated = true, audioDurationMs = null), fixture.vm.viewState.value.fileLength)

        fixture.lengths.value = mapOf("book" to BookLength(words = 50_000))
        runCurrent()
        assertEquals(BookFileLength(pages = 200, pagesEstimated = true, audioDurationMs = null), fixture.vm.viewState.value.fileLength)

        fixture.lengths.value = mapOf("book" to BookLength(words = 50_000, positions = 180))
        runCurrent()
        assertEquals(BookFileLength(pages = 180, pagesEstimated = false, audioDurationMs = null), fixture.vm.viewState.value.fileLength)
    }

    @Test fun `removing a copied ebook clears translation targets from its linked identities`() = withDetail(cloudDownload = true) { fixture ->
        val ids = listOf("book", "linked", "unrelated")
        ids.forEach { fixture.preferences.putString(PreferencesKey.BookLanguageTarget(it), "de") }
        assertTrue(fixture.vm.viewState.value.linkedCopies.isEmpty())

        fixture.vm.onIntent(BookDetailIntent.OnDeleteCacheClicked(BookType.EBOOK))
        fixture.vm.onIntent(BookDetailIntent.OnDeleteCacheConfirmed)
        runCurrent()

        assertEquals(listOf("ebook"), fixture.removedDownloads)
        assertEquals(listOf(null, null, "de"), ids.map { fixture.preferences.getStringOrNull(PreferencesKey.BookLanguageTarget(it)) })
    }

    private fun withDetail(
        localLength: Boolean = false,
        cloudDownload: Boolean = false,
        body: TestScope.(Fixture) -> Unit,
    ) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val fixture = Fixture(this, localLength, cloudDownload)
            store.put("detail", fixture.vm)
            runCurrent()
            assertEquals(!cloudDownload, fixture.vm.viewState.value.libraryBookActions?.deleteFromDevice)
            body(fixture)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    private class Fixture(private val scope: TestScope, localLength: Boolean, cloudDownload: Boolean) {
        val lengths = MutableStateFlow(mapOf("book" to BookLength(words = 80_000)))
        var failure: Exception? = null
        var returnedError: AppError? = null
        var backs = 0
        val deleted = mutableListOf<String>()
        val queued = QueuedAudiobook("local", "book")
        val preferences = InMemoryPreferences()
        val removedDownloads = mutableListOf<String>()
        val queue = AudiobookQueue(preferences, FixedQueueProfile(), scope.backgroundScope).also { it.add(queued) }
        private val users = fake<UserRegistry> { name, _ -> when (name) {
            "getActiveProfileIdOrDefault" -> "default"
            else -> error("Unexpected UserRegistry.$name")
        } }
        private val registry = fake<ServerRegistry> { name, _ -> when (name) {
            "observeAllServers" -> flowOf(emptyList<Nothing>())
            "getAllServers" -> emptyList<Nothing>()
            else -> error("Unexpected ServerRegistry.$name")
        } }
        private val deviceBooks = object : DeviceLibraryRepository {
            override suspend fun isInParrotCloud(libraryBookId: String) = false
            override suspend fun deleteBookFromDevice(libraryBookId: String): CompletableResult {
                failure?.let { throw it }
                returnedError?.let { return Err(it) }
                deleted += libraryBookId
                return Ok(Unit)
            }
            override suspend fun keepDeviceFilesAsImports(libraryBookId: String): CompletableResult =
                error("Not used by device deletion")
            override fun observeLibraryBookIds() = flowOf(setOf("book"))
        }
        private val provider = fakeRepositoryProvider(
            fakeServerBook("book", ServerType.Local).copy(
                mediaResources = listOf(
                    if (cloudDownload) MediaResource("ebook", "book.epub", RemoteFileAvailability.Available)
                    else MediaResource("ebook", localFileMissing = true),
                ),
            ),
        )
        private val settings = fake<ReaderSettingsRepository> { name, _ -> when {
            name == "getReaderSettings" -> emptyFlow<Nothing>()
            name.startsWith("getCachedMediaPath") -> null
            else -> error("Unexpected ReaderSettingsRepository.$name")
        } }
        private val lengthSettings = if (localLength) fake<ReaderSettingsRepository> { name, args ->
            check(name.startsWith("getCachedMediaPath"))
            "book.epub".takeIf { args?.getOrNull(1) == BookType.EBOOK }
        } else settings
        private val pageListReader = object : EpubPageListReader {
            override suspend fun readPageList(filePath: String) =
                Ok(EpubPageList(readingOrder = listOf("chapter.xhtml"), pages = emptyList()))
        }
        private val downloads = fake<BookDownloadManager> { _, _ -> emptyFlow<Nothing>() }
        private val sync = fake<SyncRepository> { name, _ -> when (name) {
            "observeStatus" -> emptyFlow<Nothing>()
            else -> error("Unexpected SyncRepository.$name")
        } }
        private val links = FakeBookLinksRepository(
            if (cloudDownload) listOf(BookLink("link", setOf(CopyKey(CopySource.Library, "book"), CopyKey(CopySource.Storyteller, "linked"))))
            else emptyList(),
        )
        private val transfers = fake<BookFileTransferManager> { name, args -> when (name) {
            "observeForBook", "observeContentNotices" -> emptyFlow<Nothing>()
            "supportsUpload", "supportsAudiobookFiles" -> false
            "removeDownload" -> {
                assertEquals("book", args?.get(1))
                removedDownloads += args?.get(2) as String
                Unit
            }
            else -> error("Unexpected BookFileTransferManager.$name")
        } }
        private val removePreference = RemoveUserPreferenceUseCase(preferences, users)
        private val conflict = GetReadingProgressWithConflictUseCase(provider, fake(), fake(), fake(), PositionChoiceStore(preferences))
        val vm = BookDetailViewModel(
            serverId = "local", bookUuid = "book",
            onNavigateToReader = { _, _, _, _, _, _ -> }, onNavigateToSeriesDetail = { _, _ -> },
            onBack = { backs++ }, onNavigateToLinkPicker = { _, _ -> },
            onNavigateToBookDetail = { _, _ -> }, onNavigateToPositions = { _, _, _ -> },
            observeBookWithProgressUseCase = ObserveBookWithProgressUseCase(
                provider, settings,
                fake { name, _ -> when (name) {
                    "observeAllPositions" -> flowOf(emptyList<Nothing>())
                    else -> error("Unexpected position source $name")
                } }, RemotePositionStore(provider), conflict,
                fake { _, _ -> flowOf(emptyMap<String, Nothing>()) }, preferences,
            ),
            downloadMediaUseCase = DownloadMediaUseCase(downloads),
            cancelDownloadUseCase = CancelDownloadUseCase(downloads),
            observeDownloadStateUseCase = ObserveDownloadStateUseCase(downloads),
            deleteMediaCacheUseCase = DeleteMediaCacheUseCase(downloads),
            toggleFavoriteUseCase = ToggleFavoriteUseCase(fake()),
            observeFavoriteUseCase = ObserveFavoriteUseCase(fake { _, _ -> flowOf(false) }),
            resolvePositionConflictUseCase = ResolvePositionConflictUseCase(fake(), fake(), PositionChoiceStore(preferences), registry, emptyList()),
            getReadingProgressWithConflictUseCase = conflict,
            syncNowUseCase = SyncNowUseCase(sync), observeSyncStatusUseCase = ObserveSyncStatusUseCase(sync),
            deleteBookFromDeviceUseCase = DeleteBookFromDeviceUseCase(deviceBooks, removePreference, registry, preferences) { },
            forgetReadAloudPlace = ForgetReadAloudPlaceUseCase(removePreference, registry, preferences),
            importEpubUseCase = ImportEpubUseCase(fake()),
            removeFromParrotCloudUseCase = RemoveFromParrotCloudUseCase(deviceBooks, transfers, fake()),
            bookFileTransferManager = transfers, cloudBookStorage = CloudBookStorageState({ false }, { false }),
            observeBookFileTransferUseCase = ObserveBookFileTransferUseCase(transfers),
            startBookFileUploadUseCase = StartBookFileUploadUseCase(transfers, GetCurrentUploadRightsAttestationUseCase(fake())),
            cancelBookFileTransferUseCase = CancelBookFileTransferUseCase(transfers),
            retryBookFileTransferUseCase = RetryBookFileTransferUseCase(transfers),
            startBookFileDownloadUseCase = StartBookFileDownloadUseCase(transfers),
            removeBookFileDownloadUseCase = RemoveBookFileDownloadUseCase(transfers),
            uploadRightsAttestationRepository = fake(),
            parrotCloudLibraryState = fake { _, _ -> flowOf(false) }, userRegistry = users,
            analytics = RecordingAnalytics(), observeLinkedCopiesUseCase = ObserveLinkedCopiesUseCase(GetBooksUseCase(provider, links), links),
            bookLinksRepository = links,
            unlinkCopyUseCase = UnlinkCopyUseCase(links),
            findLinkedResumeUseCase = FindLinkedResumeUseCase(fake(),
                TranslatePositionUseCase(fake(), CopyContentCache(fake(), fake()), TranslationCache(), fake(), fake()),
                fake(), RemoteCopyPositions(provider, fake()), fake()),
            resolveLinkedResumeUseCase = ResolveLinkedResumeUseCase(SaveReadingProgressUseCase(provider, fake()), fake()),
            serverRegistry = registry,
            dropboxLibraries = DropboxLibraries(registry, HttpClientProvider(fake(), Json, fake()), DropboxConfiguration("test"),
                fake(), fake(), DropboxStateStore(preferences) { "default" }, fake(), fake(), fake()),
            installationDeviceIdentity = fake(),
            finishMarksRepository = fake { _, _ -> emptyFlow<Nothing>() },
            readBookFileLength = ReadBookFileLengthUseCase(lengthSettings, pageListReader, fake(), fake(), fake { _, _ -> lengths }),
            readerSettingsRepository = settings, audiobookQueue = queue,
        )

        fun confirmDelete() {
            vm.onIntent(BookDetailIntent.OnDeleteLocalBookClicked)
            vm.onIntent(BookDetailIntent.OnDeleteLocalBookConfirmed)
            scope.runCurrent()
        }
    }
}

// Only interface boundaries are faked; unexpected calls fail instead of silently passing the test.
private inline fun <reified T> fake(crossinline call: (String, Array<out Any?>?) -> Any? = { name, _ ->
    error("Unexpected ${T::class.simpleName}.$name")
}): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
    call(method.name, args)
} as T
