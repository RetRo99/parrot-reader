package com.retro99.saved.ui.library

import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.saved.ui.SavedTagBar
import com.retro99.saved.ui.SavedTagEditing
import com.retro99.saved.ui.SavedTagFilterSheet
import com.retro99.saved.ui.SavedTagsButton
import com.retro99.saved.ui.savedTagSuggestions
import com.retro99.saved.domain.model.SavedSyncState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.EmberSearchField
import com.retro99.base.ui.compose.EmberSnackbarHost
import com.retro99.base.ui.compose.EmberTopBar
import androidx.compose.material3.Scaffold
import com.retro99.base.ui.compose.StatusLine
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusText
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.StatusButton
import androidx.compose.material.icons.outlined.Info
import resources.translations.sources_title
import resources.translations.saved_export
import resources.translations.saved_export_failed
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.columnStart
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberCover
import com.retro99.books.domain.model.BookType
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import resources.translations.saved_bar_word_removed
import com.retro99.saved.ui.SavedBookList
import com.retro99.saved.ui.HighlightExportSheet
import com.retro99.saved.ui.SavedItemDetailSheet
import com.retro99.saved.ui.SavedItemRow
import com.retro99.saved.ui.SavedNoteEditorSheet
import com.retro99.base.ui.compose.EmberUndoBar
import com.retro99.saved.ui.QuoteCardSheet
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.saved_bar_bookmark_removed
import resources.translations.saved_bar_highlight_removed
import resources.translations.saved_bar_undo
import resources.translations.saved_download_body
import resources.translations.saved_download_cancel
import resources.translations.saved_download_confirm
import resources.translations.saved_download_title
import resources.translations.saved_book_unavailable
import resources.translations.saved_named_book_unavailable
import resources.translations.saved_search
import resources.translations.saved_a9_search
import resources.translations.home_tab_saved

@Composable
fun NotesHighlightsScreen(
    bookKey: String?,
    onBack: () -> Unit,
    onOpenReader: (String, String, BookType) -> Unit,
    onOpenBookDetail: (String, String) -> Unit,
    onSignIn: () -> Unit,
    onOpenSources: () -> Unit,
    modifier: Modifier = Modifier,
    /** False at a tab's root. A book opened inside the list still gets the arrow: Back leaves that book. */
    showBack: Boolean = true,
    viewModel: NotesHighlightsViewModel = koinViewModel {
        parametersOf(bookKey, onBack, onOpenReader, onOpenBookDetail)
    },
) {
    BaseScreen(viewModel, modifier) { state, dispatch ->
        NotesHighlightsContent(state, dispatch, bookKey, showBack, onSignIn, onOpenSources)
    }
}

@Composable
internal fun NotesHighlightsContent(
    state: NotesHighlightsViewState,
    dispatch: IntentDispatcher<NotesHighlightsIntent>,
    bookKey: String?,
    showBack: Boolean,
    onSignIn: () -> Unit,
    onOpenSources: () -> Unit,
) {
        val clipboard = LocalClipboardManager.current
        var quoteCard by remember { mutableStateOf<SavedItem?>(null) }
        var tagSheet by remember { mutableStateOf(false) }
        val tagsButton: (@Composable () -> Unit)? = if (state.tagCounts.isEmpty() && state.tag == null) null else {
            { SavedTagsButton(state.tag, onClick = { tagSheet = true }) }
        }
        val tagBar: @Composable () -> Unit = {
            state.tag?.let { tag -> SavedTagBar(tag, state.taggedCount, onClear = { dispatch(NotesHighlightsIntent.SetTag(null)) }) }
        }
        val tagEditing = { item: SavedItem ->
            SavedTagEditing(
                suggestions = state.items.savedTagSuggestions(),
                synced = state.syncState != SavedSyncState.SignedOut && state.syncState != SavedSyncState.Unknown,
                onAdd = { tag -> dispatch(NotesHighlightsIntent.AddTag(item.id, tag)) },
                onRemove = { tag -> dispatch(NotesHighlightsIntent.RemoveTag(item.id, tag)) },
            )
        }
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = state.bookKey != null && bookKey == null,
            onBackCompleted = { dispatch(NotesHighlightsIntent.Back) },
        )
        LaunchedEffect(state.copyText) {
            state.copyText?.let {
                clipboard.setText(AnnotatedString(it))
                dispatch(NotesHighlightsIntent.CopyHandled)
            }
        }
        LaunchedEffect(state.removed) {
            if (state.removed != null) {
                delay(6_000)
                dispatch(NotesHighlightsIntent.DismissRemoved)
            }
        }
        // A book that is not on this phone says so in a snackbar: the list never moves.
        val snackbarHost = remember { SnackbarHostState() }
        val unavailableItem = state.items.firstOrNull { it.id == state.unavailableItemId }
        val unavailableMessage = unavailableItem?.let { item ->
            val title = state.books[item.book.key]?.title?.takeIf { it.isNotBlank() } ?: item.book.title?.takeIf { it.isNotBlank() }
            if (title == null) stringResource(StringRes.saved_book_unavailable) else stringResource(StringRes.saved_named_book_unavailable, title)
        }
        val unavailableAction = stringResource(StringRes.sources_title)
        LaunchedEffect(state.unavailableItemId, unavailableMessage) {
            if (unavailableMessage != null) {
                val result = snackbarHost.showSnackbar(unavailableMessage, unavailableAction)
                if (result == SnackbarResult.ActionPerformed) onOpenSources()
                dispatch(NotesHighlightsIntent.DismissUnavailable)
            }
        }
        Scaffold(
            containerColor = Ember.colors.bg,
            snackbarHost = { EmberSnackbarHost(snackbarHost) },
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            bottomBar = {
                if (state.removed != null) EmberUndoBar(
                    message = stringResource(when (state.removed.type) {
                        SavedItemType.Bookmark -> StringRes.saved_bar_bookmark_removed
                        SavedItemType.Word -> StringRes.saved_bar_word_removed
                        SavedItemType.Highlight -> StringRes.saved_bar_highlight_removed
                    }),
                    undoLabel = stringResource(StringRes.saved_bar_undo),
                    onUndo = { dispatch(NotesHighlightsIntent.UndoDelete) },
                )
            },
        ) { padding ->
            // The top bar is drawn in the content, first, not as Scaffold's topBar slot: Scaffold composes that slot after the content, so Tab reached the body before Back (QA-BUG-1066).
            // Scaffold's content padding no longer holds the bar's height; the body takes the other insets as before.
            Column(Modifier.fillMaxSize()) {
                    // The web's wide workspace: the title is a page title like Series' and Settings' (22 below the header), QA-BUG-0115.
                    val wideColumn = savedOnWideColumn(wideNotesLayout != null, LocalWindowWidthClass.current)
                    val pageTitle = wideColumn && state.bookKey == null
                    val titleInsets = savedTitleInsets(pageTitle)
                    Column {
                        EmberTopBar(
                            title = if (state.bookKey == null) stringResource(StringRes.home_tab_saved) else state.bookTitle.orEmpty(),
                            onBack = if (showBack || state.bookKey != null) ({ dispatch(NotesHighlightsIntent.Back) }) else null,
                            modifier = Modifier.padding(top = titleInsets.top),
                            titleStyle = if (pageTitle) Ember.type.screenTitle else Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 30.sp),
                            titleMaxLines = 2,
                            horizontalPadding = titleInsets.horizontal,
                        ) {
                            if (state.bookKey == null && state.items.isNotEmpty() && !pageTitle) {
                                EmberButton(stringResource(StringRes.saved_export), { dispatch(NotesHighlightsIntent.OpenExport) }, style = EmberButtonStyle.Text)
                            }
                        }
                        SavedSyncStatusLine(state.syncState, onSignIn = onSignIn,
                            onRetry = { dispatch(NotesHighlightsIntent.RetrySync) }, wide = wideColumn)
                        if (state.exportFailed) StatusLine(
                            StatusLineSpec(kind = StatusKind.Problem, icon = Icons.Outlined.Info,
                                headline = StatusText(StringRes.saved_export_failed),
                                fix = StatusButton(StatusText(StringRes.saved_export), Unit)),
                            onAction = { dispatch(NotesHighlightsIntent.OpenExport) },
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
            Box(Modifier.weight(1f).fillMaxWidth()) {
            val wideLayout = wideNotesLayout?.takeIf { LocalWindowWidthClass.current == WindowWidthClass.Expanded }
            if (wideLayout != null) {
                wideLayout(state, dispatch, onSignIn, bookKey == null, Modifier.fillMaxSize().padding(padding))
                return@Box
            }
            val wide = LocalWindowWidthClass.current != WindowWidthClass.Compact
            // Wide: content centred at the reading-column width; the top bar stays full width.
            val row = if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier
            val searchLabel = stringResource(StringRes.saved_a9_search)
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmberSearchField(
                    value = state.query,
                    onValueChange = { dispatch(NotesHighlightsIntent.Search(it)) },
                    placeholder = stringResource(StringRes.saved_search),
                    label = searchLabel,
                    modifier = row.noSessionReplay().fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (state.bookKey != null) {
                    SavedBookList(
                        items = state.bookItems,
                        length = state.bookItems.firstOrNull()?.let { state.lengths[it.book.uuid] },
                        entries = state.positionEntries[state.bookKey],
                        query = state.query,
                        filter = state.filter,
                        onFilter = { dispatch(NotesHighlightsIntent.SetFilter(it)) },
                        isEditing = state.isEditing,
                        syncState = state.syncState,
                        onOpen = { dispatch(NotesHighlightsIntent.OpenItem(it)) },
                        onDetails = { dispatch(NotesHighlightsIntent.ShowDetail(it.id)) },
                        onDelete = { dispatch(NotesHighlightsIntent.Delete(it)) },
                        onToggleEdit = { dispatch(NotesHighlightsIntent.ToggleEditing) },
                        onExport = { dispatch(NotesHighlightsIntent.OpenExport) },
                        onSignIn = onSignIn,
                        modifier = Modifier.weight(1f),
                        rowMaxWidth = if (wide) contentMaxWidth else Dp.Unspecified,
                        tag = state.tag,
                        filterLeading = tagsButton,
                        belowFilter = tagBar,
                    )
                } else {
                    SavedRootControls(state.exportBooks, state.filter, { dispatch(NotesHighlightsIntent.SetFilter(it)) },
                        tagsButton, tagBar, row)
                    if (state.isLoading || state.latest.isEmpty()) {
                        SavedCollectionNotice(state.isLoading, state.items.isEmpty(),
                            onSignIn.takeUnless { state.syncState == SavedSyncState.SignedOut },
                            { dispatch(NotesHighlightsIntent.ClearFilters) }, Modifier.weight(1f).then(row))
                    } else {
                        BoxWithConstraints(Modifier.weight(1f)) {
                        // On the page's column: web's site column, centred elsewhere.
                        val lead = if (wide) columnStart(maxWidth, contentMaxWidth) else 0.dp
                        val trail = if (wide) (maxWidth - contentMaxWidth).coerceAtLeast(0.dp) - lead else 0.dp
                        val notesListState = rememberLazyListState()
                        LazyColumn(Modifier.fillMaxSize(), state = notesListState, contentPadding = PaddingValues(start = lead, end = trail, bottom = 20.dp)) {
                            state.latest.groupBy { it.book.key }.forEach { (key, savedItems) ->
                                item(key = "book-$key") {
                                    val info = state.books[key]
                                    Row(Modifier.fillMaxWidth().clickable {
                                        dispatch(NotesHighlightsIntent.OpenBook(key))
                                    }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                        EmberCover(info?.coverUrl, key, null, Modifier.size(32.dp, 48.dp),
                                            fallbackLabel = info?.title ?: savedItems.first().book.title)
                                        Text(info?.title ?: savedItems.first().book.title.orEmpty(), color = Ember.colors.ink,
                                            style = Ember.type.bookTitle, maxLines = 2,
                                            modifier = Modifier.padding(horizontal = 12.dp).weight(1f).semantics { heading() })
                                        EmberChevron()
                                    }
                                }
                                items(savedItems, key = { it.id }) { item ->
                                    SavedItemRow(item, false,
                                        length = state.lengths[item.book.uuid],
                                        entries = state.positionEntries[item.book.key],
                                        onClick = { dispatch(NotesHighlightsIntent.OpenItem(item)) },
                                        onLongClick = { dispatch(NotesHighlightsIntent.ShowDetail(item.id)) },
                                        onDelete = { dispatch(NotesHighlightsIntent.Delete(item)) },
                                        modifier = Modifier.padding(horizontal = 20.dp))
                                }
                            }
                        }
                        EmberScrollbar(notesListState)
                        }
                    }

                }
            }
            }
            }
        }
        state.detail?.let { item ->
            SavedItemDetailSheet(
                item = item,
                length = state.lengths[item.book.uuid],
                entries = state.positionEntries[item.book.key],
                onDismiss = { dispatch(NotesHighlightsIntent.CloseDetail) },
                onColor = { dispatch(NotesHighlightsIntent.SetColor(item.id, it)) },
                onEditNote = { dispatch(NotesHighlightsIntent.EditNote(item.id)) },
                onCopy = { dispatch(NotesHighlightsIntent.CopyItem(item)) },
                onShare = { dispatch(NotesHighlightsIntent.ShareItem(item)) },
                onRemove = { dispatch(NotesHighlightsIntent.Delete(item)) },
                onShareImage = {
                    quoteCard = item
                    dispatch(NotesHighlightsIntent.CloseDetail)
                },
                tags = tagEditing(item),
            )
        }
        quoteCard?.let { item ->
            val info = state.books[item.book.key]
            QuoteCardSheet(
                quote = item.text.orEmpty(),
                title = info?.title ?: item.book.title.orEmpty(),
                author = item.book.author,
                coverUrl = info?.coverUrl,
                coverKey = item.book.key,
                onDismiss = { quoteCard = null },
            )
        }
        state.noteEditor?.let { item ->
            SavedNoteEditorSheet(
                item = item,
                onSave = { dispatch(NotesHighlightsIntent.SaveNote(item.id, it)) },
                onDismiss = { dispatch(NotesHighlightsIntent.CloseNote) },
                tags = tagEditing(item),
            )
        }
        state.downloadPrompt?.let { prompt ->
            EmberDialog(
                onDismissRequest = { dispatch(NotesHighlightsIntent.DismissDownload) },
                title = stringResource(StringRes.saved_download_title),
                body = AnnotatedString(stringResource(StringRes.saved_download_body, prompt.title)),
                actions = listOf(
                    EmberDialogAction(stringResource(StringRes.saved_download_cancel), onClick = { dispatch(NotesHighlightsIntent.DismissDownload) }),
                    EmberDialogAction(stringResource(StringRes.saved_download_confirm), EmberDialogActionStyle.Main, onClick = { dispatch(NotesHighlightsIntent.ConfirmDownload) }),
                ),
            )
        }
        if (tagSheet) SavedTagFilterSheet(
            counts = state.tagCounts,
            selected = state.tag,
            onSelect = { dispatch(NotesHighlightsIntent.SetTag(it)) },
            onDismiss = { tagSheet = false },
        )
        if (state.isExportVisible) HighlightExportSheet(
            thisBook = state.exportBook,
            allBooks = state.exportBooks,
            onExport = { file, save -> dispatch(NotesHighlightsIntent.Export(file, save)) },
            onDismiss = { dispatch(NotesHighlightsIntent.CloseExport) },
        )
}

/** Where the Saved title sits: [top] above it, [horizontal] either side. */
internal data class SavedTitleInsets(val top: Dp, val horizontal: Dp)

/** The web's wide page title is placed like Series' and Settings' (QA-BUG-0115): 24 in from the site column (SiteFrame PAGE_PADDING), centred at y 110; every other Saved screen keeps the plain top bar. */
/** The wide web workspace is showing: the sync card sits on the site column in All saved and in one book alike (QA-BUG-3270). */
internal fun savedOnWideColumn(hasWideLayout: Boolean, widthClass: WindowWidthClass): Boolean =
    hasWideLayout && widthClass == WindowWidthClass.Expanded

internal fun savedTitleInsets(pageTitle: Boolean): SavedTitleInsets =
    if (pageTitle) SavedTitleInsets(top = 17.dp, horizontal = 24.dp) else SavedTitleInsets(top = 0.dp, horizontal = 20.dp)
