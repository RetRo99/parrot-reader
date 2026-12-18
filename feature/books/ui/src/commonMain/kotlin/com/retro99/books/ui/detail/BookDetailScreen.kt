package com.retro99.books.ui.detail

import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.ui.compose.siteColumn
import com.retro99.books.ui.positions.PositionsDataSource
import com.retro99.books.ui.positions.PositionsViewState
import kotlinx.coroutines.CancellationException
import com.retro99.books.ui.edit.LinkedEditsOffer
import com.retro99.books.ui.edit.SendEditsOffer
import com.retro99.base.ui.compose.wideContentMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberAnchoredMenu
import com.retro99.base.ui.compose.EmberMenuDivider
import com.retro99.base.ui.compose.EmberMenuItem
import androidx.compose.material.icons.outlined.MoreHoriz
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import com.retro99.base.ui.compose.EmberMessageBox
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.statusBars
import com.retro99.base.ui.compose.EmberSnackbarHost
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.retro99.base.ui.BaseScreen
import com.retro99.books.domain.model.BookKind
import com.retro99.base.ui.LoadingScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.books.ui.list.LibraryView
import com.retro99.books.ui.list.rememberIsOnMobileData
import com.retro99.base.network.MobileDataAnswers
import com.retro99.base.ui.compose.Ember
import com.retro99.books.domain.model.BookType
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import androidx.compose.runtime.collectAsState
import org.koin.compose.viewmodel.koinViewModel
import org.koin.compose.koinInject
import androidx.compose.runtime.rememberCoroutineScope
import com.retro99.books.domain.ShelvesRepository
import com.retro99.books.domain.usecase.ShelvesUseCase
import com.retro99.books.ui.model.BookListSettings
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.openingTag
import com.retro99.books.ui.model.withShelf
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.ObserveUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.SaveUserPreferenceUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.retro99.reader.domain.usecase.ResolveSavedBookUseCase
import com.retro99.saved.domain.usecase.ObserveBookSavedItemsUseCase
import org.jetbrains.compose.resources.pluralStringResource
import resources.translations.Res
import resources.translations.books_bulk_mark_finished
import resources.translations.books_bulk_mark_unread
import resources.translations.queue_add
import resources.translations.queue_play_next
import resources.translations.queue_notice_added
import resources.translations.queue_notice_next
import resources.translations.queue_notice_not_on_device
import resources.translations.reader_tts_prepared_dropbox_book_notice
import resources.translations.reader_tts_prepared_dropbox_card_download
import resources.translations.reader_tts_prepared_dropbox_card_other_voice
import resources.translations.dropbox_newer_title
import resources.translations.book_detail_saved_bookmarks
import resources.translations.book_detail_saved_highlights
import resources.translations.book_detail_saved_notes
import resources.translations.book_detail_saved_none
import org.koin.core.parameter.parametersOf
import resources.translations.general_back
import resources.translations.books_detail_add_favorite
import resources.translations.books_detail_remove_favorite
import resources.translations.book_detail_conflict_error
import resources.translations.book_detail_loading
import resources.translations.edit_details_title
import resources.translations.book_detail_remove
import resources.translations.library_remove_from_parrot_button
import resources.translations.reader_overflow_more
import androidx.compose.material3.Text

@Composable
fun BookDetailScreen(
    serverId: String,
    bookUuid: String,
    onNavigateToReader: (
        serverId: String,
        bookUuid: String,
        bookType: BookType,
        bookTitle: String,
        linkedResumeResolved: Boolean,
        listenMode: Boolean,
    ) -> Unit,
    onNavigateToSeriesDetail: (seriesUuid: String, seriesName: String) -> Unit,
    onBack: () -> Unit,
    onNavigateToLinkPicker: (serverId: String, bookUuid: String) -> Unit,
    onNavigateToBookDetail: (serverId: String, bookUuid: String) -> Unit,
    onNavigateToPositions: (serverId: String, bookUuid: String, bookTitle: String) -> Unit,
    onNavigateToServers: () -> Unit,
    onNavigateToSavedItems: (String) -> Unit,
    bottomNavigationHeight: Dp = 0.dp,
    modifier: Modifier = Modifier,
    /** Extra buttons before the favourite heart (web: Copy link). */
    topBarActions: @Composable () -> Unit = {},
    /** Shows the requested Library view after its filter is saved. */
    onOpenLibrary: ((LibraryView) -> Unit)? = null,
    /** The pairing picker's empty state: opens Add books. Without it there is no button. */
    onAddBooks: (() -> Unit)? = null,
    /** Opens Edit details (WP6); without it there is no pencil button. */
    onNavigateToEditDetails: ((serverId: String, bookUuid: String) -> Unit)? = null,
    /** KOReader sync: the book page's sync row and Pull now. Without it there is no row. */
    kosyncAccounts: com.retro99.server.api.KosyncAccounts? = null,
    /** Hardcover: the book page's match row; without it there is no row. */
    hardcover: com.retro99.hardcover.HardcoverService? = null,
    viewModel: BookDetailViewModel = koinViewModel {
        parametersOf(serverId, bookUuid, onNavigateToReader, onNavigateToSeriesDetail,
            onBack, onNavigateToLinkPicker, onNavigateToBookDetail, onNavigateToPositions)
    },
) {
    val resolveSavedBook = koinInject<ResolveSavedBookUseCase>()
    val observeSavedItems = koinInject<ObserveBookSavedItemsUseCase>()
    val savedSummary by produceState<Pair<String, Triple<Int, Int, Int>>?>(null, serverId, bookUuid) {
        val identity = resolveSavedBook(serverId, bookUuid)
        observeSavedItems(setOf(identity.selfKey), setOf(bookUuid)).collect { items ->
            value = identity.selfKey to Triple(
                items.count { it.type.name == "Bookmark" },
                items.count { it.type.name == "Highlight" },
                items.count { it.hasNote },
            )
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onIntent(BookDetailIntent.OnReturnedToDetail)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val shelves = koinInject<ShelvesUseCase>().repository
    val observePreference = koinInject<ObserveUserPreferenceUseCase>()
    val savePreference = koinInject<SaveUserPreferenceUseCase>()
    val scope = rememberCoroutineScope()
    // The library reads its filter from the saved list settings, so a shelf or tag opens there.
    fun openLibrary(view: LibraryView, change: (BookListSettings) -> BookListSettings) {
        scope.launch {
            val settings = observePreference<BookListSettings>(PreferencesKey.BookListFilterSort).first()
                ?: BookListSettings(viewMode = null)
            savePreference(PreferencesKey.BookListFilterSort, change(settings))
            onOpenLibrary?.invoke(view) ?: onBack()
        }
    }
    val copyViewModel: BookCopyViewModel = koinViewModel(key = "copy:$serverId:$bookUuid") {
        parametersOf(onNavigateToBookDetail)
    }
    // A library book copies to Storyteller (R2b) and Audiobookshelf (R3); a server book into Parrot Cloud (R4) and, from Storyteller, Audiobookshelf (R3).
    val libraryCopyViewModel: BookLibraryCopyViewModel = koinViewModel(key = "library-copy:$serverId:$bookUuid") {
        parametersOf(onNavigateToBookDetail)
    }
    val positionsData = koinInject<PositionsDataSource>()
    val serverCopyState by copyViewModel.viewState.collectAsState()
    val libraryCopyState by libraryCopyViewModel.viewState.collectAsState()
    BaseScreen(modifier = modifier, viewModel = viewModel) { state, sent ->
        // A Parrot Cloud download on mobile data asks first, as a voice pack does (QA-BUG-0309).
        val onMobileData = rememberIsOnMobileData()
        var askedAbout by remember { mutableStateOf<BookDetailIntent?>(null) }
        val dispatch = IntentDispatcher<BookDetailIntent> { intent ->
            if (downloadAskingForMobileData(intent, state, onMobileData, MobileDataAnswers.Session) != null) askedAbout = intent else sent(intent)
        }
        askedAbout?.let { intent ->
            BookDownloadMobileDataDialog(
                onConfirm = {
                    askedAbout = null
                    (intent as? BookDetailIntent.OnDownloadClicked)?.let { MobileDataAnswers.Session.accept(it.bookType.mobileDataKind()) }
                    sent(intent)
                },
                onDecline = { askedAbout = null },
            )
        }
        val book = state.book
        val bookStorageEnabled = LocalCloudBookStorageEnabled.current
        LaunchedEffect(book, state.linkedCopies, state.parrotActive, bookStorageEnabled) {
            if (book != null) {
                // "Copy to Parrot Cloud" puts a book file into Parrot Cloud: not offered in sync-only mode.
                copyViewModel.onIntent(
                    BookCopyIntent.OnSourceChanged(book, state.linkedCopies, state.parrotActive && bookStorageEnabled),
                )
                libraryCopyViewModel.onIntent(BookCopyIntent.OnSourceChanged(book, state.linkedCopies, state.parrotActive))
            }
        }
        // The Reading positions screen's own rows, for the page's positions row; none while nothing is linked.
        // Keyed by the book, so another book's page starts with no row instead of this one's.
        val positions = key(serverId, bookUuid) { produceState<PositionsViewState?>(null, state.linkedCopies) {
            if (state.linkedCopies.isEmpty()) { value = null; return@produceState }
            // Only this book's copies: load() asks each copy's server again.
            positionsData.changes(state.linkedCopies.mapTo(mutableSetOf(bookUuid)) { it.uuid }).collect {
                value = try {
                    val metadata = positionsData.metadata(serverId, bookUuid)
                    PositionsViewState(deviceName = metadata.deviceName, serverNames = metadata.serverNames, lengths = metadata.lengths,
                        rows = positionsData.load(serverId, bookUuid).orEmpty(), isLoading = false)
                } catch (cancelled: CancellationException) { throw cancelled }
                // No row then; Reading positions in Manage still opens and says what went wrong.
                catch (_: Exception) { null }
            }
        }.value }
        val library = book is BookUiModel.LibraryBook
        val copyState = if (library) libraryCopyState else serverCopyState
        BookDetailContent(state, dispatch, onNavigateToServers, bottomNavigationHeight,
            savedSummary, onNavigateToSavedItems, topBarActions,
            onEditDetails = onNavigateToEditDetails?.let { open -> { open(serverId, bookUuid) } },
            sendEditsOffer = {
                SendEditsOffer(serverId, bookUuid)
                LinkedEditsOffer(serverId, bookUuid)
            },
            shelves = shelves,
            onAddBooks = onAddBooks,
            onOpenShelf = { id -> openLibrary(LibraryView.Shelves) { it.withShelf(id) } },
            onOpenTag = { tag -> openLibrary(LibraryView.All) { it.openingTag(tag) } },
            copy = copyState,
            copyDispatch = if (library) libraryCopyViewModel::onIntent else copyViewModel::onIntent,
            positions = positions,
            kosyncAccounts = kosyncAccounts,
            hardcover = hardcover,
        )
    }
}

internal enum class BookPageLayout { Web, TwoColumn, One }

/** The web page's cards column, cover and gutters leave a title about 300 dp from this pane width (QA-BUG-0830). */
internal val WEB_BOOK_PAGE_MIN_WIDTH = 1000.dp

/** Which layout the book page draws in a pane [paneWidth] wide: the web page only where it leaves the title room. */
internal fun bookPageLayoutFor(twoColumnPage: Boolean, widthClass: WindowWidthClass, webPointer: Boolean, paneWidth: Dp): BookPageLayout = when {
    !twoColumnPage || widthClass != WindowWidthClass.Expanded -> BookPageLayout.One
    webPointer && paneWidth >= WEB_BOOK_PAGE_MIN_WIDTH -> BookPageLayout.Web
    else -> BookPageLayout.TwoColumn
}

/** The web's book page on wide windows: cover and actions in a side column, about and details beside it. */
internal expect val twoColumnBookPage: Boolean

/** How Edit details picks a cover image on this platform (FileKit). */
internal expect val coverPickerType: io.github.vinceglb.filekit.dialogs.FileKitType

private val BOOK_PAGE_SIDE_WIDTH = 460.dp
private val BOOK_PAGE_ACTIONS_WIDTH = 560.dp
private val BOOK_PAGE_CARDS_WIDTH = 360.dp

@Composable
internal fun BookDetailContent(
    state: BookDetailViewState,
    dispatch: IntentDispatcher<BookDetailIntent>,
    onServers: () -> Unit,
    bottomNavigationHeight: Dp,
    savedSummary: Pair<String, Triple<Int, Int, Int>>?,
    onSavedItems: (String) -> Unit,
    topBarActions: @Composable () -> Unit = {},
    onEditDetails: (() -> Unit)? = null,
    /** EditAfter's "Send your edits" note, under the header (R5). */
    sendEditsOffer: @Composable () -> Unit = {},
    shelves: ShelvesRepository? = null,
    onAddBooks: (() -> Unit)? = null,
    onOpenShelf: (shelfId: String) -> Unit = {},
    onOpenTag: (tag: String) -> Unit = {},
    /** "Copy to…" (R4): its target, steps and progress, from [BookCopyViewModel]. */
    copy: BookCopyViewState = BookCopyViewState(),
    copyDispatch: (BookCopyIntent) -> Unit = {},
    /** Where each linked copy is (the Reading positions screen's rows); null hides the positions row. */
    positions: PositionsViewState? = null,
    /** KOReader sync: the sync row and Pull now; null hides the row. */
    kosyncAccounts: com.retro99.server.api.KosyncAccounts? = null,
    hardcover: com.retro99.hardcover.HardcoverService? = null,
) {
    val snackbar = remember { SnackbarHostState() }
    var more by remember(state.book?.uuid) { mutableStateOf(false) }
    var manage by remember(state.book?.uuid) { mutableStateOf(false) }
    var audiobook by remember(state.book?.uuid) { mutableStateOf(false) }
    val maker = rememberAudiobookMaker()
    val pairer = rememberNarrationPairer()
    var pairStep by remember(state.book?.uuid) { mutableStateOf<PairStep>(PairStep.None) }
    val narrated by remember(pairer, state.book?.uuid) {
        state.book?.let { b -> pairer?.narratedEditionOf(b.uuid) } ?: kotlinx.coroutines.flow.flowOf(null)
    }.collectAsState(null)
    val pairState by (pairer?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow<com.retro99.books.domain.pairing.PairState>(com.retro99.books.domain.pairing.PairState.Idle) }).collectAsState()
    // Keyed on the kind of state, not the state: progress ticks must not re-read the disk and the database.
    val interrupted by produceState<com.retro99.books.domain.pairing.PairRequest?>(null, pairer, state.book?.uuid, pairState::class) {
        value = state.book?.let { pairer?.interrupted(it.uuid) }
    }
    val fallbackError = stringResource(StringRes.book_detail_conflict_error)
    LaunchedEffect(state.conflictResolutionError) {
        state.conflictResolutionError?.let { error ->
            snackbar.showSnackbar(error.message ?: fallbackError)
            dispatch(BookDetailIntent.OnConflictResolutionErrorDismissed)
        }
    }
    val deleteError = state.deleteLocalBookError?.let { stringResource(it) }
    LaunchedEffect(state.deleteLocalBookError) {
        deleteError?.let { message ->
            snackbar.showSnackbar(message)
            dispatch(BookDetailIntent.OnDeleteLocalBookErrorShown)
        }
    }
    val newerVersion = stringResource(StringRes.dropbox_newer_title)
    LaunchedEffect(state.dropboxUpdating) {
        if (state.dropboxUpdating) snackbar.showSnackbar(newerVersion)
    }
    val narratedNotUploaded = stringResource(transferFailureReasonRes(false, "narrated_edition"))
    LaunchedEffect(state.bookFileTransferError) {
        state.bookFileTransferError?.let { error ->
            snackbar.showSnackbar(
                if (error == "narrated_edition") narratedNotUploaded else error,
            )
        }
    }
    val queuedNext = state.queueNotice?.let { notice ->
        when {
            notice.notOnDevice -> stringResource(StringRes.queue_notice_not_on_device, notice.title)
            notice.playNext -> stringResource(StringRes.queue_notice_next, notice.title)
            else -> stringResource(StringRes.queue_notice_added, notice.title)
        }
    }
    LaunchedEffect(state.queueNotice) {
        queuedNext?.let { message ->
            snackbar.showSnackbar(message)
            dispatch(BookDetailIntent.OnQueueNoticeShown)
        }
    }
    val noticeError = state.cloudContentNoticeError?.let { res -> stringResource(res) }
    LaunchedEffect(noticeError) { noticeError?.let { error -> snackbar.showSnackbar(error) } }
    val media = state.detailMedia()
    val detailScroll = rememberScrollState()
    // A PDF or comic says so wherever the detail screen names the book's ebook format.
    CompositionLocalProvider(LocalBookKind provides (state.book?.kind ?: BookKind.EPUB)) {
        Box(Modifier.fillMaxSize().background(Ember.colors.bg)) {
            if (!Ember.style.isEink) Box(Modifier.fillMaxWidth().height(330.dp)
                .background(Brush.verticalGradient(listOf(Ember.colors.bookHero, Ember.colors.bg))))
            Scaffold(
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                snackbarHost = {
                    if (Ember.style.isEink) {
                        snackbar.currentSnackbarData?.let { data -> Snackbar(data) }
                    } else EmberSnackbarHost(snackbar)
                },
            ) { padding ->
                // The top bar is drawn in the content, first, not as Scaffold's topBar slot: Scaffold composes
                // that slot after the content, so Tab reached Back and the favourite last (QA-BUG-0898).
                // The Scaffold's insets are applied once, here, to the bar and the body alike (QA-BUG-0898).
                // consumeWindowInsets: the scroll column's imePadding then adds only what the bars have not (the keyboard covers the navigation bar).
                Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    Row(Modifier.fillMaxWidth().siteColumn().padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        val backLabel = stringResource(StringRes.general_back)
                        EmberTooltip(backLabel) {
                            IconButton(onClick = { dispatch(BookDetailIntent.OnBackClicked) },
                                modifier = Modifier.size(if (Ember.dense) 40.dp else 48.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack,
                                    backLabel, tint = Ember.colors.ink)
                            }
                        }
                        if (state.book != null && state.error == null) Row(verticalAlignment = Alignment.CenterVertically) {
                            topBarActions()
                            val remove = state.libraryBookActions.directDeleteIntent()
                            val moreActions = moreActionsFor(state.book, media)
                            if (onEditDetails != null || remove != null || moreActions.any) Box {
                                val moreLabel = stringResource(StringRes.reader_overflow_more)
                                // The three-dot icon only; the spoken label stays (QA-BUG-2271).
                                if (LocalWindowWidthClass.current == WindowWidthClass.Compact) IconButton(onClick = { more = true }, modifier = Modifier.size(if (Ember.dense) 40.dp else 48.dp)) {
                                    Icon(Icons.Outlined.MoreHoriz, moreLabel, tint = Ember.colors.ink)
                                } else EmberButton(moreLabel, onClick = { more = true },
                                    style = EmberButtonStyle.Text, icon = Icons.Outlined.MoreHoriz,
                                    contentColor = Ember.colors.ink)
                                if (more) EmberAnchoredMenu(onDismiss = { more = false }, label = moreLabel) {
                                    if (moreActions.markFinished) EmberMenuItem(
                                        stringResource(if (state.isFinished) StringRes.books_bulk_mark_unread else StringRes.books_bulk_mark_finished),
                                        onClick = { more = false; dispatch(BookDetailIntent.OnMarkFinishedClicked(finished = !state.isFinished)) },
                                    )
                                    if (moreActions.playNext) EmberMenuItem(
                                        stringResource(StringRes.queue_play_next),
                                        onClick = { more = false; dispatch(BookDetailIntent.OnPlayNextClicked) },
                                    )
                                    if (moreActions.addToQueue) EmberMenuItem(
                                        stringResource(StringRes.queue_add),
                                        onClick = { more = false; dispatch(BookDetailIntent.OnAddToQueueClicked) },
                                    )
                                    if (onEditDetails != null) EmberMenuItem(
                                        stringResource(StringRes.edit_details_title),
                                        onClick = { more = false; onEditDetails() },
                                    )
                                    if (remove != null) {
                                        if (onEditDetails != null || moreActions.any) EmberMenuDivider()
                                        EmberMenuItem(
                                            // A cloud book's Remove only removes the cloud copy, so it says so.
                                            if (remove == BookDetailIntent.OnRemoveFromParrotClicked)
                                                stringResource(StringRes.library_remove_from_parrot_button) + "…"
                                            else stringResource(StringRes.book_detail_remove) + "…",
                                            onClick = { more = false; dispatch(remove) },
                                            destructive = true,
                                        )
                                    }
                                }
                            }
                            val favoriteLabel = stringResource(if (state.isFavorite)
                                StringRes.books_detail_remove_favorite
                                else StringRes.books_detail_add_favorite)
                            EmberTooltip(favoriteLabel) {
                                IconButton(onClick = { dispatch(BookDetailIntent.OnFavoriteClicked) },
                                    modifier = Modifier.size(if (Ember.dense) 40.dp else 48.dp)) {
                                    Icon(if (state.isFavorite) Icons.Filled.Favorite
                                        else Icons.Outlined.FavoriteBorder,
                                        favoriteLabel,
                                        tint = Ember.colors.accentText)
                                }
                            }
                        }
                    }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.isLoading -> if (Ember.style.isEink) {
                        Text(stringResource(StringRes.book_detail_loading),
                            modifier = Modifier.padding(20.dp),
                            color = Ember.colors.ink, style = Ember.type.meta)
                    } else LoadingScreen()
                    state.book != null -> {
                        val widthClass = LocalWindowWidthClass.current
                        val layout = bookPageLayoutFor(twoColumnBookPage, widthClass, LocalWebPointerLayout.current, maxWidth)
                        val twoColumns = layout != BookPageLayout.One
                        // Wide web with a mouse: a book page, not the phone's column (BookDetailWebPage).
                        val webPage = layout == BookPageLayout.Web
                        val onSeries: (String) -> Unit = { series -> dispatch(BookDetailIntent.OnSeriesClicked(series)) }
                        // Every layout puts this right under the header, so the "Send your edits" note stays there.
                        val reading: @Composable () -> Unit = {
                            sendEditsOffer()
                            (state.book?.let { pairStateFor(pairState, it.uuid) } as? com.retro99.books.domain.pairing.PairState.Working)?.let { w ->
                                PairProgressRow(w, onClick = {
                                    val id = w.otherId(state.book!!.uuid)
                                    pairStep = PairStep.Sheet((pairStep as? PairStep.Sheet)?.other?.takeIf { it.id == id } ?: com.retro99.books.domain.pairing.PairBook(id, ""))
                                })
                            }
                            interrupted?.takeIf { pairStep == PairStep.None }?.let { r ->
                                PairInterruptedRow(onClick = { pairStep = PairStep.Sheet(com.retro99.books.domain.pairing.PairBook(if (r.ebookId == state.book?.uuid) r.audioId else r.ebookId, "")) })
                            }
                            BookDetailReadingSection(state, dispatch) {
                                Column {
                                    state.dropboxNotice?.let {
                                        EmberMessageBox(
                                            message = stringResource(it.body), title = stringResource(it.title),
                                            isError = it == DropboxBookNotice.Protected || it == DropboxBookNotice.Damaged,
                                            modifier = Modifier.padding(bottom = 12.dp),
                                        )
                                    }
                                    state.dropboxAudio?.let { audio ->
                                        EmberMessageBox(
                                            message = audio.otherVoice?.let {
                                                pluralStringResource(Res.plurals.reader_tts_prepared_dropbox_card_other_voice, audio.chapters, it, audio.chapters)
                                            } ?: stringResource(StringRes.reader_tts_prepared_dropbox_book_notice),
                                            modifier = Modifier.padding(bottom = 12.dp),
                                        ) {
                                            EmberButton(
                                                stringResource(StringRes.reader_tts_prepared_dropbox_card_download),
                                                { dispatch(BookDetailIntent.OnDropboxAudioDownload) },
                                                enabled = !state.dropboxAudioDownloading,
                                            )
                                        }
                                    }
                                    BookDetailActions(state, media, dispatch)
                                }
                            }
                        }
                        val cards: @Composable () -> Unit = {
                            if (shelves != null) {
                                BookShelvesCard(state.book.uuid, state.book.title, shelves, state.parrotActive, onOpenShelf, onOpenTag)
                            }
                            val saved = savedSummary
                            val subtitle = saved?.let { (_, counts) ->
                                listOfNotNull(
                                    counts.first.takeIf { it > 0 }?.let {
                                        pluralStringResource(Res.plurals.book_detail_saved_bookmarks, it, it) },
                                    counts.second.takeIf { it > 0 }?.let {
                                        pluralStringResource(Res.plurals.book_detail_saved_highlights, it, it) },
                                    counts.third.takeIf { it > 0 }?.let {
                                        pluralStringResource(Res.plurals.book_detail_saved_notes, it, it) },
                                ).joinToString(" · ").ifEmpty { stringResource(StringRes.book_detail_saved_none) }
                            }
                            if (state.linkedCopies.isNotEmpty()) positions?.let {
                                BookDetailPositionsRow(it, onOpen = { dispatch(BookDetailIntent.OnReadingPositionsClicked) },
                                    onSameBookAs = { dispatch(BookDetailIntent.OnSameBookAsClicked) })
                            }
                            kosyncAccounts?.let { BookDetailKosyncRow(it, state.book.uuid, state.book.hasEbook, state.book.kind) }
                            hardcover?.let { service -> state.book?.let { BookDetailHardcoverRow(service, it, state.isFinished) } }
                            // While the saved items load: the title alone, not clickable until the key is known.
                            BookDetailSavedRow(subtitle, onClick = saved?.let { { onSavedItems(it.first) } })
                            BookLocationsCard(state, media, dispatch, onManage = { manage = true }, copy = copy, copyDispatch = copyDispatch)
                        }
                        val main: @Composable () -> Unit = {
                            BookDetailHeader(state.book, media, onSeries)
                            reading()
                            cards()
                        }
                        Column(
                            Modifier.fillMaxSize()
                                // The keyboard shrinks the page, so a focused field (Add tag) scrolls above it.
                                .imePadding()
                                .verticalScroll(detailScroll)
                                // Wide windows: one centred reading column, or the web's two; the whole width still scrolls.
                                .then(when {
                                    // The site column with the site header's own 24 dp, so the page lines up with it.
                                    webPage -> Modifier.siteColumn()
                                    twoColumns -> Modifier.centredMaxWidth(wideContentMaxWidth)
                                    widthClass != WindowWidthClass.Compact -> Modifier.centredMaxWidth(contentMaxWidth)
                                    else -> Modifier
                                })
                                .padding(start = if (webPage) 24.dp else 20.dp, end = if (webPage) 24.dp else 20.dp,
                                    // 16 dp under the app bar, not about 2 (QA-BUG-2271).
                                    top = if (widthClass == WindowWidthClass.Compact && !webPage) 16.dp else 0.dp,
                                    bottom = bottomNavigationHeight + 24.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            if (webPage) {
                                // The cover beside the title, progress and actions, about and details under
                                // them; shelves, saved items and copies in a side column from the top.
                                Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                                        BookDetailHeader(state.book, media, onSeries, large = true) {
                                            Column(Modifier.padding(top = 12.dp).widthIn(max = BOOK_PAGE_ACTIONS_WIDTH), verticalArrangement = Arrangement.spacedBy(20.dp)) { reading() }
                                        }
                                        BookDetailAbout(state.book.description)
                                        BookDetailFacts(state)
                                    }
                                    Column(Modifier.width(BOOK_PAGE_CARDS_WIDTH), verticalArrangement = Arrangement.spacedBy(20.dp)) { cards() }
                                }
                            } else if (twoColumns) {
                                Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                                    Column(Modifier.width(BOOK_PAGE_SIDE_WIDTH), verticalArrangement = Arrangement.spacedBy(20.dp)) { main() }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                                        BookDetailAbout(state.book.description)
                                        BookDetailFacts(state)
                                    }
                                }
                            } else {
                                // One column: what the book is before where it is kept (Book details check, P2).
                                BookDetailHeader(state.book, media, onSeries)
                                reading()
                                BookDetailAbout(state.book.description)
                                BookDetailFacts(state)
                                cards()
                            }
                        }
                    }
                    state.error != null -> BookDetailError(
                        onRetry = { dispatch(BookDetailIntent.OnRetryClicked) },
                        onServers = onServers,
                        modifier = Modifier,
                    )
                }
                }
                }
            }
            if (state.book != null) EmberScrollbar(detailScroll)
        }
        BookDetailDialogs(state, dispatch)
        if (manage && state.book != null) {
            BookManageSheet(state, media, dispatch, onDismiss = { manage = false },
                showCopyTo = copy.hasTargets, onCopyTo = { copyDispatch(BookCopyIntent.OnCopyToClicked) },
                pairRow = pairRow(state.book, pairer != null, narrated != null),
                onPair = { pairStep = PairStep.Picker },
                onOpenNarrated = { narrated?.let { dispatch(BookDetailIntent.OnOpenBookPageClicked(state.book.serverId, it.narratedBookId)) } },
                onUnpair = { pairStep = PairStep.Unpair },
                onMakeAudiobook = if (maker != null && media.any { it.type == com.retro99.books.domain.model.BookType.EBOOK && it.canOpen }) ({ audiobook = true }) else null)
        }
        val bookForAudiobook = state.book
        if (audiobook && maker != null && bookForAudiobook != null) BookAudiobookSheet(maker, bookForAudiobook, onDismiss = { audiobook = false })
        val pairBook = state.book
        if (pairer != null && pairBook != null) PairSheets(pairer, pairBook, pairStep, { pairStep = it },
            onOpenBook = { sid, id -> dispatch(BookDetailIntent.OnOpenBookPageClicked(sid, id)) },
            onAddBooks = onAddBooks)
        BookCopySheets(copy, onLinkCopy = { dispatch(BookDetailIntent.OnSameBookAsClicked) }, dispatch = copyDispatch)
    }
}
