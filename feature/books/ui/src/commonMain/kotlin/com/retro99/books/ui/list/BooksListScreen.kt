package com.retro99.books.ui.list

import androidx.compose.ui.unit.sp
import com.retro99.books.domain.model.ReaderCapabilities
import com.retro99.books.domain.model.pickerExtensions
import com.retro99.base.ui.compose.EmberSelectionHeader
import com.retro99.base.ui.platform.isIosPlatform
import com.retro99.base.ui.platform.isWebPlatform
import resources.translations.books_selected_count
import resources.translations.books_select_clear
import resources.translations.books_deselect_all
import resources.translations.books_select_all
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import com.retro99.base.ui.compose.tipAnchor
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import resources.translations.books_shelf_title
import resources.translations.books_view_authors_empty
import resources.translations.books_library_title
import resources.translations.books_library_add_to_this_shelf
import resources.translations.books_library_fill_shelf_hint
import resources.translations.books_library_search_all
import resources.translations.books_library_search_group
import resources.translations.Res
import resources.translations.books_library_select_books
import resources.translations.books_library_selecting_from
import resources.translations.shelves_books
import resources.translations.shelves_smart_summary_prefix
import resources.translations.books_library_series_empty
import resources.translations.continue_series_title
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalGuideEvents
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import com.retro99.base.ui.compose.EmberSnackbarHost
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusText
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vinceglb.filekit.dialogs.compose.rememberDirectoryPickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import com.retro99.books.domain.AUDIO_EXTENSIONS
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import com.retro99.base.StartupSignals
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberEmptyState
import androidx.compose.material.icons.outlined.CollectionsBookmark
import resources.translations.shelves_empty_action
import resources.translations.shelves_empty_body
import resources.translations.shelves_empty_title
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.siteColumn
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.wideContentMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.coerceAtLeast
import com.retro99.books.ui.components.homeShown
import com.retro99.books.ui.components.FilterSheetContent
import com.retro99.books.ui.components.LibraryFilterColumn
import com.retro99.books.ui.components.LibraryViews
import com.retro99.base.ui.compose.EmberPopover
import com.retro99.base.ui.compose.LocalListPaneChromeInFrame
import com.retro99.base.ui.compose.LocalInListPane
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.SiteColumnAlignment
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.zIndex
import com.retro99.base.ui.compose.WEB_FILTER_COLUMN_MIN
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.ObserveUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.SaveUserPreferenceUseCase
import org.koin.compose.koinInject
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.retro99.books.ui.components.CloudBackupNoteCard
import com.retro99.books.ui.components.BookGridCard
import com.retro99.books.ui.components.BookItemCard
import com.retro99.books.ui.links.LinkSuggestionsBanner
import com.retro99.books.ui.components.BookSearchBar
import com.retro99.catalogue.domain.CatalogueAddition
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.books.ui.components.LibraryDock
import com.retro99.books.ui.components.CompactLibrarySearch
import com.retro99.books.ui.components.PhoneLibraryControls
import com.retro99.books.ui.components.libraryDockBottomPadding
import com.retro99.books.ui.components.ShelfHeader
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.lazyListKeys
import com.retro99.books.ui.model.pickerOnlyExtensions
import com.retro99.books.ui.model.SortDirection
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberSettingRow
import resources.translations.books_library_no_matching_group_books
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.books_action_filter
import resources.translations.books_action_sort
import resources.translations.books_action_view
import resources.translations.books_empty_filtered_subtitle
import resources.translations.books_empty_filtered_title
import resources.translations.books_empty_add_cta
import resources.translations.books_empty_subtitle
import resources.translations.books_empty_title
import resources.translations.books_importing
import resources.translations.add_books_message
import resources.translations.general_close
import resources.translations.cloud_backup_selection_snackbar_count
import resources.translations.cloud_backup_selection_snackbar_one
import resources.translations.books_reset_filters
import resources.translations.books_series_with_position
import resources.translations.books_sort_a_to_z
import resources.translations.books_sort_author
import resources.translations.books_sort_date_added
import resources.translations.books_sort_date_published
import resources.translations.books_sort_highest
import resources.translations.books_sort_lowest
import resources.translations.books_sort_newest
import resources.translations.books_sort_oldest
import resources.translations.books_sort_rating
import resources.translations.books_sort_title
import resources.translations.books_sort_z_to_a
import resources.translations.books_view_grid
import resources.translations.books_view_list
import resources.translations.cloud_backup_all_message
import resources.translations.cloud_backup_attestation_checkbox
import resources.translations.cloud_backup_import_upload
import resources.translations.cloud_backup_autobackup_not_now
import resources.translations.cloud_backup_autobackup_prompt_body
import resources.translations.cloud_backup_autobackup_prompt_body_named
import resources.translations.cloud_backup_autobackup_prompt_title

private const val SEARCH_DEBOUNCE_MS = 150L
private const val EINK_SEARCH_DEBOUNCE_MS = 500L

@Composable
fun BooksListScreen(
    onNavigateToBookDetail: (serverId: String, bookUuid: String) -> Unit,
    modifier: Modifier = Modifier,
    headerContent: @Composable ((books: List<BookUiModel>, bookProgressInfo: Map<String, BookProgressInfoUiModel>) -> Unit)? = null,
    onSearchActiveChanged: (Boolean) -> Unit = {},
    onFirstBookLibraryChanged: (Boolean) -> Unit = {},
    /** Selection mode's action bar takes the nav bar's place. */
    onSelectionActiveChanged: (Boolean) -> Unit = {},
    initialImportRequestId: Long? = null,
    onInitialImportRequestConsumed: (Long) -> Unit = {},
    onNavigateToLinkReview: () -> Unit = {},
    onNavigateToParrotCloud: () -> Unit = {},
    onNavigateToGetBooks: () -> Unit = {},
    /** The Library's Add controls can open the page of sources and import choices. */
    onNavigateToAddBooks: () -> Unit = {},
    /** The Add books page's Connect a source: the add-a-server flow itself. */
    onNavigateToAddServer: () -> Unit = {},
    /** This screen is the Add books page (redesign A6): the same screen, its import and dialogs, drawn as the page. */
    addBooksPage: Boolean = false,
    onCloseAddBooks: () -> Unit = {},
    /** Changes when Add books starts a fresh visit within a retained back stack. */
    addBooksVisit: Int? = null,
    /** Read when the page leaves composition: true while it is still open under a child page (or rotating), so its notice stays. */
    keepNoticeOnLeave: () -> Boolean = { false },
    /** A note from the host at the top of the page; it goes when the page is left for good. */
    addBooksNote: AddBooksNote? = null,
    /** The page's Your sources section; null shows nothing there. */
    yourSources: (@Composable () -> Unit)? = null,
    /** Dropbox cards for the scan state, above the shelf; null shows none. */
    dropboxCards: (@Composable (firstBook: Boolean) -> Unit)? = null,
    onOpenImportedBook: (String, com.retro99.books.domain.model.BookType) -> Unit = { _, _ -> },
    /** Web's site header holds the search field and Add: the screen shows no dock and follows this text. Null keeps today's dock. */
    searchText: String? = null,
    /** The search text the screen itself set (cleared it, picked a recent search), for the header's field. */
    onSearchTextChanged: (String) -> Unit = {},
    /** The site header's Add, as [initialImportRequestId] but without opening the book after. */
    addBooksRequest: Long? = null,
    onAddBooksRequestConsumed: (Long) -> Unit = {},
    /** Goes up when the Library's tab is tapped while the Library shows: it scrolls to the top. */
    scrollToTopRequest: Int = 0,
    /** The Continue line shows above: at Compact Add goes soft, so the screen keeps one accent. */
    continueShowing: Boolean = false,
    libraryView: LibraryView? = null,
    onLibraryViewChanged: (LibraryView) -> Unit = {},
    onContinueSeries: ((BookUiModel) -> Unit)? = null,
    bookToReveal: String? = null,
    onVisitBack: (() -> Unit)? = null,
    pendingAdditions: List<CatalogueAddition> = emptyList(),
    onEditionsSeen: (List<String>) -> Unit = {},
    onShowAllBooks: (String) -> Unit = {},
    viewModel: BooksListViewModel = koinViewModel { parametersOf(onNavigateToBookDetail) },
) {
    LaunchedEffect(viewModel, addBooksVisit) {
        addBooksVisit?.let(viewModel::enterAddBooksVisit)
    }
    BaseScreen(
        modifier = modifier,
        viewModel = viewModel,
    ) { viewState, intentDispatcher ->
        LaunchedEffect(Unit) { intentDispatcher(BooksListIntent.OnScreenVisible) }
        if (!addBooksPage) LibraryVisitEffect()
        // The Add books page shares this screen and view model class: only the Library itself owns the shared state filter.
        if (bookToReveal != null) LaunchedEffect(viewModel, bookToReveal) { viewModel.visitAllBooks(bookToReveal) }
        else if (!addBooksPage) LaunchedEffect(viewModel) { viewModel.shareStateFilterWithSeries() }
        LaunchedEffect(viewState.isLoading) { if (!viewState.isLoading) StartupSignals.libraryShown() }
        LaunchedEffect(viewState.searchQuery, viewState.filterState, viewState.isLoading,
            viewState.books, viewState.favoriteBookUuids, viewState.bookProgressInfo) {
            intentDispatcher(BooksListIntent.OnSearchResultsVisible)
        }
        LaunchedEffect(viewState.supportsCloudBackup) {
            if (viewState.supportsCloudBackup) intentDispatcher(BooksListIntent.OnBackupFeatureVisible)
        }
        // Wide web: the filter column's shown/hidden choice, per browser and profile; shown when unset.
        val observePreference = koinInject<ObserveUserPreferenceUseCase>()
        val savePreference = koinInject<SaveUserPreferenceUseCase>()
        val columnHidden by remember(observePreference) {
            observePreference<Boolean>(PreferencesKey.LibraryFilterColumnHidden)
        }.collectAsState(null)
        BooksListScreenContent(
            filterColumnShown = columnHidden != true,
            onFilterColumnShownChange = { shown -> savePreference(PreferencesKey.LibraryFilterColumnHidden, !shown) },
            viewState = viewState,
            onVisitBack = onVisitBack,
            pendingAdditions = pendingAdditions,
            sourceNameForBook = viewModel::catalogueSourceNameForBook,
            onEditionsSeen = onEditionsSeen,
            onShowAllBooks = onShowAllBooks,
            searchFieldState = viewModel.searchFieldState,
            intentDispatcher = intentDispatcher,
            modifier = modifier,
            headerContent = headerContent,
            onSearchActiveChanged = onSearchActiveChanged,
            onFirstBookLibraryChanged = onFirstBookLibraryChanged,
            onSelectionActiveChanged = onSelectionActiveChanged,
            initialImportRequestId = initialImportRequestId,
            onInitialImportRequestConsumed = onInitialImportRequestConsumed,
            onNavigateToLinkReview = onNavigateToLinkReview,
            onNavigateToParrotCloud = onNavigateToParrotCloud,
            onNavigateToGetBooks = onNavigateToGetBooks,
            onNavigateToAddBooks = onNavigateToAddBooks,
            onNavigateToAddServer = onNavigateToAddServer,
            addBooksPage = addBooksPage,
            onCloseAddBooks = onCloseAddBooks,
            keepNoticeOnLeave = keepNoticeOnLeave,
            addBooksNote = addBooksNote,
            yourSources = yourSources,
            dropboxCards = dropboxCards,
            onOpenImportedBook = onOpenImportedBook,
            searchText = searchText,
            onSearchTextChanged = onSearchTextChanged,
            addBooksRequest = addBooksRequest,
            onAddBooksRequestConsumed = onAddBooksRequestConsumed,
            scrollToTopRequest = scrollToTopRequest,
            continueShowing = continueShowing,
            libraryView = libraryView,
            onLibraryViewChanged = onLibraryViewChanged,
            onContinueSeries = onContinueSeries,
        )

    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BooksListScreenContent(
    viewState: BooksListViewState,
    searchFieldState: TextFieldState,
    onVisitBack: (() -> Unit)? = null,
    pendingAdditions: List<CatalogueAddition> = emptyList(),
    sourceNameForBook: suspend (String) -> String? = { null },
    onEditionsSeen: (List<String>) -> Unit = {},
    onShowAllBooks: (String) -> Unit = {},
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    modifier: Modifier = Modifier,
    headerContent: @Composable ((books: List<BookUiModel>, bookProgressInfo: Map<String, BookProgressInfoUiModel>) -> Unit)? = null,
    onSearchActiveChanged: (Boolean) -> Unit = {},
    onFirstBookLibraryChanged: (Boolean) -> Unit = {},
    /** Selection mode's action bar takes the nav bar's place. */
    onSelectionActiveChanged: (Boolean) -> Unit = {},
    initialImportRequestId: Long? = null,
    onInitialImportRequestConsumed: (Long) -> Unit = {},
    onNavigateToLinkReview: () -> Unit = {},
    onNavigateToParrotCloud: () -> Unit = {},
    onNavigateToGetBooks: () -> Unit = {},
    onNavigateToAddBooks: () -> Unit = {},
    onNavigateToAddServer: () -> Unit = {},
    addBooksPage: Boolean = false,
    onCloseAddBooks: () -> Unit = {},
    keepNoticeOnLeave: () -> Boolean = { false },
    addBooksNote: AddBooksNote? = null,
    yourSources: (@Composable () -> Unit)? = null,
    dropboxCards: (@Composable (firstBook: Boolean) -> Unit)? = null,
    onOpenImportedBook: (String, com.retro99.books.domain.model.BookType) -> Unit = { _, _ -> },
    searchText: String? = null,
    onSearchTextChanged: (String) -> Unit = {},
    addBooksRequest: Long? = null,
    onAddBooksRequestConsumed: (Long) -> Unit = {},
    filterColumnShown: Boolean = true,
    onFilterColumnShownChange: (Boolean) -> Unit = {},
    scrollToTopRequest: Int = 0,
    continueShowing: Boolean = false,
    libraryView: LibraryView? = null,
    onLibraryViewChanged: (LibraryView) -> Unit = {},
    onContinueSeries: ((BookUiModel) -> Unit)? = null,
    iosPhone: Boolean = isIosPlatform(),
) {
    var openAfterImport by rememberSaveable { mutableStateOf(false) }
    var confirmFirstBookPick by rememberSaveable { mutableStateOf(false) }
    var pickingFromLibraryCommand by rememberSaveable { mutableStateOf(false) }
    var libraryCommandFiles by remember { mutableStateOf(emptyList<PlatformFile>()) }
    val readLink = LocalReadLink.current
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // A link goes to the platform's fetcher where there is one (Android); every other text is read as it is.
    // The Add books page keeps what was typed until a read is taken in: a link is the platform's from here on,
    // a text is in when its book opens. A refused read leaves the field as it was.
    var pasteCleared by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(viewState.importedBookToOpen) { if (viewState.importedBookToOpen != null) pasteCleared++ }
    val readAnything: (String) -> Unit = { text ->
        val link = com.retro99.books.domain.ReadAnything.linkIn(text)
        if (link != null && readLink != null) { readLink(link); pasteCleared++ } else intentDispatcher(BooksListIntent.OnReadText(text))
    }
    // The web's clipboard is read asynchronously by the browser: there a paste goes into the field with Ctrl+V.
    @Suppress("DEPRECATION")
    val readClipboard: (() -> Unit)? = if (LocalShelfViews.current != null) null else ({ readAnything(clipboard.getText()?.text.orEmpty()) })
    val filePickerLauncher = rememberFilePickerLauncher(
        type = FileKitType.File(
            extensions = pickerExtensions(ReaderCapabilities.readableKinds) + pickerOnlyExtensions +
                (if (ReaderCapabilities.importsAudiobooks) AUDIO_EXTENSIONS else emptyList()),
        ),
        mode = FileKitMode.Multiple(),
    ) { files ->
        val picked = files.orEmpty()
        if (picked.isNotEmpty()) {
            when {
                pickingFromLibraryCommand -> libraryCommandFiles = picked
                confirmFirstBookPick -> intentDispatcher(BooksListIntent.OnFirstBookFilesPicked(picked))
                else -> intentDispatcher(BooksListIntent.OnDeviceFilesPicked(picked, openAfterImport))
            }
        }
        openAfterImport = false
        confirmFirstBookPick = false
        pickingFromLibraryCommand = false
    }
    val chooseFirstBookFile = {
        openAfterImport = false
        confirmFirstBookPick = true
        filePickerLauncher.launch()
    }

    val audioFolderLauncher = rememberDirectoryPickerLauncher { folder ->
        folder?.let { intentDispatcher(BooksListIntent.OnAudiobookFolderPicked(it)) }
    }
    val onAudioFolder: (() -> Unit)? = if (ReaderCapabilities.importsAudiobooks) ({ audioFolderLauncher.launch() }) else null

    LaunchedEffect(initialImportRequestId) {
        val requestId = initialImportRequestId ?: return@LaunchedEffect
        openAfterImport = true
        confirmFirstBookPick = false
        filePickerLauncher.launch()
        onInitialImportRequestConsumed(requestId)
    }

    LaunchedEffect(addBooksRequest) {
        val requestId = addBooksRequest ?: return@LaunchedEffect
        pickingFromLibraryCommand = true
        filePickerLauncher.launch()
        onAddBooksRequestConsumed(requestId)
    }
    // The browser picker needs the command's activation, but the Library can still be loading.
    LaunchedEffect(libraryCommandFiles, viewState.isLoading) {
        if (libraryCommandFiles.isEmpty() || viewState.isLoading) return@LaunchedEffect
        val files = libraryCommandFiles
        libraryCommandFiles = emptyList()
        if (viewState.error == null && viewState.books.isEmpty()) {
            intentDispatcher(BooksListIntent.OnFirstBookFilesPicked(files))
        } else {
            intentDispatcher(BooksListIntent.OnDeviceFilesPicked(files, openAfterImport = false))
        }
    }

    LaunchedEffect(Unit) {
        takeDebugLaunchImport()?.let { file -> intentDispatcher(BooksListIntent.OnImportBook(file, openAfterImport = true)) }
    }

    LaunchedEffect(viewState.importedBookToOpen) {
        val toOpen = viewState.importedBookToOpen ?: return@LaunchedEffect
        intentDispatcher(BooksListIntent.OnImportedBookOpened)
        onOpenImportedBook(toOpen.bookId, toOpen.bookType)
    }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val shelvesState = rememberLazyListState()
    val previewStates = rememberSaveableStateHolder()
    val chipScroll = rememberScrollState()
    val chipBroughtIn = rememberSaveable { mutableStateOf(ALL_BOOKS_CHIP) }
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val phoneUpright = compact && !LocalInListPane.current
    val compactToolbar = phoneUpright && !LocalListPaneChromeInFrame.current && searchText == null && onVisitBack == null && !addBooksPage
    var creatingShelf by remember { mutableStateOf(false) }
    var managingShelf by remember { mutableStateOf(false) }
    var fillingShelf by remember { mutableStateOf(false) }
    var showBrowse by remember { mutableStateOf(false) }
    var localLibraryView by rememberSaveable { mutableStateOf<LibraryView?>(null) }
    val savedShelf = viewState.filterState.shelfId?.let { id ->
        viewState.shelves.any { it.id == id } || viewState.smartShelves.any { it.id == id }
    } == true
    val chosenLibraryView = libraryView ?: localLibraryView ?: if (compactToolbar && savedShelf) LibraryView.Shelves
        else LibraryView.restored(viewState.viewMode)
    val selectedLibraryView = if (chosenLibraryView == LibraryView.Series && !compactToolbar) LibraryView.All else chosenLibraryView
    val groupTitle = if (compactToolbar) viewState.compactGroupTitle() else null
    val openGroupView = selectedLibraryView.takeIf { groupTitle != null && it != LibraryView.All }
    val compactVisibleBooks = if (compactToolbar) remember(viewState) { viewState.filteredBooks } else emptyList()
    var showFilters by remember { mutableStateOf(false) }
    val resetBookScroll = {
        gridState.requestScrollToItem(0)
        listState.requestScrollToItem(0)
    }
    val closeGroup: () -> Unit = {
        if (viewState.libraryGroup != null) intentDispatcher(BooksListIntent.OnLibraryGroupOpened(null))
        if (viewState.selectedShelf != null || viewState.selectedSmartShelf != null) {
            intentDispatcher(BooksListIntent.OnShelfFilterSelected(null))
        }
    }
    val openGroup: (LibraryGroup) -> Unit = { group ->
        resetBookScroll()
        intentDispatcher(BooksListIntent.OnLibraryGroupOpened(group))
    }
    val changeLibraryView: (LibraryView) -> Unit = { view ->
        if (compactToolbar) {
            closeGroup()
            if (view != selectedLibraryView) {
                resetBookScroll()
                shelvesState.requestScrollToItem(0)
            }
        }
        if (compactToolbar || view != LibraryView.Series) localLibraryView = view
        if (!compactToolbar) storedModeFor(view, viewState.viewMode)?.let { intentDispatcher(BooksListIntent.OnViewModeChanged(it)) }
        onLibraryViewChanged(view)
    }
    LaunchedEffect(selectedLibraryView, compactToolbar) {
        intentDispatcher(BooksListIntent.OnLibraryViewShown(selectedLibraryView, compactToolbar))
    }
    val filtersFocus = remember { FocusRequester() }
    val browseFocus = remember { FocusRequester() }
    val searchListState = rememberLazyListState()
    val searchFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val isEink = Ember.style.isEink
    val isSearchActive = viewState.isSearchActive
    val firstBook = viewState.firstBookAdded?.let { added -> viewState.books.firstOrNull { it.uuid == added.bookId } }
    val firstBookLibrary = !addBooksPage && (firstBook != null || !isSearchActive && viewState.isLibraryEmpty)
    val latestFirstBookLibraryChanged by rememberUpdatedState(onFirstBookLibraryChanged)
    LaunchedEffect(firstBookLibrary) { latestFirstBookLibraryChanged(firstBookLibrary) }
    DisposableEffect(Unit) { onDispose { latestFirstBookLibraryChanged(false) } }

    val closeSearch: () -> Unit = {
        focusManager.clearFocus()
        intentDispatcher(BooksListIntent.OnSearchClosed)
    }

    LaunchedEffect(isSearchActive) { onSearchActiveChanged(isSearchActive) }
    LaunchedEffect(compactToolbar, isSearchActive) {
        if (compactToolbar && isSearchActive) {
            searchFocusRequester.requestFocus()
            keyboard?.show()
        }
    }
    DisposableEffect(Unit) { onDispose { onSearchActiveChanged(false) } }

    // The keyboard is out of the way once the user scrolls the results.
    LaunchedEffect(searchListState) {
        snapshotFlow { searchListState.isScrollInProgress }
            .filter { scrolling -> scrolling }
            .collect {
                focusManager.clearFocus()
                intentDispatcher(BooksListIntent.OnSearchKeyboardDismissed)
            }
    }

    // Live results; e-ink waits longer between updates to limit screen refreshes.
    val currentSearchQuery by rememberUpdatedState(viewState.searchQuery)
    @OptIn(FlowPreview::class)
    LaunchedEffect(searchFieldState, isEink) {
        val debounceMillis = if (isEink) EINK_SEARCH_DEBOUNCE_MS else SEARCH_DEBOUNCE_MS
        snapshotFlow { searchFieldState.text.toString() }
            .debounce { text -> if (text.isBlank()) 0L else debounceMillis }
            .distinctUntilChanged()
            .collect { text ->
                // Re-collecting after returning from a book must not reset the scroll position.
                if (text != currentSearchQuery) {
                    searchListState.requestScrollToItem(0)
                    intentDispatcher(BooksListIntent.OnSearchQueryChanged(text))
                }
            }
    }

    // The site header's field and this screen's own (hidden) one follow each other; focus never moves.
    if (searchText != null) {
        LaunchedEffect(searchText) {
            if (searchFieldState.text.toString() != searchText) searchFieldState.setTextAndPlaceCursorAtEnd(searchText)
            if (searchText.isNotEmpty() && !isSearchActive) intentDispatcher(BooksListIntent.OnSearchActivated)
            if (searchText.isEmpty() && isSearchActive) intentDispatcher(BooksListIntent.OnSearchClosed)
        }
        val currentOnSearchTextChanged by rememberUpdatedState(onSearchTextChanged)
        val currentSearchText by rememberUpdatedState(searchText)
        LaunchedEffect(searchFieldState) {
            snapshotFlow { searchFieldState.text.toString() }
                .collect { text -> if (text != currentSearchText) currentOnSearchTextChanged(text) }
        }
    }

    val isSelecting = viewState.isSelecting
    LaunchedEffect(isSelecting) { onSelectionActiveChanged(isSelecting) }
    DisposableEffect(Unit) { onDispose { onSelectionActiveChanged(false) } }
    if (isSelecting) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            onBackCompleted = { intentDispatcher(BooksListIntent.OnSelectionCleared) },
        )
    }

    // Back while the keyboard is showing only hides the keyboard (the system handles that);
    // with it hidden, back closes search.
    if (isSearchActive && searchText == null && onVisitBack == null) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            onBackCompleted = closeSearch,
        )
    }
    if (openGroupView != null && !isSearchActive && !isSelecting) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            onBackCompleted = closeGroup,
        )
    }
    // Wide web (design/WEB_WIDE_LAYOUTS_DESIGN.md §2): from 1024 a filter column that Filters shows
    // or hides; from 600 dp (web, or any tablet width class) Filters opens a popover. Phones: the sheet.
    val webPointer = LocalWebPointerLayout.current
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val columnLayout = webPointer && windowWidth >= WEB_FILTER_COLUMN_MIN
    // An empty library has nothing to filter: the column comes with the first book.
    val showColumn = columnLayout && filterColumnShown && !viewState.isLibraryEmpty
    val popoverLayout = filtersAsPopover(webPointer, LocalWindowWidthClass.current)
    var showFilterPopover by remember { mutableStateOf(false) }
    if (!popoverLayout || columnLayout) showFilterPopover = false
    val filterHomes = viewState.availableHomes.plus(listOfNotNull(viewState.filterState.homeFilter?.let { homeShown(it, viewState.bookStorageEnabled) })).distinct()
    val snackbarHostState = remember { SnackbarHostState() }
    val cloudBackupSnackbarAction = stringResource(cloudBackupSnackbarActionLabel())
    LaunchedEffect(viewState.cloudBackupSnackbarBookCount) {
        if (addBooksPage) return@LaunchedEffect // the page says it in words (rule 5)
        val bookCount = viewState.cloudBackupSnackbarBookCount ?: return@LaunchedEffect
        // Not stringResource: on web it is "" in the frame the count arrives, and the snackbar kept that.
        val message = cloudBackupSnackbarMessage(bookCount)
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = cloudBackupSnackbarAction,
            duration = SnackbarDuration.Long,
        )
        intentDispatcher(BooksListIntent.OnCloudBackupSnackbarDismissed)
        if (result == SnackbarResult.ActionPerformed) onNavigateToParrotCloud()
    }
    viewState.importSummary?.takeIf { !addBooksPage }?.let { summary ->
        val text = importSummaryText(summary)
        LaunchedEffect(summary) {
            snackbarHostState.showSnackbar(message = text, duration = SnackbarDuration.Long)
            intentDispatcher(BooksListIntent.OnImportSummaryDismissed)
        }
    }
    LaunchedEffect(viewState.importRefusal) {
        if (addBooksPage) return@LaunchedEffect // the page says it in words (rule 5)
        val refusal = viewState.importRefusal ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = getString(refusal), duration = SnackbarDuration.Long)
        intentDispatcher(BooksListIntent.OnImportRefusalSnackbarDismissed)
    }

    // Starts at the request already made, so coming back to the Library never scrolls it. Not
    // saved: the tab's request count is not either, and starts over after a restored process.
    var scrolledToTopFor by remember { mutableIntStateOf(scrollToTopRequest) }
    LaunchedEffect(scrollToTopRequest) {
        if (scrollToTopRequest == scrolledToTopFor) return@LaunchedEffect
        scrolledToTopFor = scrollToTopRequest
        listState.requestScrollToItem(0)
        gridState.requestScrollToItem(0)
        shelvesState.requestScrollToItem(0)
    }

    // A new sort, filter, tag, source, chip or shelf opens at the first book, whichever view is drawn. Saved with the
    // place: a book page changes these with the Library gone, and a return with no change keeps the place.
    val scrollKey = listOf(viewState.sortConfig, viewState.filterState, viewState.openStateFilter).toString()
    var scrolledForKey by rememberSaveable { mutableStateOf(scrollKey) }
    LaunchedEffect(scrollKey) {
        if (scrollKey == scrolledForKey) return@LaunchedEffect
        scrolledForKey = scrollKey
        // Not scrollToItem: in grid it waited for the list's first layout and undid the switch's scroll.
        listState.requestScrollToItem(0)
        gridState.requestScrollToItem(0)
        shelvesState.requestScrollToItem(0)
    }

    if (!addBooksPage && viewState.firstBookFiles.isNotEmpty()) {
        val dismiss = { intentDispatcher(BooksListIntent.OnFirstBookImportDismissed) }
        LibraryFirstBookImportDialog(
            fileNames = viewState.firstBookFiles.map { it.name },
            bookCount = viewState.firstBookFiles.size + (viewState.firstBookAudioDrafts?.sumOf { 1 - it.files.size } ?: 0),
            web = isWebPlatform(),
            cloudAvailable = viewState.supportsCloudBackup,
            onAdd = { intentDispatcher(BooksListIntent.OnFirstBookImportConfirmed) },
            onBack = { dismiss(); chooseFirstBookFile() },
            onDismiss = dismiss,
        )
    }
    if (firstBookLibrary && firstBook != null) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            onBackCompleted = { intentDispatcher(BooksListIntent.OnFirstBookAddedDismissed) },
        )
    }

    if (viewState.isImporting) {
        val audioProgress = viewState.audiobookProgress
        if (audioProgress != null) AudiobookProgressDialog(audioProgress) else ImportingDialog()
    }
    viewState.audiobookDrafts?.let { drafts ->
        AudiobookConfirmSheet(
            drafts = drafts,
            leftOut = viewState.audiobookDraftsLeftOut,
            onConfirm = { intentDispatcher(BooksListIntent.OnAudiobookFolderConfirmed) },
            onDismiss = { intentDispatcher(BooksListIntent.OnAudiobookFolderDismissed) },
        )
    }

    if (viewState.showImportBackupAttestation) ImportBackupDialog(viewState, intentDispatcher)

    if (viewState.showCloudBackupSelection) {
        CloudBackupSelectionSheet(
            books = viewState.cloudBackupBooks,
            selectedBookIds = viewState.selectedCloudBackupBookIds,
            selectedBytes = viewState.selectedCloudBackupBytes,
            availableBytes = viewState.cloudStorageAvailableBytes,
            storageLoading = viewState.isLoadingCloudStorage,
            storageUnavailable = viewState.cloudStorageUnavailable,
            rightsAttested = viewState.cloudBackupRightsAttested,
            isAdding = viewState.isAddingBooksToCloud,
            failed = viewState.cloudBackupFailed,
            failureReason = viewState.cloudBackupFailureReason,
            onBookToggled = { bookId, selected ->
                intentDispatcher(BooksListIntent.OnCloudBackupBookToggled(bookId, selected))
            },
            onSelectAll = { intentDispatcher(BooksListIntent.OnCloudBackupSelectAll) },
            onSelectNone = { intentDispatcher(BooksListIntent.OnCloudBackupSelectNone) },
            onRightsChanged = { attested ->
                intentDispatcher(BooksListIntent.OnCloudBackupAttestationChanged(attested))
            },
            onConfirm = { intentDispatcher(BooksListIntent.OnCloudBackupConfirmed) },
            onDismiss = { intentDispatcher(BooksListIntent.OnCloudBackupDismissed) },
        )
    }

    viewState.smartEditor?.let { target ->
        val editing = target.shelfId?.let { id -> viewState.smartShelves.find { it.id == id } }
        val close = { intentDispatcher(BooksListIntent.OnSmartEditorClosed) }
        SmartShelfEditor(
            shelf = editing,
            viewState = viewState,
            wide = LocalWindowWidthClass.current == WindowWidthClass.Expanded,
            onSave = { name, matchAll, rules ->
                intentDispatcher(BooksListIntent.OnSaveSmartShelf(editing?.id, name, matchAll, rules))
            },
            onDelete = { editing?.let { intentDispatcher(BooksListIntent.OnDeleteSmartShelf(it.id)) } },
            onDismiss = close,
        )
    }

    val iphoneAccessibilityText = compact && iosPhone && LocalDensity.current.fontScale >= 1.5f
    val libraryViewsInFilters = !compactToolbar && iosPhone && phoneUpright && !addBooksPage && !viewState.isLibraryEmpty

    if (compactToolbar && showBrowse) {
        CompactLibraryBrowse(
            view = selectedLibraryView,
            groupTitle = groupTitle,
            onView = { view ->
                showBrowse = false
                changeLibraryView(view)
                runCatching { browseFocus.requestFocus() }
            },
            onSelect = {
                showBrowse = false
                intentDispatcher(BooksListIntent.OnSelectionModeEntered)
            }.takeIf { compactVisibleBooks.isNotEmpty() },
            onManage = {
                showBrowse = false
                viewState.selectedSmartShelf?.let { intentDispatcher(BooksListIntent.OnSmartEditorOpened(it.id)) }
                    ?: run { managingShelf = true }
            }.takeIf { viewState.selectedShelf != null || viewState.selectedSmartShelf != null },
            onDismiss = {
                showBrowse = false
                runCatching { browseFocus.requestFocus() }
            },
        )
    }
    if (managingShelf) viewState.selectedShelf?.let { shelf ->
        ManageShelfSheet(
            shelf = shelf,
            shelves = viewState.shelves,
            books = viewState.books,
            parrotActive = viewState.parrotActive,
            intentDispatcher = intentDispatcher,
            onDismiss = { managingShelf = false; runCatching { browseFocus.requestFocus() } },
            onAddBooks = { managingShelf = false; fillingShelf = true },
        )
    }
    if (compactToolbar && fillingShelf) viewState.selectedShelf?.let { shelf ->
        CompactLibraryShelfPicker(shelf, viewState.books, intentDispatcher) { fillingShelf = false }
    }

    // These sheets belong to the phone: unfolding with one open closes it.
    if (showFilters && compact) {
        FiltersSheet(
            viewState = viewState,
            availableHomes = filterHomes,
            intentDispatcher = intentDispatcher,
            libraryViews = if (libraryViewsInFilters) {
                {
                    LibraryViews(selectedLibraryView, { view ->
                        showFilters = false
                        changeLibraryView(view)
                        if (view != LibraryView.Series) runCatching { filtersFocus.requestFocus() }
                    })
                }
            } else null,
            onDismiss = {
                showFilters = false
                runCatching { filtersFocus.requestFocus() }
            },
            compactScope = if (compactToolbar) groupTitle ?: selectedLibraryView.title() else null,
        )
    }
    if (creatingShelf) {
        NewShelfSheet(
            shelves = viewState.shelves,
            parrotActive = viewState.parrotActive,
            onCreate = { name -> intentDispatcher(BooksListIntent.OnCreateShelf(name, open = true)) },
            onDismiss = { creatingShelf = false },
            onMakeSmart = { intentDispatcher(BooksListIntent.OnSmartEditorOpened(null)) },
        )
    }
    if (addBooksPage) {
        // What the page said is not carried on to the Library or the next visit.
        val keepNotice by rememberUpdatedState(keepNoticeOnLeave)
        val hostNote by rememberUpdatedState(addBooksNote)
        DisposableEffect(Unit) {
            onDispose {
                // A child page pushed on this one (or a rotation) is not a leave: the notice stays pending.
                if (keepNotice()) return@onDispose
                hostNote?.onDismiss?.invoke()
                intentDispatcher(BooksListIntent.OnImportRefusalSnackbarDismissed)
                intentDispatcher(BooksListIntent.OnImportSummaryDismissed)
                intentDispatcher(BooksListIntent.OnCloudBackupSnackbarDismissed)
            }
        }
        val messages = mutableListOf<AddBooksMessage>()
        addBooksNote?.let { messages += AddBooksMessage(StatusKind.Note, it.text, onDismiss = it.onDismiss) }
        viewState.importRefusal?.let { refusal ->
            messages += AddBooksMessage(importRefusalKind(refusal), StatusText(refusal), onDismiss = { intentDispatcher(BooksListIntent.OnImportRefusalSnackbarDismissed) })
        }
        viewState.importSummary?.let { summary ->
            messages += AddBooksMessage(
                importSummaryKind(summary), StatusText(StringRes.add_books_message, listOf(importSummaryText(summary))),
                onDismiss = { intentDispatcher(BooksListIntent.OnImportSummaryDismissed) },
            )
        }
        viewState.cloudBackupSnackbarBookCount?.let { count ->
            val dismiss = { intentDispatcher(BooksListIntent.OnCloudBackupSnackbarDismissed) }
            messages += AddBooksMessage(
                StatusKind.Done,
                if (count == 1) StatusText(StringRes.cloud_backup_selection_snackbar_one) else StatusText(StringRes.cloud_backup_selection_snackbar_count, listOf(count)),
                onDismiss = dismiss,
                fixLabel = StatusText(cloudBackupSnackbarActionLabel()),
                onFix = { dismiss(); onNavigateToParrotCloud() },
            )
        }
        AddBooksPage(
            onBack = onCloseAddBooks,
            onDevice = { filePickerLauncher.launch() },
            onAudioFolder = onAudioFolder,
            onRead = readAnything,
            onClipboard = readClipboard,
            linksWork = readLink != null,
            offline = rememberDeviceOffline(),
            yourSources = yourSources ?: {},
            onGetBooks = onNavigateToGetBooks,
            onConnectSource = onNavigateToAddServer,
            messages = messages,
            pasteCleared = pasteCleared,
            modifier = modifier,
        )
        return
    }

    val colors = Ember.colors
    val shelfViews = LocalShelfViews.current.takeUnless { compactToolbar }
    // Web draws its own "N selected" bar in place of the shelf toolbar row (over search results, at the top),
    // so it never shows the phone's header and bottom actions.
    val webSelectionBar = shelfViews != null && viewState.isSelecting
    val sharedSelectionBar = viewState.isSelecting && shelfViews == null
    val previewSelectionFooter = compactToolbar && sharedSelectionBar && !isSearchActive &&
        groupTitle == null && selectedLibraryView != LibraryView.All
    // Wide windows: content centred (docs/wide-layout-plan.txt); the title and dock scroll away
    // with the list as on a phone, but stay fixed at the top while search is in use.
    val wide = !compact
    val wideHeaderFixed = wide && isSearchActive
    val showLibraryViews = !compactToolbar && !wide && !sharedSelectionBar && !isSearchActive && !libraryViewsInFilters
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val shortWide = wide && !webPointer && windowHeight < 360.dp && windowWidth >= 760.dp
    // The short header leaves room for books. The capped toolbar still needs two rows at larger text sizes.
    val shortWideToolbarFitsOneRow = shortWide && LocalDensity.current.fontScale <= 1f
    LaunchedEffect(wide) {
        intentDispatcher(BooksListIntent.OnCompactChanged(!wide))
        // New shelf also opens from the wide row, so it closes only on leaving Compact, not behind a phone check.
        if (wide) { showFilters = false; showBrowse = false; creatingShelf = false; managingShelf = false; fillingShelf = false }
    }
    val shownViewMode = viewState.libraryDisplayMode(selectedLibraryView, compact = !wide)
    val phoneViewMode = if (phoneUpright) shownViewMode.forSwitch() else shownViewMode
    // Column layout: rows stay on the header's site column, shown (the insets already narrow the area) or hidden.
    val rowModifier = if (columnLayout) Modifier.fillMaxWidth().siteColumn() else if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier
    // Focusing the field in the list starts search, which moves the dock to the fixed copy:
    // focus follows it there, so typing never loses the field.
    var refocusFixedDock by remember { mutableStateOf(false) }
    LaunchedEffect(wideHeaderFixed) {
        if (wideHeaderFixed && refocusFixedDock) searchFocusRequester.requestFocus()
        refocusFixedDock = false
    }
    val dock: @Composable (Modifier, Boolean) -> Unit = { dockModifier, atTop ->
        if (searchText == null && !LocalListPaneChromeInFrame.current) LibraryDock(
            searchFieldState = searchFieldState,
            isSearchActive = isSearchActive,
            focusRequester = searchFocusRequester,
            onSearchFocused = {
                if (wide && !isSearchActive) refocusFixedDock = true
                intentDispatcher(BooksListIntent.OnSearchActivated)
            },
            onSearchSubmitted = {
                intentDispatcher(
                    BooksListIntent.OnSearchSubmitted(searchFieldState.text.toString()),
                )
                focusManager.clearFocus()
            },
            onCloseSearch = closeSearch,
            onAddClick = onNavigateToAddBooks,
            modifier = dockModifier,
            atTop = atTop,
            iconOnlyAdd = !wide,
            softAdd = continueShowing && !wide && !iosPhone,
            shortSearchHint = iphoneAccessibilityText,
        )
    }
    val switchView: (BookListViewMode) -> Unit = switchView@{ viewMode ->
        if (!wide && selectedLibraryView == LibraryView.Authors && viewMode == BookListViewMode.LIST) {
            return@switchView
        }
        localLibraryView = LibraryView.All
        onLibraryViewChanged(LibraryView.All)
        // The other view opens as far into the header as this one, so the switch stays put.
        if (viewMode == BookListViewMode.GRID && listState.firstVisibleItemIndex == 0) {
            gridState.requestScrollToItem(0, listState.firstVisibleItemScrollOffset)
        } else if (viewMode == BookListViewMode.LIST && gridState.firstVisibleItemIndex == 0) {
            listState.requestScrollToItem(0, gridState.firstVisibleItemScrollOffset)
        }
        intentDispatcher(BooksListIntent.OnViewModeChanged(viewMode))
    }
    // The shelf bar keeps the reading width in grid too, so its toggle never moves under the pointer.
    val topModifier = if (wide && !columnLayout) Modifier.centredMaxWidth(contentMaxWidth) else Modifier.fillMaxWidth().siteColumn()
    val topAbove: @Composable ColumnScope.() -> Unit = {
            if (phoneUpright && !compactToolbar) {
                // The same space sits above the chips when they follow the dock.
                if (!showLibraryViews) Spacer(Modifier.height(12.dp))
            } else if (!wide && !compactToolbar) LibraryHiddenHeading()
            // Same reading width as the fixed copy, so nothing jumps when search starts.
            if (shortWide && !wideHeaderFixed) {
                LibraryHiddenHeading()
                Row(rowModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(3f)) { dock(Modifier, true) }
                    if (headerContent != null) Column(Modifier.weight(2f)) {
                        headerContent(viewState.books, viewState.bookProgressInfo)
                    }
                }
            } else if (wide && !wideHeaderFixed) {
                Column(if (columnLayout) Modifier.fillMaxWidth() else Modifier.centredMaxWidth(contentMaxWidth)) {
                    if (onVisitBack == null) LibraryHeader()
                    dock(Modifier, true)
                }
            }

            if (wide && !shortWide) {
                // A Column: in a Box the blocks drew over each other (QA-BUG-2276, 2391).
                Column(rowModifier) {
                    // 12dp under the search bar: the chips touched it (QA-BUG-2382).
                    if (headerContent != null) Spacer(Modifier.height(12.dp))
                    headerContent?.invoke(viewState.books, viewState.bookProgressInfo)
                }
            } else if (!wide && !viewState.isSelecting) {
                headerContent?.invoke(viewState.books, viewState.bookProgressInfo)
            }

            if (viewState.showCloudBackupNote) {
                CloudBackupNoteCard(
                    bookCount = viewState.localOnlyBookCount,
                    onClick = { intentDispatcher(BooksListIntent.OnCloudBackupClicked) },
                    onDismiss = { intentDispatcher(BooksListIntent.OnCloudBackupNoteDismissed) },
                )
            }

            if (viewState.showLinkSuggestionsBanner) {
                LaunchedEffect(Unit) { intentDispatcher(BooksListIntent.OnLinkSuggestionsVisible) }
                LinkSuggestionsBanner(
                    suggestionCount = viewState.linkSuggestionCount,
                    onClick = onNavigateToLinkReview,
                )
            }

            if (!wide) dropboxCards?.invoke(false)

            // The column holds the shelves and the tag while it shows; Compact pins its row with the controls.
            if (wide && !showColumn && !viewState.isLibraryEmpty) {
                ShelvesRow(viewState, intentDispatcher, wide, onNewShelf = { creatingShelf = true }, singleLine = shortWide)
            }
    }
    val hiddenAdditions = remember(viewState, pendingAdditions) { viewState.hiddenCatalogueAdditions(pendingAdditions) }
    val hasHiddenAdditions = hiddenAdditions.isNotEmpty()
    val toolbarRow: @Composable ColumnScope.() -> Unit = {
            val shelfName = if (hasHiddenAdditions) viewState.shelfNameForSummary(true)
                else viewState.selectedShelf?.name ?: viewState.selectedSmartShelf?.name
            if (webSelectionBar) shelfViews?.SelectionBar(viewState, intentDispatcher, Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            else if (!viewState.isLibraryEmpty) ShelfHeader(
                shelfName = shelfName,
                showShelfName = !hasHiddenAdditions || shelfName != null,
                shelfOrder = viewState.selectedShelf != null,
                bookCount = viewState.filteredBooks.size,
                activeFilterCount = viewState.effectiveFilterState.activeFilterCount,
                onFiltersClicked = {
                    when {
                        columnLayout -> onFilterColumnShownChange(!filterColumnShown)
                        popoverLayout -> showFilterPopover = !showFilterPopover
                        else -> showFilterPopover = true
                    }
                },
                filtersShown = if (columnLayout) filterColumnShown else null,
                // The toolbar stays put while Filters hides or shows the column.
                oneRow = columnLayout || shortWideToolbarFitsOneRow,
                constrainSort = shortWideToolbarFitsOneRow,
                filtersPopup = if (!showFilterPopover) null else {
                    {
                        EmberPopover(onDismiss = { showFilterPopover = false }) {
                            FilterSheetContent(
                                filterState = viewState.filterState,
                                availableHomes = filterHomes,
                                onFilterToggle = { filter -> intentDispatcher(BooksListIntent.OnQuickFilterToggled(filter)) },
                                onHomeFilterChanged = { home -> intentDispatcher(BooksListIntent.OnHomeFilterChanged(home)) },
                                onClearAllFilters = { intentDispatcher(BooksListIntent.OnClearAllFilters) },
                                tags = viewState.allTags,
                                onTagSelected = { intentDispatcher(BooksListIntent.OnTagFilterSelected(it)) },
                            )
                        }
                    }
                },
                sortConfig = viewState.sortConfig,
                onSortChanged = { sortConfig ->
                    intentDispatcher(BooksListIntent.OnSortChanged(sortConfig))
                },
                viewMode = shownViewMode,
                onViewModeChanged = switchView,
                viewSwitch = shelfViews?.let { views ->
                    { onChanged -> views.ViewSwitch(shownViewMode, onChanged) }
                },
                onSelect = { intentDispatcher(BooksListIntent.OnSelectionModeEntered) }
                    .takeIf { !viewState.isSelecting && viewState.filteredBooks.isNotEmpty() },
            )
            viewState.selectedSmartShelf?.takeUnless { webSelectionBar }?.let { smart ->
                SmartShelfSummary(smart, onEditRules = { intentDispatcher(BooksListIntent.OnSmartEditorOpened(smart.id)) })
            }
    }
    // Compact: chips and the controls, or the web's selection bar. They pin, so they carry the screen's background.
    val showPhoneBar = !compactToolbar && !wide && !viewState.isLibraryEmpty && (webSelectionBar || !isSelecting) &&
        !(viewState.isLoading && viewState.books.isEmpty())
    val temporaryAllBooks = viewState.revealedBookId != null
    val explainInPinnedControls = temporaryAllBooks && showPhoneBar && shelfViews == null && !isSearchActive &&
        viewState.filteredBooks.isNotEmpty()
    val phoneBar: @Composable () -> Unit = {
        if (showPhoneBar) Column(Modifier.fillMaxWidth().background(colors.bg)) {
            if (webSelectionBar) {
                shelfViews.SelectionBar(viewState, intentDispatcher, Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            } else {
                if (!phoneUpright) {
                    if (viewState.showChipRow) {
                        ShelvesRow(viewState, intentDispatcher, wide = false, onNewShelf = { creatingShelf = true }, scrollState = chipScroll, broughtIn = chipBroughtIn)
                    } else {
                        Text(
                            text = phoneShelfLine(viewState, hasHiddenAdditions),
                            style = Ember.type.section,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
                        )
                    }
                }
                PhoneLibraryControls(
                    legacy = !phoneUpright,
                    activeFilterCount = viewState.effectiveFilterState.activeFilterCount,
                    onFilters = { showFilters = true },
                    onSelect = { intentDispatcher(BooksListIntent.OnSelectionModeEntered) }.takeIf { viewState.filteredBooks.isNotEmpty() },
                    viewMode = phoneViewMode,
                    onViewModeChanged = switchView,
                    filtersFocus = filtersFocus,
                    viewSwitch = shelfViews?.let { views -> { onChanged -> views.ViewSwitch(shownViewMode, onChanged) } },
                )
                val statusHasContext = selectedLibraryView != LibraryView.All ||
                    viewState.openStateFilter != null || viewState.effectiveFilterState.hasActiveFilters
                if (phoneUpright && (!libraryViewsInFilters || statusHasContext)) {
                    PhoneStatusLine(viewState, intentDispatcher, selectedLibraryView, hasHiddenAdditions)
                }
                if (explainInPinnedControls) TemporaryAllBooksExplanation()
                // Inside the pinned bar so the gap stays opaque and books scroll under it cleanly.
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    val phoneBelow: @Composable () -> Unit = {
        if (compactToolbar) {
            if (!isSelecting) {
                viewState.selectedSmartShelf?.let { smartShelf ->
                    val count = compactVisibleBooks.size
                    val bookCount = pluralStringResource(Res.plurals.shelves_books, count, count)
                    CompactLibraryViewActions(
                        summary = "${stringResource(StringRes.shelves_smart_summary_prefix)} · ${smartRulesText(smartShelf)} · $bookCount",
                    )
                }
            }
            if (isSelecting) Text(
                stringResource(StringRes.books_library_selecting_from, groupTitle ?: selectedLibraryView.title()),
                style = Ember.type.meta, color = colors.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            CompactLibraryFilterSummary(viewState) { intentDispatcher(BooksListIntent.OnClearAllFilters) }
            if (!isSelecting) {
                if (viewState.libraryGroup is LibraryGroup.Series && onContinueSeries != null) {
                    compactVisibleBooks.firstOrNull { viewState.readingState(it) == com.retro99.books.domain.BookReadingState.Started }
                        ?.let { book ->
                            EmberSettingRow(
                                title = book.title, subtitle = stringResource(StringRes.continue_series_title),
                                onClick = { onContinueSeries(book) }, trailing = { EmberChevron() },
                            )
                        }
                }
            }
        } else viewState.selectedSmartShelf?.takeUnless { webSelectionBar || isSelecting }?.let { smart ->
            SmartShelfSummary(smart, onEditRules = { intentDispatcher(BooksListIntent.OnSmartEditorOpened(smart.id)) })
        }
    }
    val topContent: @Composable () -> Unit = {
        Column(topModifier) {
            topAbove()
            if (wide) {
                toolbarRow()
                dropboxCards?.invoke(false)
            }
        }
    }
    // Web's own shelf views take the toolbar row apart, so it can stick to the top while selecting.
    val shelfTop: @Composable () -> Unit = { Column(topModifier) { topAbove() } }
    val shelfToolbar: @Composable () -> Unit = {
        Box(Modifier.fillMaxWidth().background(colors.bg)) {
            Column(topModifier) {
                if (wide) toolbarRow() else {
                    phoneBar()
                    phoneBelow()
                }
            }
        }
    }

    CompositionLocalProvider(LocalShelfAdditions provides rememberShelfAdditions(viewState, pendingAdditions, onEditionsSeen, sourceNameForBook)) {
    Scaffold(
        modifier = modifier,
        containerColor = colors.bg,
        snackbarHost = {
            // Wide windows have no bottom dock to clear.
            EmberSnackbarHost(snackbarHostState, modifier = Modifier.padding(bottom = if (wide) 0.dp else 96.dp))
        },
        // Bottom insets belong to the dock, which rides above the keyboard while searching.
        contentWindowInsets = WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
        ),
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            if (onVisitBack != null) EmberTopBar(stringResource(StringRes.books_library_title), onBack = onVisitBack, applyStatusBarInset = false)
            if (hasHiddenAdditions) CatalogueAdditionNotice(hiddenAdditions, onShowAllBooks, onEditionsSeen)
            if (firstBookLibrary) {
                val offline = rememberDeviceOffline()
                val paste = rememberPasteBookAction(readAnything, readClipboard, readLink != null, offline, pasteCleared)
                val viewLibrary = { intentDispatcher(BooksListIntent.OnFirstBookAddedDismissed) }
                LibraryFirstBook(
                    book = firstBook,
                    bookCount = viewState.books.size,
                    connectedStatus = dropboxCards?.let { cards -> { cards(true) } },
                    skipped = viewState.firstBookSkipped,
                    onChoose = chooseFirstBookFile,
                    onPaste = paste,
                    onAddBooks = onNavigateToAddBooks,
                    onOpen = {
                        viewState.firstBookAdded?.let { added ->
                            viewLibrary()
                            onOpenImportedBook(added.bookId, added.bookType)
                        }
                    },
                    onViewLibrary = viewLibrary,
                    web = isWebPlatform(),
                    linksWork = readLink != null,
                    modifier = Modifier.weight(1f),
                )
                return@Column
            }
            if (compactToolbar && !sharedSelectionBar) {
                if (isSearchActive) {
                    CompactLibrarySearch(
                        searchFieldState, searchFocusRequester,
                        label = if (groupTitle != null && !viewState.searchWholeLibrary) {
                            stringResource(StringRes.books_library_search_group, groupTitle)
                        } else stringResource(StringRes.books_library_search_all),
                        onSubmitted = {
                            intentDispatcher(BooksListIntent.OnSearchSubmitted(searchFieldState.text.toString()))
                            focusManager.clearFocus()
                        },
                        onClose = closeSearch,
                        onClear = {
                            searchFieldState.edit { delete(0, length) }
                            searchFocusRequester.requestFocus()
                        },
                    )
                } else CompactLibraryToolbar(
                    title = groupTitle ?: selectedLibraryView.title(),
                    openGroupView = openGroupView,
                    filterCount = viewState.compactFilterCount,
                    browseFocus = browseFocus,
                    filtersFocus = filtersFocus,
                    onBack = closeGroup,
                    onBrowse = { showBrowse = true },
                    onSearch = { intentDispatcher(BooksListIntent.OnSearchActivated) },
                    onFilters = { showFilters = true },
                    onAdd = onNavigateToAddBooks,
                )
            } else if (!wide && !sharedSelectionBar) {
                if (phoneUpright && !isSearchActive && !LocalListPaneChromeInFrame.current && onVisitBack == null) {
                    LibraryHeader(titleStyle = Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 30.sp))
                }
                dock(Modifier, true)
                if (showLibraryViews) {
                    Spacer(Modifier.height(12.dp))
                    LibraryViews(selectedLibraryView, changeLibraryView)
                }
            }
            if (sharedSelectionBar) {
                EmberSelectionHeader(
                    title = stringResource(StringRes.books_selected_count, viewState.shownPicks().size),
                    clearLabel = stringResource(StringRes.books_select_clear),
                    selectAllLabel = stringResource(
                        if (viewState.allShownPicked) StringRes.books_deselect_all else StringRes.books_select_all,
                    ),
                    onClear = { intentDispatcher(BooksListIntent.OnSelectionCleared) },
                    onSelectAll = { intentDispatcher(BooksListIntent.OnSelectAll) },
                    // Web: on the site's column with the books, not out at the window's corners.
                    modifier = if (webPointer) rowModifier else Modifier,
                )
            }
            if (wideHeaderFixed) {
                // Title and search keep the reading width in every view mode, so they never jump.
                val fixedHeader: @Composable (Modifier) -> Unit = { column ->
                    Column(column) {
                        if (onVisitBack == null) LibraryHeader()
                        dock(Modifier, true)
                    }
                }
                if (showColumn) {
                    // Where the shelf's own header sits beside the filter column, so the title keeps its place (QA-BUG-3212).
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val margin = filterColumnMargin()
                        fixedHeader(Modifier.padding(start = margin + FILTER_COLUMN_SHELF_OFFSET, end = margin))
                    }
                } else fixedHeader(Modifier.centredMaxWidth(contentMaxWidth))
            }
            if (temporaryAllBooks && !explainInPinnedControls) {
                Column(topModifier) { TemporaryAllBooksExplanation() }
            }
            val shelfArea: @Composable BoxScope.() -> Unit = {
                val insets = LocalShelfInsets.current
                val refreshState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = viewState.isRefreshing,
                    onRefresh = { intentDispatcher(BooksListIntent.OnRefresh) },
                    modifier = Modifier.fillMaxSize(),
                    state = refreshState,
                    // The default indicator, kept over the rows when the filter column moves them.
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = refreshState,
                            isRefreshing = viewState.isRefreshing,
                            modifier = Modifier.align(Alignment.TopCenter).padding(start = insets.start, end = insets.end),
                        )
                    },
                ) {
                    if (isSearchActive) {
                        Column(modifier = Modifier.fillMaxSize().padding(start = insets.start, end = insets.end)) {
                            if (!wide && !compactToolbar) LibraryHiddenHeading()
                            if (compactToolbar) {
                                if (groupTitle != null && !isSelecting) CompactLibrarySearchScope(
                                    selectedLibraryView, viewState.searchWholeLibrary,
                                ) { wholeLibrary ->
                                    intentDispatcher(BooksListIntent.OnLibrarySearchScopeChanged(wholeLibrary))
                                    searchListState.requestScrollToItem(0)
                                }
                                CompactLibraryFilterSummary(viewState) { intentDispatcher(BooksListIntent.OnClearAllFilters) }
                            }
                            // Search results have no toolbar row: the bar stands above them, on their column,
                            // so selection can be cancelled.
                            if (webSelectionBar) shelfViews?.SelectionBar(viewState, intentDispatcher, rowModifier.padding(horizontal = 12.dp))
                            LibrarySearchContent(
                                viewState = viewState,
                                listState = searchListState,
                                intentDispatcher = intentDispatcher,
                                onRecentRun = { recent ->
                                    focusManager.clearFocus()
                                    intentDispatcher(
                                        BooksListIntent.OnRecentSearchSelected(recent, run = true),
                                    )
                                },
                                onClearSearch = {
                                    searchFieldState.edit { delete(0, length) }
                                    if (searchText == null) searchFocusRequester.requestFocus()
                                },
                                modifier = Modifier.weight(1f).then(rowModifier),
                            )
                        }
                    } else if (compactToolbar && groupTitle == null && selectedLibraryView == LibraryView.Shelves) {
                        previewStates.SaveableStateProvider(selectedLibraryView.name) {
                            PhoneShelvesView(
                                viewState, intentDispatcher, shelvesState, top = { topContent(); phoneBelow() },
                                pinned = phoneBar, onNewShelf = { creatingShelf = true },
                                onOpenGroup = resetBookScroll,
                            )
                        }
                    } else if (compactToolbar && groupTitle == null && selectedLibraryView in listOf(LibraryView.Authors, LibraryView.Series)) {
                        val filtered = remember(viewState) { viewState.filteredBooks }
                        previewStates.SaveableStateProvider(selectedLibraryView.name) {
                            LazyColumn(state = shelvesState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                                item(key = "top") { topContent(); phoneBelow() }
                                if (selectedLibraryView == LibraryView.Authors) {
                                    libraryAuthors(filtered).forEach { (author, books) ->
                                        item(key = "author:$author") {
                                            CompactLibraryPreviewGroup(author, books, viewState, intentDispatcher) { openGroup(LibraryGroup.Author(author)) }
                                        }
                                    }
                                } else {
                                    librarySeries(filtered).forEach { (series, books) ->
                                        item(key = "series:${series.uuid}") {
                                            CompactLibraryPreviewGroup(series.name, books, viewState, intentDispatcher) { openGroup(series) }
                                        }
                                    }
                                }
                                if (filtered.isEmpty() && !viewState.isLoading) item {
                                    Text(
                                        stringResource(
                                            if (viewState.compactFilterCount > 0) StringRes.books_library_no_matching_group_books
                                            else if (selectedLibraryView == LibraryView.Authors) StringRes.books_view_authors_empty
                                            else StringRes.books_library_series_empty,
                                        ),
                                        style = Ember.type.meta, color = colors.ink2, modifier = Modifier.padding(20.dp),
                                    )
                                }
                            }
                        }
                    } else if (!compactToolbar && selectedLibraryView == LibraryView.Authors && !wide && !isSelecting) {
                        val authors = libraryAuthors(viewState.filteredBooks)
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                            item { topContent() }
                            stickyHeader { phoneBar() }
                            authors.forEach { (author, books) ->
                                item(key = "author:$author") {
                                    Text(author, style = Ember.type.section, color = colors.ink,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).semantics { heading() })
                                }
                                items(books.size, key = { "$author:${books[it].serverId}:${books[it].uuid}" }) { index ->
                                    val book = books[index]
                                    BookItemCard(
                                        book = book,
                                        onClick = { intentDispatcher(viewState.openBook(book)) },
                                        onFavoriteClick = { intentDispatcher(BooksListIntent.OnFavoriteClicked(book.uuid)) },
                                        isFavorite = book.uuid in viewState.favoriteBookUuids,
                                        progressInfo = viewState.bookProgressInfo[book.uuid],
                                        finished = viewState.isFinished(book),
                                        activeCloudUploads = viewState.activeCloudUploads[book.uuid].orEmpty(),
                                        showServerBadge = viewState.showServerBadge,
                                        sourceLabel = viewState.entryLabels[book.serverId],
                                        onLongClick = { intentDispatcher(BooksListIntent.OnSelectionStarted(book.uuid)) },
                                        link = viewState.openBook(book).link,
                                    )
                                }
                            }
                            if (authors.isEmpty() && !viewState.isLoading) item {
                                Text(stringResource(StringRes.books_view_authors_empty), style = Ember.type.meta,
                                    color = colors.ink2, modifier = Modifier.padding(24.dp))
                            }
                        }
                    } else if (viewState.filteredBooks.isEmpty() && !viewState.isLoading) {
                        Column(modifier = Modifier.fillMaxSize().padding(start = insets.start, end = insets.end)) {
                            // Unbounded height here, so the Continue reading card keeps its own size instead of filling the screen.
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                topContent()
                                // An empty library has nothing to search or filter: Add books is its one action (QA-BUG-2374).
                                if (!wide && !viewState.isLibraryEmpty) {
                                    phoneBar()
                                    phoneBelow()
                                }
                            }
                            val smartEmpty = viewState.selectedSmartShelf?.takeIf {
                                viewState.compactFilterCount == 0 && viewState.searchQuery.isBlank()
                            }
                            if (smartEmpty != null) {
                                SmartShelfEmpty(
                                    onEditRules = { intentDispatcher(BooksListIntent.OnSmartEditorOpened(smartEmpty.id)) },
                                    modifier = Modifier.weight(1f),
                                )
                            } else EmptyBooksState(
                                hasActiveFilters = if (compactToolbar) viewState.compactFilterCount > 0 else viewState.effectiveFilterState.hasActiveFilters,
                                // Nothing else narrows the list: the shelf itself has no books.
                                emptyShelf = viewState.selectedShelf != null &&
                                    !viewState.effectiveFilterState.hasActiveFilters && viewState.searchQuery.isBlank(),
                                onShowAllBooks = { intentDispatcher(BooksListIntent.OnShelfFilterSelected(null)) },
                                onFillShelf = if (compactToolbar && viewState.selectedShelf != null) ({ fillingShelf = true }) else null,
                                onImportBook = onNavigateToAddBooks.takeIf { wide },
                                onResetFilters = {
                                    intentDispatcher(BooksListIntent.OnClearAllFilters)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else if (shelfViews?.drawsShelf(shownViewMode) == true && shownViewMode != BookListViewMode.SHELVES) {
                        shelfViews.Shelf(viewState, intentDispatcher, shelfTop, shelfToolbar, wide)
                    } else if (shownViewMode == BookListViewMode.SHELVES) {
                        PhoneShelvesView(viewState, intentDispatcher, shelvesState, top = topContent, pinned = phoneBar, onNewShelf = { creatingShelf = true })
                    } else if (shownViewMode == BookListViewMode.GRID) {
                        BooksGrid(
                            viewState = viewState,
                            intentDispatcher = intentDispatcher,
                            gridState = gridState,
                            topContent = topContent,
                            pinned = phoneBar.takeIf { showPhoneBar },
                            below = phoneBelow,
                            wide = wide,
                            singleColumn = iphoneAccessibilityText,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        val leadingItems = if (shelfViews != null) 2 else 1 + (if (showPhoneBar) 1 else 0) + (if (wide) 0 else 1)
                        RevealCatalogueShelfRow(viewState, viewState.filteredBooks, leadingItems, { listState.layoutInfo.viewportSize.height }, listState::scrollToItem)
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = insets.start,
                                end = insets.end,
                                bottom = when {
                                    isSelecting -> 96.dp
                                    compactToolbar -> 24.dp
                                    wide -> 0.dp
                                    else -> libraryDockBottomPadding(isSearchActive = false)
                                },
                            ),
                        ) {
                            if (shelfViews == null) {
                                item(key = "top") { topContent() }
                                if (showPhoneBar) stickyHeader(key = "pinned") { phoneBar() }
                                if (!wide) item(key = "below") { phoneBelow() }
                            } else {
                                item(key = "top") { shelfTop() }
                                if (webSelectionBar) stickyHeader(key = "toolbar") { shelfToolbar() } else item(key = "toolbar") { shelfToolbar() }
                            }
                            val books = viewState.filteredBooks
                            val keys = books.lazyListKeys()
                            itemsIndexed(
                                items = books,
                                key = { index, _ -> keys[index] },
                            ) { index, book ->
                                BookItemCard(
                                    modifier = Modifier.animateItem().then(rowModifier).then(if (index == 0) Modifier.tipAnchor("continue") else Modifier),
                                    book = book,
                                    isFavorite = book.uuid in viewState.favoriteBookUuids,
                                    finished = viewState.isFinished(book),
                                    showDivider = index > 0,
                                    onClick = {
                                        intentDispatcher(
                                            if (isSelecting) BooksListIntent.OnSelectionToggled(book.uuid)
                                            else viewState.openBook(book),
                                        )
                                    },
                                    onLongClick = { intentDispatcher(BooksListIntent.OnSelectionStarted(book.uuid)) }
                                        .takeUnless { isSelecting },
                                    selected = if (isSelecting) book.isPickedIn(viewState.selectedBookUuids) else null,
                                    link = viewState.openBook(book).link.takeUnless { isSelecting },
                                    onFavoriteClick = {
                                        intentDispatcher(BooksListIntent.OnFavoriteClicked(book.uuid))
                                    },
                                    progressInfo = viewState.bookProgressInfo[book.uuid],
                                    showServerBadge = viewState.showServerBadge,
                                    sourceLabel = viewState.entryLabels[book.serverId],
                                    activeCloudUploads = viewState.activeCloudUploads[book.uuid].orEmpty(),
                                    subtitleContent = {
                                        val seriesGroup = viewState.libraryGroup as? LibraryGroup.Series
                                        val seriesInfo = if (compactToolbar && seriesGroup != null) {
                                            book.series.firstOrNull { it.uuid == seriesGroup.uuid }
                                        } else book.series.firstOrNull()
                                        if (seriesInfo != null) {
                                            val seriesText = if (seriesInfo.position != null) {
                                                stringResource(StringRes.books_series_with_position, *seriesLineArgs(seriesInfo.name, seriesInfo.position).toTypedArray())
                                            } else {
                                                seriesInfo.name
                                            }
                                            Text(
                                                text = seriesText,
                                                style = Ember.type.meta,
                                                color = colors.accentText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                if (!isSearchActive && shelfViews?.drawsShelf(shownViewMode) != true) {
                    EmberScrollbar(
                        when {
                            compactToolbar && groupTitle == null && selectedLibraryView != LibraryView.All -> shelvesState
                            !compactToolbar && selectedLibraryView == LibraryView.Authors && !wide -> listState
                            shownViewMode == BookListViewMode.GRID -> gridState
                            shownViewMode == BookListViewMode.SHELVES -> shelvesState
                            else -> listState
                        },
                    )
                }
                if (sharedSelectionBar && !previewSelectionFooter) {
                    PhoneBulkActions(
                        viewState,
                        intentDispatcher,
                        Modifier.align(Alignment.BottomCenter).padding(start = insets.start, end = insets.end),
                    )
                }
                BulkUndoBar(
                    viewState.bulkNotice,
                    intentDispatcher,
                    Modifier.align(Alignment.BottomCenter)
                        .padding(start = insets.start, end = insets.end)
                        .padding(bottom = if (previewSelectionFooter || wide && !sharedSelectionBar) 24.dp else 96.dp),
                )
            }
            if (showColumn) {
                // The shelf spans the window, so the wheel and its scrollbar work from both edges; the filter
                // column lies over its start on web's site column, lined up with the header.
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val margin = filterColumnMargin()
                    // Drawn and hit first, but still first for Tab and screen readers.
                    LibraryFilterColumn(viewState, intentDispatcher, filterHomes, Modifier.zIndex(1f).padding(start = margin))
                    // The shelf's own 20-24 inner padding makes up the rest of the 32 (FILTER_COLUMN_SHELF_OFFSET).
                    CompositionLocalProvider(LocalShelfInsets provides ShelfInsets(start = margin + FILTER_COLUMN_SHELF_OFFSET, end = margin)) {
                        shelfArea()
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), content = shelfArea)
            }
            if (previewSelectionFooter) PhoneBulkActions(viewState, intentDispatcher)
        }
    }
}
}

/** The filter column's 240 and a 12 gap: the shelf and its header start this far right of the column. */
private val FILTER_COLUMN_SHELF_OFFSET = 252.dp

/** Where the filter column starts: on web's site column, 24 dp in (the shelf spans the window). */
@Composable
private fun BoxWithConstraintsScope.filterColumnMargin(): Dp {
    val site = LocalColumnAlignment.current as? SiteColumnAlignment
    return with(LocalDensity.current) {
        val space = constraints.maxWidth
        ((space - minOf(space, site?.widthPx ?: space)) / 2).toDp()
    } + 24.dp
}

/** Screen title. Search and import live in the [LibraryDock]. */
@Composable
internal fun LibraryHeader(
    modifier: Modifier = Modifier,
    titleStyle: androidx.compose.ui.text.TextStyle = Ember.type.screenTitle,
) {
    Row(modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(StringRes.books_library_title),
            style = titleStyle,
            color = Ember.colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
internal fun libraryGridCoverMinSize(wide: Boolean, iosPhone: Boolean): Dp =
    if (wide || iosPhone) 140.dp else 100.dp

@Composable
private fun BooksGrid(
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    gridState: LazyGridState,
    topContent: @Composable () -> Unit,
    /** Compact's chips and controls, pinned at the top of the grid. */
    pinned: (@Composable () -> Unit)?,
    below: @Composable () -> Unit,
    wide: Boolean,
    singleColumn: Boolean,
    modifier: Modifier = Modifier,
) = BoxWithConstraints(modifier) {
    // Wide: the grid's padding grows so its content is at most wideContentMaxWidth, centred,
    // while the whole width still scrolls.
    val insets = LocalShelfInsets.current
    val side = when {
        wide -> 24.dp + ((maxWidth - insets.start - insets.end - wideContentMaxWidth) / 2).coerceAtLeast(0.dp)
        viewState.compactLibrary -> 20.dp
        else -> 24.dp
    }
    val iosPhone = isIosPlatform() && LocalWindowWidthClass.current == WindowWidthClass.Compact
    val leadingItems = 1 + (if (pinned != null) 1 else 0) + (if (wide) 0 else 1)
    RevealCatalogueShelfRow(viewState, viewState.filteredBooks, leadingItems, { gridState.layoutInfo.viewportSize.height }, gridState::scrollToItem)
    LazyVerticalGrid(
        state = gridState,
        columns = if (singleColumn) GridCells.Fixed(1)
            else GridCells.Adaptive(minSize = if (viewState.compactLibrary) 92.dp else libraryGridCoverMinSize(wide, iosPhone)),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = insets.start + side,
            end = insets.end + side,
            bottom = when {
                viewState.isSelecting -> 96.dp
                viewState.compactLibrary -> 24.dp
                wide -> 0.dp
                else -> libraryDockBottomPadding(isSearchActive = false)
            },
        ),
        horizontalArrangement = Arrangement.spacedBy(if (viewState.compactLibrary) 12.dp else 16.dp),
        // Compact: the gap goes under each card instead, or it would open between the pinned rows and the top.
        verticalArrangement = Arrangement.spacedBy(if (wide) 20.dp else 0.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "top") {
            GridFullWidth { topContent() }
        }
        if (pinned != null) stickyHeader(key = "pinned") { GridFullWidth(pinned) }
        if (!wide) item(span = { GridItemSpan(maxLineSpan) }, key = "below") { GridFullWidth(below) }
        if (viewState.isLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = Ember.colors.accent)
                }
            }
        }
        val books = viewState.filteredBooks
        val keys = books.lazyListKeys()
        gridItemsIndexed(
            items = books,
            key = { index, _ -> keys[index] },
        ) { index, book ->
            BookGridCard(
                modifier = Modifier.animateItem().then(if (wide) Modifier else Modifier.padding(bottom = 20.dp)).then(if (index == 0) Modifier.tipAnchor("continue") else Modifier),
                book = book,
                isFavorite = book.uuid in viewState.favoriteBookUuids,
                finished = viewState.isFinished(book),
                onClick = {
                    intentDispatcher(
                        if (viewState.isSelecting) BooksListIntent.OnSelectionToggled(book.uuid)
                        else viewState.openBook(book),
                    )
                },
                onLongClick = { intentDispatcher(BooksListIntent.OnSelectionStarted(book.uuid)) }
                    .takeUnless { viewState.isSelecting },
                selected = if (viewState.isSelecting) book.isPickedIn(viewState.selectedBookUuids) else null,
                link = viewState.openBook(book).link.takeUnless { viewState.isSelecting },
                onFavoriteClick = {
                    intentDispatcher(BooksListIntent.OnFavoriteClicked(book.uuid))
                },
                progressInfo = viewState.bookProgressInfo[book.uuid],
                showServerBadge = viewState.showServerBadge,
                sourceLabel = viewState.entryLabels[book.serverId],
                activeCloudUploads = viewState.activeCloudUploads[book.uuid].orEmpty(),
            )
        }
    }
}

/** The header sits inside the grid's horizontal padding, so it is pulled back out. */
@Composable
private fun GridFullWidth(content: @Composable () -> Unit) {
    Box(modifier = Modifier.layout { measurable, constraints ->
        // Each side rounded as the padding is, so it lines up with the list to the pixel.
        val inset = 24.dp.roundToPx()
        val placeable = measurable.measure(
            constraints.copy(
                minWidth = constraints.maxWidth + 2 * inset,
                maxWidth = constraints.maxWidth + 2 * inset,
            ),
        )
        layout(constraints.maxWidth, placeable.height) {
            placeable.place(-inset, 0)
        }
    }) {
        content()
    }
}

@Composable
private fun EmptyBooksState(
    hasActiveFilters: Boolean,
    emptyShelf: Boolean,
    onShowAllBooks: () -> Unit,
    /** Null where the dock's Add already offers it (Compact). */
    onImportBook: (() -> Unit)?,
    onFillShelf: (() -> Unit)? = null,
    onResetFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (emptyShelf) {
            EmberEmptyState(
                title = stringResource(StringRes.shelves_empty_title),
                message = stringResource(if (onFillShelf == null) StringRes.shelves_empty_body else StringRes.books_library_fill_shelf_hint),
                icon = Icons.Outlined.CollectionsBookmark,
                actionLabel = stringResource(if (onFillShelf == null) StringRes.shelves_empty_action else StringRes.books_library_add_to_this_shelf),
                onAction = onFillShelf ?: onShowAllBooks,
            )
        } else if (hasActiveFilters) {
            EmberEmptyState(
                title = stringResource(StringRes.books_empty_filtered_title),
                message = stringResource(StringRes.books_empty_filtered_subtitle),
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                actionLabel = stringResource(StringRes.books_reset_filters),
                onAction = onResetFilters,
            )
        } else {
            EmberEmptyState(
                title = stringResource(StringRes.books_empty_title),
                message = stringResource(StringRes.books_empty_subtitle),
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                actionLabel = stringResource(StringRes.books_empty_add_cta).takeIf { onImportBook != null },
                onAction = onImportBook,
            )
        }
    }
}

internal fun shouldShowHeaderInEmptyBooksState(
    filteredBooksEmpty: Boolean,
    isLoading: Boolean,
    hasHeaderContent: Boolean,
): Boolean = filteredBooksEmpty && !isLoading && hasHeaderContent

@Composable
private fun ImportingDialog(
    modifier: Modifier = Modifier,
) {
    EmberDialog(
        onDismissRequest = { },
        title = stringResource(StringRes.books_importing),
        actions = emptyList(),
        modifier = modifier,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.height(16.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(48.dp),
                )
                Spacer(modifier = Modifier.height(16.dp))
            }
        },
    )
}

/** Filters opens a popover on the web and from the Medium width class up (tablets), a sheet on phones. */
internal fun filtersAsPopover(webPointer: Boolean, widthClass: WindowWidthClass): Boolean =
    webPointer || widthClass != WindowWidthClass.Compact

@Composable
internal fun ImportBackupDialog(viewState: BooksListViewState, intentDispatcher: IntentDispatcher<BooksListIntent>) {
    val bookTitle = viewState.books.firstOrNull { it.uuid == viewState.pendingAutoBackupBookUuid }?.title
    val consent = if (bookTitle.isNullOrBlank()) {
        stringResource(StringRes.cloud_backup_autobackup_prompt_body)
    } else {
        stringResource(StringRes.cloud_backup_autobackup_prompt_body_named, bookTitle)
    }
    EmberDialog(
        onDismissRequest = {
            if (!viewState.isStartingImportBackup) {
                intentDispatcher(BooksListIntent.OnImportBackupDismissed)
            }
        },
        title = stringResource(StringRes.cloud_backup_autobackup_prompt_title),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.cloud_backup_autobackup_not_now),
                style = EmberDialogActionStyle.Neutral,
                enabled = !viewState.isStartingImportBackup,
                onClick = { intentDispatcher(BooksListIntent.OnImportBackupDismissed) },
            ),
            EmberDialogAction(
                label = stringResource(StringRes.cloud_backup_import_upload),
                style = EmberDialogActionStyle.Main,
                enabled = viewState.importBackupRightsAttested && !viewState.isStartingImportBackup,
                showProgress = viewState.isStartingImportBackup,
                onClick = { intentDispatcher(BooksListIntent.OnImportBackupConfirmed) },
            ),
        ),
        content = {
            Column {
                Text(consent)
                // One TalkBack stop: the checkbox read with its sentence.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .semantics(mergeDescendants = true) {},
                ) {
                    Checkbox(
                        checked = viewState.importBackupRightsAttested,
                        onCheckedChange = {
                            intentDispatcher(BooksListIntent.OnImportBackupAttestationChanged(it))
                        },
                        enabled = !viewState.isStartingImportBackup,
                    )
                    Text(stringResource(StringRes.cloud_backup_attestation_checkbox))
                }
            }
        },
    )
}

/** One Library visit is one `enter:library`: the first composition and each later resume count once each. */
@Composable
internal fun LibraryVisitEffect() {
    val guide = LocalGuideEvents.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { guide.event("enter:library") }
}
