package com.retro99.books.ui.list

import resources.translations.read_link_unsupported_here
import resources.translations.read_later_shelf
import resources.translations.read_text_empty
import com.retro99.books.domain.BookOverridesRepository
import com.retro99.books.domain.ServerBookDetailsRepository
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.ui.edit.setSeries
import com.retro99.books.ui.edit.setSeriesFor
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.onFailure
import com.github.michaelbull.result.onSuccess
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.FeatureUsageAnalyticsEvent
import com.retro99.analytics.api.DiscoveryRoute
import com.retro99.analytics.api.DiscoveryDestination
import com.retro99.analytics.api.UsageOperation
import com.retro99.analytics.api.UsageAction
import com.retro99.analytics.api.logFeatureUsage
import com.retro99.analytics.api.trackUsageOperation
import com.retro99.analytics.api.ProductAnalyticsEvent
import com.retro99.analytics.api.ProductOutcome
import com.retro99.analytics.api.BackupErrorCategory
import com.retro99.analytics.api.SearchScope
import com.retro99.analytics.api.FeatureExposureTracker
import com.retro99.analytics.api.UsageFeature
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.BookAnalyticsEvent
import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.FeatureAction
import com.retro99.analytics.api.FeatureName
import com.retro99.analytics.api.FeatureUsed
import com.retro99.analytics.api.NavigationAnalyticsEvent
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.ui.model.entryLabels
import com.retro99.books.ui.model.importFailureMessage
import com.retro99.books.ui.model.importNotice
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import com.retro99.server.api.ServerRegistry
import com.retro99.base.result.log
import com.retro99.base.ui.BaseViewModel
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.AudiobookDraft
import com.retro99.books.domain.AudiobookImportOutcome
import com.retro99.books.domain.isAudioFileName
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.ReaderCapabilities
import com.retro99.books.domain.AutoBackupCoordinator
import com.retro99.books.domain.AutoBackupImportOutcome
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.base.result.AppError
import com.retro99.books.domain.model.BookWithProgressDomainModel
import com.retro99.books.domain.usecase.DeleteBookFromDeviceUseCase
import com.retro99.books.domain.usecase.ImportEpubUseCase
import com.retro99.books.domain.usecase.RemoveFromParrotCloudUseCase
import com.retro99.books.domain.usecase.StartBookFileUploadUseCase
import com.retro99.books.domain.usecase.ObserveAllFavoritesUseCase
import com.retro99.books.domain.usecase.ObserveLinkSuggestionsUseCase
import com.retro99.books.domain.usecase.ToggleFavoriteUseCase
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookListSettings
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.CloudBackupBook
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.cloudBackupBooks
import com.retro99.books.ui.model.cloudBackupUploadBookIds
import com.retro99.books.ui.model.RecentSearches
import com.retro99.books.ui.model.opensWholeLibrary
import com.retro99.books.ui.model.toUiModel
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.cloudaccount.domain.model.isActiveFor
import com.retro99.cloudaccount.domain.usecase.GetCloudStorageUsageUseCase
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.ObserveUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.SaveUserPreferenceUseCase
import com.retro99.reader.domain.usecase.ObserveAllBooksWithProgressUseCase
import com.retro99.user.api.UserRegistry
import com.retro99.catalogue.domain.CatalogueLibraryLookup
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncTriggerReason
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import com.retro99.books.domain.BookFinishMarksRepository
import com.retro99.books.domain.ShelvesRepository
import com.retro99.books.ui.model.withShelf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import org.koin.mp.KoinPlatform.getKoin
import com.retro99.reader.domain.tts.PreparedAudioStorage
import kotlin.time.TimeSource
import com.retro99.translations.StringRes
import resources.translations.books_audio_folder_empty
import resources.translations.books_audio_import_failed
import resources.translations.cloud_backup_reason_generic

@KoinViewModel
class BooksListViewModel(
    @InjectedParam private val onNavigateToBookDetail: (serverId: String, bookUuid: String) -> Unit,
    @Provided private val toggleFavoriteUseCase: ToggleFavoriteUseCase,
    @Provided private val observeAllFavoritesUseCase: ObserveAllFavoritesUseCase,
    @Provided private val importEpubUseCase: ImportEpubUseCase,
    @Provided private val audiobookImportManager: com.retro99.books.domain.AudiobookImportManager,
    @Provided private val observeAllBooksWithProgressUseCase: ObserveAllBooksWithProgressUseCase,
    @Provided private val analytics: Analytics,
    @Provided private val observeUserPreferenceUseCase: ObserveUserPreferenceUseCase,
    @Provided private val saveUserPreferenceUseCase: SaveUserPreferenceUseCase,
    @Provided private val bookFileTransferManager: BookFileTransferManager,
    @Provided private val getCloudStorageUsageUseCase: GetCloudStorageUsageUseCase,
    @Provided private val uploadRightsAttestationRepository: UploadRightsAttestationRepository,
    @Provided private val cloudProfileLinkRepository: CloudProfileLinkRepository,
    @Provided private val cloudAccountRepository: CloudAccountRepository,
    @Provided private val cloudBookStorage: CloudBookStorage,
    @Provided private val startBookFileUploadUseCase: StartBookFileUploadUseCase,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val observeLinkSuggestionsUseCase: ObserveLinkSuggestionsUseCase,
    @Provided private val autoBackupCoordinator: AutoBackupCoordinator,
    @Provided private val syncRepository: SyncRepository,
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val shelvesRepository: ShelvesRepository,
    @Provided private val finishMarksRepository: BookFinishMarksRepository,
    @Provided private val audiobookQueue: com.retro99.reader.domain.queue.AudiobookQueue,
    @Provided private val deleteBookFromDeviceUseCase: DeleteBookFromDeviceUseCase,
    @Provided private val removeFromParrotCloudUseCase: RemoveFromParrotCloudUseCase,
    @Provided private val getBookByUuid: GetBookByUuidUseCase,
    @Provided private val bookOverrides: BookOverridesRepository,
    @Provided private val serverBookDetails: ServerBookDetailsRepository,
    @Provided private val readAnything: com.retro99.books.domain.ReadAnythingImporter,
    @Provided private val catalogueLibrary: Lazy<CatalogueLibraryLookup>,
) : BaseViewModel<BooksListViewState, BooksListIntent>(BooksListViewState()) {

    private var currentBooks: List<BookWithProgressDomainModel> = emptyList()
    private var backupTransfersJob: Job? = null
    val searchFieldState = TextFieldState()
    private val featureExposure = FeatureExposureTracker(analytics, "books_library")
    private val searchReport = SettledSearchReport<Triple<String, BookFilterState, Int>>(viewModelScope, 700) { signature ->
        val state = viewState.value
        analytics.logEvent(ProductAnalyticsEvent.SearchResultsShown(
            scope = SearchScope.Library,
            count = signature.third,
            durationMs = 0,
            hasFilters = state.filterState.activeQuickFilters.isNotEmpty() || state.filterState.homeFilter != null,
        ))
    }
    private var bulkUndo: (suspend () -> Unit)? = null

    /** Resolved lazily, as BookDetailViewModel does, so a screen without it still deletes (RA-42). */
    private val preparedAudioStorage: PreparedAudioStorage by lazy {
        runCatching { getKoin().getOrNull<PreparedAudioStorage>() }.getOrNull() ?: PreparedAudioStorage.None
    }

    init {
        observeActiveCloudAccount()
        observeFilterSortSettings()
        observeBooks()
        observeFavorites()
        observeShelves()
        observeRecentSearches()
        observeLinkSuggestions()
        observeCloudBackupNoteDismissed()
        observeEntryLabels()
    }

    private var sharesStateFilter = false

    override fun onCleared() {
        // The filter was never stored: with no Library screen left the Series view has none to show.
        if (sharesStateFilter) LibraryStateFilter.shared.release(this)
    }

    /**
     * The Series view shows the filter in force and can clear it (QA-BUG-0900). Only the Library's own screen calls
     * this: the Add books page is a second view model of this class and must neither publish nor clear it (round 3).
     */
    fun shareStateFilterWithSeries() {
        if (sharesStateFilter) return
        sharesStateFilter = true
        LibraryStateFilter.shared.claim(this)
        viewState.map { it.openStateFilter }.distinctUntilChanged()
            .onEach { LibraryStateFilter.shared.publish(this, it) }.launchIn(viewModelScope)
        LibraryStateFilter.shared.state
            .onEach { published -> updateState { it.followingPublishedStateFilter(published) } }.launchIn(viewModelScope)
    }

    private fun observeEntryLabels() {
        serverRegistry.observeAllServers()
            .onEach { servers -> updateState { state -> state.copy(entryLabels = servers.entryLabels()) } }
            .launchIn(viewModelScope)
    }

    private fun observeLinkSuggestions() {
        observeLinkSuggestionsUseCase()
            .onEach { suggestions ->
                updateState { state -> state.copy(linkSuggestionCount = suggestions.size) }
            }
            .launchIn(viewModelScope)
    }

    private var addBooksVisit: Int? = null

    internal fun enterAddBooksVisit(visit: Int) {
        if (addBooksVisit != null && addBooksVisit != visit) {
            updateState { it.copy(importRefusal = null, importSummary = null, cloudBackupSnackbarBookCount = null) }
        }
        addBooksVisit = visit
    }

    override fun onIntent(intent: BooksListIntent) {
        when (intent) {
            BooksListIntent.OnLinkSuggestionsVisible -> featureExposure.expose(UsageFeature.LinkedCopies, true)
            BooksListIntent.OnScreenVisible -> {
                featureExposure.reset()
                searchReport.reset()
                featureExposure.expose(UsageFeature.LocalImport, true)
                if (viewState.value.supportsCloudBackup) featureExposure.expose(UsageFeature.Backup, true)
            }
            BooksListIntent.OnSearchResultsVisible -> reportSearchResults(settled = false)
            BooksListIntent.OnBackupFeatureVisible -> featureExposure.expose(UsageFeature.Backup, true)
            BooksListIntent.OnRefresh -> refreshProgressInfo()
            BooksListIntent.OnSearchActivated -> activateSearch()
            BooksListIntent.OnSearchKeyboardDismissed ->
                saveRecentSearch(viewState.value.searchQuery, onlyWithResults = true)
            BooksListIntent.OnSearchClosed -> closeSearch()
            is BooksListIntent.OnLibrarySearchScopeChanged -> updateState {
                it.copy(searchWholeLibrary = intent.wholeLibrary)
            }
            is BooksListIntent.OnSearchQueryChanged -> updateState {
                it.copy(searchQuery = intent.query)
            }
            is BooksListIntent.OnSearchSubmitted -> saveRecentSearch(intent.query)
            is BooksListIntent.OnRecentSearchSelected -> selectRecentSearch(intent)
            BooksListIntent.OnRecentSearchesCleared -> clearRecentSearches()
            is BooksListIntent.OnBookClicked -> {
                val state = viewState.value
                if (state.searchQuery.isNotBlank()) {
                    reportSearchResults(settled = true)
                    val index = state.filteredBooks.indexOfFirst { it.uuid == intent.book.uuid }
                    if (index >= 0) analytics.logEvent(ProductAnalyticsEvent.SearchResultSelected(SearchScope.Library, index))
                }
                saveRecentSearch(viewState.value.searchQuery)
                val route = when {
                    state.searchQuery.isNotBlank() -> DiscoveryRoute.Search
                    BookQuickFilter.FAVORITES in state.filterState.activeQuickFilters -> DiscoveryRoute.Favorites
                    state.filterState.activeQuickFilters.isNotEmpty() || state.filterState.homeFilter != null -> DiscoveryRoute.Filtered
                    else -> DiscoveryRoute.Library
                }
                analytics.logFeatureUsage(FeatureUsageAnalyticsEvent.DiscoverySelected(route, DiscoveryDestination.Book))
                onNavigateToBookDetail(intent.serverId, intent.bookUuid)
            }
            is BooksListIntent.OnFavoriteClicked -> toggleFavorite(intent.bookUuid)
            is BooksListIntent.OnImportBook -> importBook(intent.file, intent.openAfterImport)
            is BooksListIntent.OnReadText -> readText(intent.text)
            is BooksListIntent.OnDeviceFilesPicked -> importPickedFiles(intent.files, intent.openAfterImport)
            is BooksListIntent.OnFirstBookFilesPicked -> prepareFirstBookFiles(intent.files)
            BooksListIntent.OnFirstBookImportConfirmed -> {
                val selection = viewState.value
                updateState { it.copy(firstBookFiles = emptyList(), firstBookAudioDrafts = null) }
                if (selection.firstBookFiles.size == 1) {
                    importPickedFiles(selection.firstBookFiles, showFirstBookAdded = true)
                } else if (selection.firstBookFiles.isNotEmpty()) {
                    importFirstBookBatch(selection.firstBookFiles, selection.firstBookAudioDrafts)
                }
            }
            BooksListIntent.OnFirstBookImportDismissed -> updateState { it.copy(firstBookFiles = emptyList(), firstBookAudioDrafts = null) }
            BooksListIntent.OnFirstBookAddedDismissed -> updateState { it.copy(firstBookAdded = null, firstBookSkipped = 0) }
            is BooksListIntent.OnAudiobookFolderPicked -> planAudioFolder(intent.folder)
            BooksListIntent.OnAudiobookFolderConfirmed -> confirmAudioFolder()
            BooksListIntent.OnAudiobookFolderDismissed -> updateState { it.copy(audiobookDrafts = null) }
            BooksListIntent.OnImportSummaryDismissed -> updateState { it.copy(importSummary = null) }
            BooksListIntent.OnImportedBookOpened -> updateState { it.copy(importedBookToOpen = null) }
            BooksListIntent.OnCloudBackupClicked -> openCloudBackupSelection()
            BooksListIntent.OnCloudBackupNoteDismissed -> dismissCloudBackupNote()
            is BooksListIntent.OnCloudBackupBookToggled -> updateState { state ->
                state.copy(
                    selectedCloudBackupBookIds = if (intent.selected) {
                        state.selectedCloudBackupBookIds + intent.bookId
                    } else {
                        state.selectedCloudBackupBookIds - intent.bookId
                    },
                )
            }
            BooksListIntent.OnCloudBackupSelectAll -> updateState { state ->
                state.copy(selectedCloudBackupBookIds = state.cloudBackupBooks.mapTo(mutableSetOf()) { it.id })
            }
            BooksListIntent.OnCloudBackupSelectNone -> updateState {
                it.copy(selectedCloudBackupBookIds = emptySet())
            }
            is BooksListIntent.OnCloudBackupAttestationChanged -> updateState {
                it.copy(cloudBackupRightsAttested = intent.attested)
            }
            BooksListIntent.OnCloudBackupConfirmed -> addSelectedBooksToCloud()
            BooksListIntent.OnCloudBackupDismissed -> closeCloudBackupSelection()
            BooksListIntent.OnCloudBackupSnackbarDismissed -> updateState {
                it.copy(cloudBackupSnackbarBookCount = null)
            }
            BooksListIntent.OnImportRefusalSnackbarDismissed -> updateState {
                it.copy(importRefusal = null)
            }
            is BooksListIntent.OnImportBackupAttestationChanged -> updateState {
                it.copy(importBackupRightsAttested = intent.attested)
            }
            BooksListIntent.OnImportBackupConfirmed -> confirmImportedBookBackup()
            BooksListIntent.OnImportBackupDismissed -> dismissImportedBookBackupPrompt()
            is BooksListIntent.OnQuickFilterToggled -> toggleQuickFilter(intent.filter)
            is BooksListIntent.OnHomeFilterChanged -> setHomeFilter(intent.home)
            is BooksListIntent.OnShelfFilterSelected -> selectShelf(intent.shelfId)
            is BooksListIntent.OnStateFilterSelected -> {
                updateState { it.pickingState(intent.state) }
                saveFilterSortSettings()
            }
            is BooksListIntent.OnCompactChanged -> updateState { it.copy(isCompact = intent.compact) }
            is BooksListIntent.OnTagFilterSelected -> updateFilter { it.copy(tag = intent.tag) }
            is BooksListIntent.OnCreateShelf -> viewModelScope.launch {
                val id = shelvesRepository.createShelf(intent.name)
                // At Compact the row may not exist yet, so the new shelf opens and brings it.
                if (id != null && viewState.value.opensNewShelf(intent.open)) selectShelf(id, smart = false)
            }
            is BooksListIntent.OnRenameShelf -> viewModelScope.launch {
                shelvesRepository.renameShelf(intent.shelfId, intent.name)
            }
            is BooksListIntent.OnDeleteShelf -> {
                if (viewState.value.filterState.shelfId == intent.shelfId) selectShelf(null)
                viewModelScope.launch { shelvesRepository.deleteShelf(intent.shelfId) }
            }
            is BooksListIntent.OnSaveSmartShelf -> viewModelScope.launch {
                if (intent.shelfId == null) {
                    shelvesRepository.createSmartShelf(intent.name, intent.matchAll, intent.rules)?.let { selectShelf(it, smart = true) }
                } else {
                    shelvesRepository.updateSmartShelf(intent.shelfId, intent.name, intent.matchAll, intent.rules)
                }
            }
            is BooksListIntent.OnSmartEditorOpened -> updateState { it.copy(smartEditor = SmartEditorTarget(intent.shelfId)) }
            BooksListIntent.OnSmartEditorClosed -> updateState { it.copy(smartEditor = null) }
            is BooksListIntent.OnDeleteSmartShelf -> {
                if (viewState.value.filterState.shelfId == intent.shelfId) selectShelf(null)
                viewModelScope.launch { shelvesRepository.deleteSmartShelf(intent.shelfId) }
            }
            is BooksListIntent.OnReorderShelves -> viewModelScope.launch { shelvesRepository.reorderShelves(intent.shelfIds) }
            is BooksListIntent.OnReorderShelfBooks -> viewModelScope.launch {
                shelvesRepository.reorderShelfBooks(intent.shelfId, intent.bookUuids)
            }
            is BooksListIntent.OnSelectionStarted -> updateState { it.copy(isSelecting = true, selectedBookUuids = setOf(intent.bookUuid)) }
            BooksListIntent.OnSelectionModeEntered -> updateState { it.enteringSelection() }
            is BooksListIntent.OnSelectionToggled -> updateState { it.toggling(intent.bookUuid) }
            // Adds the shown books, or takes them off when all are picked; hidden picks stay.
            BooksListIntent.OnSelectAll -> updateState { it.withAllShownToggled() }
            BooksListIntent.OnSelectionCleared -> updateState { it.copy(isSelecting = false, selectedBookUuids = emptySet()) }
            is BooksListIntent.OnSelectionChanged -> updateState { it.withSelection(intent.bookUuids) }
            // Every bulk action acts only on the books the filtered result shows now.
            is BooksListIntent.OnBulkAddToShelves -> bulk(
                intent.bookUuids, { n, names -> BulkNotice.AddedToShelves(n, names) }, fromLibraryPicker = intent.fromLibraryPicker,
            ) { books ->
                val batch = shelvesRepository.addBooksToShelves(books, intent.shelfIds)
                val names = viewState.value.shelves.filter { it.id in intent.shelfIds }.map { it.name }
                batch.undo to names
            }
            is BooksListIntent.OnBulkSetTags -> bulk(intent.bookUuids, { n, _ -> BulkNotice.TagsSaved(n) }) { books ->
                shelvesRepository.setTags(books, intent.add, intent.remove).undo to Unit
            }
            is BooksListIntent.OnBulkRemoveFromShelf -> {
                val state = viewState.value
                val shelf = state.selectedShelf?.takeIf { it.id == intent.shelfId } ?: return
                val books = state.shownPicks(intent.bookUuids).intersect(shelf.bookUuids)
                if (books.isEmpty()) return
                viewModelScope.launch {
                    val batch = shelvesRepository.removeBooksFromShelf(shelf.id, books)
                    if (batch.changed > 0) {
                        val removedPicks = batch.removedBookUuids + state.books.filter { it.uuid in batch.removedBookUuids }
                            .flatMap { book -> book.linkedCopies.map { it.uuid } }
                        bulkUndo = batch.undo
                        updateState {
                            it.withSelection(it.selectedBookUuids - removedPicks)
                                .copy(bulkNotice = BulkNotice.RemovedFromShelf(batch.changed, shelf.name))
                        }
                    }
                }
            }
            is BooksListIntent.OnBulkMarkFinished -> bulk(intent.bookUuids, { n, _ -> BulkNotice.Marked(n, intent.finished) }) { books ->
                val previous = finishMarksRepository.mark(books, intent.finished)
                val undo: suspend () -> Unit = { finishMarksRepository.restore(previous) }
                undo to Unit
            }
            is BooksListIntent.OnBulkQueue -> {
                val picks = viewState.value.shownPicks(intent.bookUuids)
                val pick = viewState.value.filteredBooks.filter { it.uuid in picks }.queuePick()
                val entries = pick.books.map { com.retro99.reader.domain.queue.QueuedAudiobook(it.serverId, it.uuid) }
                val before = audiobookQueue.entries.value
                // Picked in list order, so Play next puts the first pick first.
                if (intent.playNext) entries.asReversed().forEach { audiobookQueue.playNext(it) } else entries.forEach { audiobookQueue.add(it) }
                bulkUndo = if (entries.isEmpty()) null else ({ audiobookQueue.restore(before) })
                updateState { it.copy(bulkNotice = BulkNotice.Queued(entries.size, intent.playNext, pick.notOnDevice)) }
            }
            is BooksListIntent.OnBulkSetSeries -> {
                val picks = viewState.value.shownPicks(intent.bookUuids)
                val books = viewState.value.filteredBooks.filter { it.uuid in picks }
                if (books.isEmpty() || intent.name.isBlank()) return
                bulkUndo = null
                viewModelScope.launch {
                    // Leaving the Library mid-run still finishes the books already asked for.
                    val notice = withContext(NonCancellable) {
                        setSeriesFor(books, intent.name) { book -> setSeries(getBookByUuid, bookOverrides, serverBookDetails, book.serverId, book.uuid, intent.name) }
                    }
                    updateState { it.copy(bulkNotice = notice) }
                }
            }
            is BooksListIntent.OnBulkDelete -> {
                if (viewState.value.bulkDeleting) return
                bulkUndo = null
                viewModelScope.launchBulkDelete(
                    intent.books,
                    deleteFromDevice = { book -> deleteBookFromDeviceUseCase(book.libraryBookId, bookUuid = book.uuid) },
                    removeFromParrotCloud = { id, mediaTypes -> removeFromParrotCloudUseCase(id, mediaTypes) },
                    preparedAudio = preparedAudioStorage,
                    update = ::updateState,
                    queue = audiobookQueue,
                )
            }
            BooksListIntent.OnBulkUndo -> {
                val undo = bulkUndo ?: return
                bulkUndo = null
                updateState { it.copy(bulkNotice = null) }
                viewModelScope.launch { undo() }
            }
            BooksListIntent.OnBulkNoticeDismissed -> {
                bulkUndo = null
                updateState { it.copy(bulkNotice = null) }
            }
            BooksListIntent.OnClearAllFilters -> clearAllFilters()
            BooksListIntent.OnClearQuickFilters -> clearQuickFilters()
            is BooksListIntent.OnSortChanged -> updateSort(intent.sortConfig)
            is BooksListIntent.OnViewModeChanged -> updateViewMode(intent.viewMode)
            is BooksListIntent.OnLibraryViewShown -> updateState {
                it.copy(
                    libraryView = intent.view,
                    compactLibrary = intent.compactLibrary,
                    libraryGroup = if (it.libraryView == intent.view) it.libraryGroup else null,
                )
            }
            is BooksListIntent.OnLibraryGroupOpened -> updateState { it.copy(libraryGroup = intent.group) }
            is BooksListIntent.OnLibraryOptionsApplied -> {
                updateState { state ->
                    state.copy(
                        filterState = intent.filter.copy(shelfId = state.filterState.shelfId),
                        stateFilter = intent.state,
                        sortConfig = intent.sort,
                        viewMode = intent.layout,
                    )
                }
                saveFilterSortSettings()
            }
        }
    }

    /**
     * Runs a bulk change on those of [requested] the filtered result shows now (hidden picks never),
     * then shows its undo bar. Nothing shown: nothing happens.
     */
    private fun <T> bulk(
        requested: Set<String>,
        notice: (Int, T) -> BulkNotice,
        fromLibraryPicker: Boolean = false,
        change: suspend (Set<String>) -> Pair<suspend () -> Unit, T>,
    ) {
        val state = viewState.value
        val books = if (fromLibraryPicker) requested.intersect(state.books.mapTo(HashSet()) { it.uuid }) else state.shownPicks(requested)
        if (books.isEmpty()) return
        viewModelScope.launch {
            val (undo, detail) = change(books)
            bulkUndo = undo
            updateState { it.copy(bulkNotice = notice(books.size, detail)) }
        }
    }

    private fun refreshProgressInfo() {
        viewModelScope.launch {
            updateState { it.copy(isRefreshing = true) }
            if (currentBooks.isNotEmpty()) {
                observeAllBooksWithProgressUseCase.fetchRemoteProgress(currentBooks)
            }
            updateState { it.copy(isRefreshing = false) }
        }
    }

    /** This navigation entry has its own view model. Its browsing choices never overwrite the ordinary shelf. */
    fun visitAllBooks(id: String) {
        updateState { state -> if (state.revealedBookId == id) state else state.allBooksVisit(id) }
    }

    internal suspend fun catalogueSourceNameForBook(id: String): String? = catalogueLibrary.value.sourceNameForBook(id)

    private fun activateSearch() {
        if (viewState.value.isSearchActive) return
        analytics.logEvent(NavigationAnalyticsEvent.SearchOpened(source = "books_list"))
        updateState { it.copy(isSearchActive = true, searchWholeLibrary = false) }
    }

    private fun closeSearch() {
        searchReport.reset()
        saveRecentSearch(viewState.value.searchQuery, onlyWithResults = true)
        searchFieldState.edit { delete(0, length) }
        updateState { it.closingSearch() }
    }

    private fun selectRecentSearch(intent: BooksListIntent.OnRecentSearchSelected) {
        searchFieldState.setTextAndPlaceCursorAtEnd(intent.query)
        if (intent.run) {
            updateState { it.copy(searchQuery = intent.query) }
            saveRecentSearch(intent.query)
        }
    }

    private fun saveRecentSearch(query: String, onlyWithResults: Boolean = false) {
        if (query.isBlank()) return
        if (onlyWithResults && viewState.value.filteredBooks.isEmpty()) return
        val updated = RecentSearches(viewState.value.recentSearches).with(query)
        updateState { it.copy(recentSearches = updated.queries) }
        saveUserPreferenceUseCase(PreferencesKey.RecentLibrarySearches, updated)
    }

    private fun clearRecentSearches() {
        updateState { it.copy(recentSearches = emptyList()) }
        saveUserPreferenceUseCase(PreferencesKey.RecentLibrarySearches, RecentSearches())
    }

    private fun reportSearchResults(settled: Boolean) {
        val state = viewState.value
        if (state.isLoading || state.error != null || state.searchQuery.isBlank()) return
        val signature = Triple(state.searchQuery, state.filterState, state.filteredBooks.size)
        if (settled) searchReport.flush(signature) else searchReport.offer(signature)
    }

    private fun toggleQuickFilter(filter: BookQuickFilter) {
        val isEnabling = filter !in viewState.value.filterState.activeQuickFilters
        analytics.logEvent(
            FeatureUsed(
                feature = FeatureName.LibraryFilter,
                action = if (isEnabling) FeatureAction.Enabled else FeatureAction.Disabled,
                screen = AppScreen.BooksLibrary,
                option = filter.toAnalyticsValue(),
            ),
        )
        updateState { state ->
            val currentFilters = state.filterState.activeQuickFilters
            val newFilters = if (filter in currentFilters) {
                currentFilters - filter
            } else {
                currentFilters + filter
            }
            state.copy(filterState = state.filterState.copy(activeQuickFilters = newFilters))
        }
        saveFilterSortSettings()
    }

    private fun setHomeFilter(home: BookHome?) {
        analytics.logEvent(
            FeatureUsed(
                feature = FeatureName.SourceFilter,
                action = FeatureAction.Changed,
                screen = AppScreen.BooksLibrary,
                option = home.toAnalyticsValue(),
            ),
        )
        updateState { state ->
            state.copy(filterState = state.filterState.copy(homeFilter = home))
        }
        saveFilterSortSettings()
    }

    private fun updateFilter(change: (BookFilterState) -> BookFilterState) {
        updateState { it.copy(filterState = change(it.filterState)) }
        saveFilterSortSettings()
    }

    private fun observeShelves() {
        shelvesRepository.observeShelves()
            .onEach { shelves -> updateState { it.copy(shelves = shelves).droppingEmptyStateFilter() } }
            .launchIn(viewModelScope)
        shelvesRepository.observeBookTags()
            .onEach { tags -> updateState { it.copy(bookTags = tags) } }
            .launchIn(viewModelScope)
        shelvesRepository.observeSmartShelves()
            .onEach { smart -> updateState { it.copy(smartShelves = smart).droppingEmptyStateFilter() } }
            .launchIn(viewModelScope)
        finishMarksRepository.observeAll()
            .onEach { marks -> updateState { it.copy(finishMarks = marks).droppingEmptyStateFilter() } }
            .launchIn(viewModelScope)
    }

    private fun selectShelf(shelfId: String?, smart: Boolean? = null) {
        updateState { it.pickingShelf(shelfId, smart) }
        saveFilterSortSettings()
    }

    /** Keeps the picked shelf: it is chosen in the shelves row, not in Filters. */
    private fun clearAllFilters() {
        updateState { it.copy(filterState = it.clearingFilters(), stateFilter = it.stateFilter.takeUnless { _ -> it.compactLibrary }) }
        saveFilterSortSettings()
    }

    private fun clearQuickFilters() {
        updateState { state ->
            state.copy(filterState = state.filterState.copy(activeQuickFilters = emptySet()))
        }
        saveFilterSortSettings()
    }

    private fun updateSort(sortConfig: BookSortConfig) {
        analytics.logEvent(
            FeatureUsed(
                feature = FeatureName.LibrarySort,
                action = FeatureAction.Changed,
                screen = AppScreen.BooksLibrary,
                option = sortConfig.toAnalyticsValue(),
            ),
        )
        updateState { it.copy(sortConfig = sortConfig) }
        saveFilterSortSettings()
    }

    private fun updateViewMode(viewMode: BookListViewMode) {
        analytics.logEvent(
            FeatureUsed(
                feature = FeatureName.LibraryViewMode,
                action = FeatureAction.Changed,
                screen = AppScreen.BooksLibrary,
                option = viewMode.toAnalyticsValue(),
            ),
        )
        updateState { it.copy(viewMode = viewMode) }
        saveFilterSortSettings()
    }

    private fun observeFilterSortSettings() {
        observeUserPreferenceUseCase<BookListSettings>(PreferencesKey.BookListFilterSort)
            .onEach { settings ->
                if (settings != null) {
                    val current = viewState.value
                    if (current.compactLibrary && current.revealedBookId == null && settings.opensWholeLibrary) closeSearch()
                    updateState { state ->
                        val restored = state.applyingSettings(settings)
                        if (state.revealedBookId == null) restored else restored.allBooksVisit(state.revealedBookId)
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    private fun saveFilterSortSettings() {
        val state = viewState.value
        if (state.revealedBookId != null) return
        val settings = BookListSettings(
            filterState = state.filterState,
            sortConfig = state.sortConfig,
            viewMode = state.viewMode,
        )
        saveUserPreferenceUseCase(PreferencesKey.BookListFilterSort, settings)
    }

    private fun observeRecentSearches() {
        observeUserPreferenceUseCase<RecentSearches>(PreferencesKey.RecentLibrarySearches)
            .onEach { recents ->
                updateState { it.copy(recentSearches = recents?.queries.orEmpty()) }
            }
            .launchIn(viewModelScope)
    }

    private fun observeCloudBackupNoteDismissed() {
        observeUserPreferenceUseCase<Boolean>(PreferencesKey.CloudBackupNoteDismissed)
            .onEach { dismissed ->
                updateState { it.copy(cloudBackupNoteDismissed = dismissed == true) }
            }
            .launchIn(viewModelScope)
    }

    /** Hidden for good; the action itself stays available on the Parrot Cloud screen. */
    private fun dismissCloudBackupNote() {
        updateState { it.copy(cloudBackupNoteDismissed = true) }
        saveUserPreferenceUseCase(PreferencesKey.CloudBackupNoteDismissed, true)
    }

    private var observedBackupTransferBookIds: Set<String> = emptySet()

    private fun observeBackupTransfers(books: List<BookUiModel>) {
        val bookIds = books.cloudBackupUploadBookIds()
        if (bookIds == observedBackupTransferBookIds) return
        observedBackupTransferBookIds = bookIds
        backupTransfersJob?.cancel()
        if (bookIds.isEmpty()) {
            updateState { it.copy(uploadingBookIds = emptySet(), activeCloudUploads = emptyMap()) }
            return
        }
        val transferFlows = bookIds.map { bookId ->
            bookFileTransferManager.observeForBook(PARROT_CLOUD_SERVER_ID, bookId)
        }
        backupTransfersJob = combine(transferFlows) { transferLists ->
            bookIds.zip(transferLists.asList())
                .mapNotNull { (bookId, transfers) ->
                    val activeUploads = transfers.filter { transfer ->
                        transfer.direction == "upload" && transfer.isActive
                    }
                    bookId.takeIf { activeUploads.isNotEmpty() }?.let { it to activeUploads }
                }
                .toMap()
        }
            .distinctUntilChanged()
            .onEach { activeUploads ->
                updateState {
                    it.copy(
                        uploadingBookIds = activeUploads.keys,
                        activeCloudUploads = activeUploads,
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    private fun toggleFavorite(bookUuid: String) {
        val currentIsFavorite = viewState.value.favoriteBookUuids.contains(bookUuid)
        viewModelScope.launch {
            toggleFavoriteUseCase(bookUuid).onSuccess {
                analytics.logEvent(
                    FeatureUsed(
                        feature = FeatureName.Favorites,
                        action = if (currentIsFavorite) FeatureAction.Removed else FeatureAction.Added,
                        screen = AppScreen.BooksLibrary,
                    ),
                )
            }
        }
    }

    private fun observeFavorites() {
        observeAllFavoritesUseCase()
            .onEach { favoriteUuids ->
                updateState {
                    it.copy(favoriteBookUuids = favoriteUuids)
                }
            }
            .launchIn(viewModelScope)
    }

    private var hasInitiallyFetchedRemoteProgress = false

    private fun observeBooks() {
        val started = TimeSource.Monotonic.markNow()
        var initialReported = false
        observeAllBooksWithProgressUseCase()
            .onStart {
                updateState { it.copy(isLoading = true, error = null) }
            }
            .onEach { result ->
                result
                    .onSuccess { booksWithProgress ->
                        if (!initialReported) {
                            initialReported = true
                            analytics.logFeatureUsage(FeatureUsageAnalyticsEvent.LibraryLoadCompleted(
                                ProductOutcome.Succeeded, started.elapsedNow().inWholeMilliseconds, booksWithProgress.size,
                            ))
                        }
                        currentBooks = booksWithProgress

                        if (!hasInitiallyFetchedRemoteProgress && booksWithProgress.isNotEmpty()) {
                            hasInitiallyFetchedRemoteProgress = true
                            viewModelScope.launch {
                                observeAllBooksWithProgressUseCase.fetchRemoteProgress(booksWithProgress)
                            }
                        }

                        val uiBooks = booksWithProgress.map { it.book.toUiModel() }
                        val progressInfo = booksWithProgress
                            .filter { it.progressInfo != null }
                            .associate { it.book.uuid to it.progressInfo!!.toUiModel() }

                        updateState {
                            it.copy(
                                books = uiBooks,
                                bookProgressInfo = progressInfo,
                                isLoading = false,
                                isRefreshing = false,
                                error = null,
                            ).droppingEmptyStateFilter()
                        }
                        observeBackupTransfers(uiBooks)
                    }
                    .onFailure { error ->
                        if (!initialReported) {
                            initialReported = true
                            analytics.logFeatureUsage(FeatureUsageAnalyticsEvent.LibraryLoadCompleted(
                                ProductOutcome.Failed, started.elapsedNow().inWholeMilliseconds, 0,
                            ))
                        }
                        error.log(
                            analytics,
                            DiagnosticContext(
                                screen = "books_library",
                                action = "load",
                                operation = "load_books",
                                stage = "library_query",
                                outcome = "failed",
                                reasonCode = "books_load_failed",
                            ),
                        )
                        updateState {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                error = error,
                            )
                        }
                    }
            }
            .launchIn(viewModelScope)
    }

    private var firstBookPlanning: Job? = null

    private fun prepareFirstBookFiles(files: List<PlatformFile>) {
        firstBookPlanning?.cancel()
        val audio = files.filter { ReaderCapabilities.importsAudiobooks && isAudioFileName(it.name) }
        if (audio.size <= 1) {
            updateState { it.copy(firstBookFiles = files, firstBookAudioDrafts = null) }
            return
        }
        firstBookPlanning = viewModelScope.launch {
            val drafts = try {
                audiobookImportManager.planPickedFiles(audio).takeIf { it.isNotEmpty() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            updateState { it.copy(firstBookFiles = files, firstBookAudioDrafts = drafts) }
        }
    }

    private fun importFirstBookBatch(files: List<PlatformFile>, audioDrafts: List<AudiobookDraft>?) {
        viewModelScope.launch {
            updateState { it.importStarted() }
            val (audio, books) = files.partition { ReaderCapabilities.importsAudiobooks && isAudioFileName(it.name) }
            val audioOutcomes = if (audio.isEmpty()) emptyList() else copyAudioDrafts {
                audioDrafts ?: audiobookImportManager.planPickedFiles(audio)
            }
            val added = audioOutcomes.filterIsInstance<AudiobookImportOutcome.Added>()
                .map { ImportedBookToOpen(it.libraryBookId, BookType.AUDIOBOOK) }
                .toMutableList()
            val audioSummary = audiobookImportSummary(audioOutcomes)
            val audioFailures = if (audioOutcomes.isEmpty()) {
                audio.map { it.name to StringRes.books_audio_import_failed }
            } else audioSummary.failed
            if (books.isNotEmpty()) updateState { it.copy(audiobookProgress = null) }

            runImportBatch(
                files = books,
                nameOf = { it.name },
                importOne = { file ->
                    var outcome: ImportOutcome = ImportOutcome.Added
                    importOne(file)
                        .onSuccess { imported ->
                            if (imported.alreadyOnShelf) {
                                outcome = ImportOutcome.AlreadyOnShelf
                            } else {
                                added += ImportedBookToOpen(imported.libraryBookId, importedBookTypeToOpen(imported.mediaType))
                            }
                        }
                        .onFailure { error -> outcome = ImportOutcome.Failed(importFailureMessage(error)) }
                    outcome
                },
                onStart = {},
                onFinished = { summary ->
                    val firstBook = added.singleOrNull()
                    val total = ImportBatchSummary(
                        added.size,
                        summary.alreadyOnShelf + audioSummary.alreadyOnShelf,
                        summary.failed + audioFailures,
                    )
                    updateState {
                        it.copy(
                            isImporting = false,
                            audiobookProgress = null,
                            firstBookAdded = firstBook,
                            firstBookSkipped = if (firstBook != null) total.alreadyOnShelf + total.failed.size else 0,
                            importSummary = total.takeIf { firstBook == null },
                        )
                    }
                },
            )
        }
    }

    private fun importPickedFiles(
        files: List<PlatformFile>,
        openAfterImport: Boolean = false,
        showFirstBookAdded: Boolean = false,
    ) {
        // Tracks form an audiobook. Mixed picks keep their separate book and audiobook imports.
        val (audio, books) = files.partition { ReaderCapabilities.importsAudiobooks && isAudioFileName(it.name) }
        if (audio.isNotEmpty()) importAudio(showFirstBookAdded) { audiobookImportManager.planPickedFiles(audio) }
        when (books.size) {
            0 -> Unit
            1 -> importBook(books.single(), openAfterImport, showFirstBookAdded)
            else -> importBooks(books)
        }
    }

    private fun importBook(file: PlatformFile, openAfterImport: Boolean, showFirstBookAdded: Boolean = false) {
        viewModelScope.launch {
            updateState { it.importStarted() }
            importOne(file)
                .onSuccess { imported ->
                    // Opening the book says enough; otherwise a book that was already there is named as such.
                    if (!openAfterImport) importNotice(imported)?.let { message -> updateState { it.copy(importRefusal = message) } }
                    if (openAfterImport || showFirstBookAdded && !imported.alreadyOnShelf) {
                        val book = ImportedBookToOpen(imported.libraryBookId, importedBookTypeToOpen(imported.mediaType))
                        updateState {
                            if (openAfterImport) it.copy(isImporting = false, importedBookToOpen = book)
                            else it.copy(isImporting = false, firstBookAdded = book)
                        }
                    }
                }
                .onFailure { error -> updateState { it.copy(importRefusal = importFailureMessage(error)) } }
            updateState { it.copy(isImporting = false) }
        }
    }

    /** Pasted text through the TXT import, onto the Read later shelf, then open. A link is refused here: only the Android app can fetch one. */
    private fun readText(text: String) {
        if (com.retro99.books.domain.ReadAnything.linkIn(text) != null) {
            updateState { it.copy(importRefusal = StringRes.read_link_unsupported_here) }
            return
        }
        viewModelScope.launch {
            updateState { it.importStarted() }
            val shelf = org.jetbrains.compose.resources.getString(StringRes.read_later_shelf)
            val outcome = readAnything.importText(text, shelf)
            if (outcome == null) {
                updateState { it.copy(isImporting = false, importRefusal = StringRes.read_text_empty) }
                return@launch
            }
            outcome
                .onSuccess { imported ->
                    analytics.logEvent(BookAnalyticsEvent.BookImported(bookUuid = imported.libraryBookId))
                    viewModelScope.launch { maybeQueueImportedBookBackup(imported.libraryBookId, imported.mediaType) }
                    updateState {
                        it.copy(importedBookToOpen = ImportedBookToOpen(imported.libraryBookId, importedBookTypeToOpen(imported.mediaType)))
                    }
                }
                .onFailure { error -> updateState { it.copy(importRefusal = importFailureMessage(error)) } }
            updateState { it.copy(isImporting = false) }
        }
    }

    /** Several picked files in one launch, one after another; one importing state and one summary (QA-BUG-0192). */
    private fun importBooks(files: List<io.github.vinceglb.filekit.PlatformFile>) {
        viewModelScope.launch {
            runImportBatch(
                files = files,
                nameOf = { file -> file.name },
                importOne = { file ->
                    var outcome: ImportOutcome = ImportOutcome.Added
                    importOne(file)
                        .onSuccess { imported -> if (imported.alreadyOnShelf) outcome = ImportOutcome.AlreadyOnShelf }
                        .onFailure { error -> outcome = ImportOutcome.Failed(importFailureMessage(error)) }
                    outcome
                },
                onStart = { updateState { it.importStarted() } },
                onFinished = { summary -> updateState { it.copy(isImporting = false, importSummary = summary) } },
            )
        }
    }

    /** Plans a picked folder and asks first: nothing is copied until the reader confirms what will be added. */
    private fun planAudioFolder(folder: io.github.vinceglb.filekit.PlatformFile) {
        viewModelScope.launch {
            updateState { it.importStarted() }
            val plan = try {
                audiobookImportManager.planFolder(folder)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                com.retro99.books.domain.AudiobookFolderPlan(emptyList())
            }
            val drafts = plan.drafts
            updateState {
                it.copy(
                    isImporting = false,
                    audiobookDrafts = drafts.takeIf { list -> list.isNotEmpty() },
                    audiobookDraftsLeftOut = plan.leftOut,
                    importRefusal = if (drafts.isEmpty()) StringRes.books_audio_folder_empty else it.importRefusal,
                )
            }
        }
    }

    private fun confirmAudioFolder() {
        val drafts = viewState.value.audiobookDrafts ?: return
        updateState { it.copy(audiobookDrafts = null) }
        importAudio { drafts }
    }

    /** Copies the planned audiobooks in one after another with progress; one summary at the end. */
    private fun importAudio(showFirstBookAdded: Boolean = false, plan: suspend () -> List<AudiobookDraft>) {
        viewModelScope.launch {
            updateState { it.importStarted() }
            val outcomes = copyAudioDrafts(plan)
            updateState {
                if (outcomes.isEmpty()) {
                    it.copy(isImporting = false, audiobookProgress = null, importRefusal = StringRes.books_audio_import_failed)
                } else {
                    val added = if (showFirstBookAdded) outcomes.filterIsInstance<AudiobookImportOutcome.Added>().singleOrNull() else null
                    if (added != null) {
                        it.copy(
                            isImporting = false,
                            audiobookProgress = null,
                            firstBookAdded = ImportedBookToOpen(added.libraryBookId, BookType.AUDIOBOOK),
                            firstBookSkipped = outcomes.size - 1,
                        )
                    } else {
                        it.copy(isImporting = false, audiobookProgress = null, importSummary = audiobookImportSummary(outcomes))
                    }
                }
            }
        }
    }

    private suspend fun copyAudioDrafts(plan: suspend () -> List<AudiobookDraft>): List<AudiobookImportOutcome> {
        val outcomes = try {
            audiobookImportManager.import(plan()) { progress -> updateState { it.copy(audiobookProgress = progress) } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        outcomes.filterIsInstance<AudiobookImportOutcome.Added>().forEach { added ->
            analytics.logEvent(BookAnalyticsEvent.BookImported(bookUuid = added.libraryBookId))
        }
        return outcomes
    }

    /** One file through the import use case, with its analytics and failure log; the caller shows the outcome. */
    private suspend fun importOne(file: io.github.vinceglb.filekit.PlatformFile) =
        analytics.trackUsageOperation(
            UsageOperation.Import, UsageAction.Import, "books_library",
            outcome = { if (it.isOk) ProductOutcome.Succeeded else ProductOutcome.Failed },
        ) { importEpubUseCase(file) }
            .onSuccess { imported ->
                analytics.logEvent(BookAnalyticsEvent.BookImported(bookUuid = imported.libraryBookId))
                viewModelScope.launch {
                    maybeQueueImportedBookBackup(imported.libraryBookId, imported.mediaType)
                }
            }
            .onFailure { error ->
                analytics.logEvent(bookImportFailedEvent(error))
                error.log(
                    analytics,
                    DiagnosticContext(
                        screen = "books_library",
                        action = "import",
                        operation = "import_book",
                        stage = "import_processing",
                        outcome = "failed",
                        reasonCode = "book_import_failed",
                    ),
                )
            }

    /**
     * A book imported with the file picker has no cloud identity until the next
     * sync pushes it, so the coordinator either queues its file now or remembers
     * the book and queues it once its metadata has synced. Only the rights
     * question comes back here, because only a screen can ask it.
     */
    private suspend fun maybeQueueImportedBookBackup(bookUuid: String, mediaType: String) {
        val outcome = autoBackupCoordinator.onBookImported(bookUuid, mediaType)
        if (outcome != AutoBackupImportOutcome.NeedsAttestation) return
        updateState {
            it.copy(
                pendingAutoBackupBookUuid = bookUuid,
                pendingAutoBackupMediaType = mediaType,
                importBackupRightsAttested = false,
            )
        }
    }

    private fun confirmImportedBookBackup() {
        val bookUuid = viewState.value.pendingAutoBackupBookUuid ?: return
        val mediaType = viewState.value.pendingAutoBackupMediaType ?: return
        if (!viewState.value.importBackupRightsAttested || viewState.value.isStartingImportBackup) return
        updateState { it.copy(isStartingImportBackup = true) }
        viewModelScope.launch {
            try {
                val localProfileId = userRegistry.getActiveProfileIdOrDefault()
                val profileLink = cloudProfileLinkRepository.getForLocalProfile(localProfileId)
                if (hasActiveCloudAccount(localProfileId) && profileLink?.autoBackupEnabled == true) {
                    uploadRightsAttestationRepository.record(localProfileId)
                    // Queued now, or remembered until the book's metadata has synced.
                    autoBackupCoordinator.onBookImported(bookUuid, mediaType)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // Keep the successful import available locally if backup cannot be queued.
            }
            updateState {
                it.copy(
                    pendingAutoBackupBookUuid = null,
                    pendingAutoBackupMediaType = null,
                    importBackupRightsAttested = false,
                    isStartingImportBackup = false,
                )
            }
        }
    }

    private fun dismissImportedBookBackupPrompt() {
        if (viewState.value.isStartingImportBackup) return
        updateState {
            it.copy(
                pendingAutoBackupBookUuid = null,
                pendingAutoBackupMediaType = null,
                importBackupRightsAttested = false,
            )
        }
    }

    private fun openCloudBackupSelection() {
        val candidates = viewState.value.cloudBackupBooks
        updateState {
            it.copy(
                showCloudBackupSelection = true,
                selectedCloudBackupBookIds = candidates.mapTo(linkedSetOf(), CloudBackupBook::id),
                cloudBackupRightsAttested = false,
                isAddingBooksToCloud = false,
                cloudBackupFailed = false,
                cloudStorageAvailableBytes = null,
                isLoadingCloudStorage = true,
                cloudStorageUnavailable = false,
            )
        }
        viewModelScope.launch {
            try {
                val usage = getCloudStorageUsageUseCase()
                updateState {
                    it.copy(
                        cloudStorageAvailableBytes = usage.availableBytes,
                        isLoadingCloudStorage = false,
                        cloudStorageUnavailable = false,
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                updateState { it.copy(isLoadingCloudStorage = false, cloudStorageUnavailable = true) }
            }
        }
    }

    private fun closeCloudBackupSelection() {
        if (viewState.value.isAddingBooksToCloud) return
        updateState {
            it.copy(
                showCloudBackupSelection = false,
                selectedCloudBackupBookIds = emptySet(),
                cloudBackupRightsAttested = false,
                cloudBackupFailed = false,
            )
        }
    }

    private fun addSelectedBooksToCloud() {
        val state = viewState.value
        val selectedBooks = state.selectedCloudBackupBooks
        if (!state.supportsCloudBackup || !state.cloudBackupRightsAttested || selectedBooks.isEmpty() ||
            state.cloudBackupOverQuota || state.isLoadingCloudStorage || state.isAddingBooksToCloud
        ) return
        updateState {
            it.copy(
                isAddingBooksToCloud = true,
                cloudBackupFailed = false,
                cloudBackupFailureReason = StringRes.cloud_backup_reason_generic,
            )
        }
        viewModelScope.launch {
            val started = TimeSource.Monotonic.markNow()
            analytics.logEvent(ProductAnalyticsEvent.BookBackupOperation(true, "queue", ProductOutcome.Started, 0L))
            val localProfileId = userRegistry.getActiveProfileIdOrDefault()
            try {
                if (!hasActiveCloudAccount(localProfileId)) {
                    analytics.logEvent(ProductAnalyticsEvent.BookBackupOperation(
                        true, "queue", ProductOutcome.Failed, started.elapsedNow().inWholeMilliseconds,
                        errorCategory = BackupErrorCategory.AuthenticationUnavailable,
                    ))
                    updateState {
                        it.copy(
                            showCloudBackupSelection = false,
                            cloudBackupRightsAttested = false,
                            isAddingBooksToCloud = false,
                            supportsCloudBackup = false,
                        )
                    }
                    return@launch
                }
                recordUploadAttestationIfRequired(localProfileId)
                val result = queueCloudBackup(
                    books = selectedBooks,
                    enqueue = { bookId, mediaType ->
                        startBookFileUploadUseCase(
                            serverId = PARROT_CLOUD_SERVER_ID,
                            libraryBookId = bookId,
                            mediaType = mediaType,
                            localProfileId = localProfileId,
                        )
                    },
                    // Sync is never turned on here: off, this answers at once and sends nothing.
                    sync = { syncRepository.requestSync(SyncRequest(reason = SyncTriggerReason.MANUAL)) },
                )
                val queuedFiles = result.queuedFiles
                val failedFiles = result.failedFiles
                updateState { it.cloudBackupQueued(result, bookCount = selectedBooks.size) }
                analytics.logEvent(ProductAnalyticsEvent.BookBackupOperation(
                    bulk = true,
                    stage = "queue",
                    outcome = when {
                        failedFiles == 0 -> ProductOutcome.Queued
                        queuedFiles > 0 -> ProductOutcome.Partial
                        else -> ProductOutcome.Failed
                    },
                    durationMs = started.elapsedNow().inWholeMilliseconds,
                    queuedCount = queuedFiles,
                    failedCount = failedFiles,
                    errorCategory = BackupErrorCategory.QueueFailed.takeIf { failedFiles > 0 },
                ))
            } catch (exception: CancellationException) {
                analytics.logEvent(ProductAnalyticsEvent.BookBackupOperation(
                    true, "queue", ProductOutcome.Cancelled, started.elapsedNow().inWholeMilliseconds,
                ))
                throw exception
            } catch (_: Exception) {
                analytics.logEvent(ProductAnalyticsEvent.BookBackupOperation(
                    true, "queue", ProductOutcome.Failed, started.elapsedNow().inWholeMilliseconds,
                    errorCategory = BackupErrorCategory.QueueFailed,
                ))
                updateState { it.copy(isAddingBooksToCloud = false, cloudBackupFailed = true) }
            }
        }
    }

    private suspend fun recordUploadAttestationIfRequired(localProfileId: String) {
        if (uploadRightsAttestationRepository.requiresReattestation(localProfileId)) {
            uploadRightsAttestationRepository.record(localProfileId)
        }
    }

    private fun observeActiveCloudAccount() {
        val localProfileId = userRegistry.getActiveProfileIdOrDefault()
        combine(
            cloudAccountRepository.observeAuthState(),
            cloudProfileLinkRepository.observeForLocalProfile(localProfileId),
            cloudBookStorage.enabled,
        ) { authState, profileLink, storageEnabled -> profileLink.isActiveFor(authState) to storageEnabled }
            .distinctUntilChanged()
            .onEach { (isActive, storageEnabled) ->
                updateState {
                    it.copy(
                        parrotActive = isActive,
                        bookStorageEnabled = storageEnabled,
                        supportsCloudBackup = cloudBackupOffered(
                            parrotActive = isActive,
                            uploadsSupported = bookFileTransferManager.supportsUpload(PARROT_CLOUD_SERVER_ID),
                            bookStorageEnabled = storageEnabled,
                        ),
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    private suspend fun hasActiveCloudAccount(localProfileId: String): Boolean {
        val profileLink = cloudProfileLinkRepository.getForLocalProfile(localProfileId) ?: return false
        return profileLink.isActiveFor(cloudAccountRepository.currentAuthState())
    }
}
