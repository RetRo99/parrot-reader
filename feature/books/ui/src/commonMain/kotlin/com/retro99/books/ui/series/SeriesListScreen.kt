package com.retro99.books.ui.series

import com.retro99.base.ui.compose.siteLink
import com.retro99.base.ui.compose.PageAddress
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.columnStart
import com.retro99.base.ui.compose.contentMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.*
import com.retro99.translations.StringRes
import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.list.LibraryStateFilter
import com.retro99.books.ui.list.StateFilterChip
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.*
import com.retro99.books.ui.series.model.SeriesListUiModel
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SeriesListScreen(
    onNavigateToSeriesDetail: (SeriesListUiModel) -> Unit = {},
    modifier: Modifier = Modifier,
    onConnectServer: () -> Unit = {},
    onOpenLibrary: (() -> Unit)? = null,
    /** The Library's view chips, given the side padding that lines them up with the list: this list is a view of the Library. */
    libraryViews: (@Composable (horizontalPadding: Dp) -> Unit)? = null,
    viewModel: SeriesListViewModel = koinViewModel { parametersOf(onNavigateToSeriesDetail) },
) {
    BaseScreen(modifier = modifier, viewModel = viewModel) { state, dispatch ->
        LaunchedEffect(Unit) { dispatch(SeriesListIntent.OnScreenVisible) }
        // The Library's reading-state filter carries here too, shown as the chip with its clear (QA-BUG-0900).
        val stateFilter by LibraryStateFilter.shared.state.collectAsState()
        SeriesListScreenContent(
            state, dispatch, onConnectServer, onOpenLibrary = onOpenLibrary, libraryViews = libraryViews,
            stateFilter = stateFilter, onClearStateFilter = LibraryStateFilter.shared::clear,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesListScreenContent(
    viewState: SeriesListViewState,
    intentDispatcher: IntentDispatcher<SeriesListIntent>,
    onConnectServer: () -> Unit = {},
    modifier: Modifier = Modifier,
    /** Null where the shell cannot switch to the Library: the message still names the way. */
    onOpenLibrary: (() -> Unit)? = null,
    libraryViews: (@Composable (horizontalPadding: Dp) -> Unit)? = null,
    stateFilter: BookReadingState? = null,
    onClearStateFilter: () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    if (wideWebBrowse()) return WideSeriesList(viewState, intentDispatcher, onConnectServer, onOpenLibrary, query, { query = it }, modifier, libraryViews, stateFilter, onClearStateFilter)
    val eink = Ember.style.isEink
    val filtered = viewState.series.matchingState(stateFilter).filter { it.name.contains(query.trim(), true) }
    val wide = LocalWindowWidthClass.current != WindowWidthClass.Compact
    Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
        EmberTopBar(stringResource(StringRes.home_tab_series))
        if (libraryViews != null) Box(if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier) { libraryViews(20.dp) }
        if (stateFilter != null) Box(if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier) {
            StateFilterChip(stateFilter, onClearStateFilter, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        }
        SeriesSearch(stringResource(StringRes.series_search_placeholder), { query = it },
            Modifier.then(if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier)
                .padding(horizontal = 20.dp, vertical = 8.dp))
        PullToRefreshBox(
            isRefreshing = viewState.isRefreshing && !Ember.style.isEink,
            onRefresh = { intentDispatcher(SeriesListIntent.OnRefresh) },
            modifier = Modifier.fillMaxSize(),
            indicator = { if (!Ember.style.isEink && viewState.isRefreshing) Text(stringResource(StringRes.series_refreshing), Modifier.align(Alignment.TopCenter), color = Ember.colors.ink2) },
        ) {
            // Wide windows: side padding grows so the rows are at most 720 dp, on the page's column
            // (web's site column, centred elsewhere), and the whole width still scrolls.
            BoxWithConstraints {
                val lead = if (wide) columnStart(maxWidth, contentMaxWidth) else 0.dp
                val spare = if (wide) (maxWidth - contentMaxWidth).coerceAtLeast(0.dp) else 0.dp
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp + lead, end = 20.dp + spare - lead, top = 20.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (viewState.isRefreshing && eink) item { Text(stringResource(StringRes.series_refreshing), color = Ember.colors.ink2) }
                    if (viewState.error != null) item("load-error") {
                        EmberEmptyState(stringResource(StringRes.series_load_failed), stringResource(StringRes.series_load_failed_message),
                            actionLabel = stringResource(StringRes.series_try_again), onAction = { intentDispatcher(SeriesListIntent.OnRefresh) })
                    }
                    viewState.failedSources.forEach { source -> item("failure:${source.serverId}") {
                        SeriesSourceError(source.name) { intentDispatcher(SeriesListIntent.OnRefresh) }
                    } }
                    when {
                        viewState.isLoading -> item { Text(stringResource(StringRes.series_loading), style = Ember.type.meta, color = Ember.colors.ink2) }
                        filtered.isEmpty() -> item {
                            EmberEmptyState(
                                title = if (query.isNotBlank()) stringResource(StringRes.series_empty_no_match, query) else stringResource(StringRes.series_empty_none_title),
                                message = stringResource(if (query.isNotBlank()) StringRes.series_empty_no_match_message else StringRes.series_empty_none_message),
                                icon = Icons.Outlined.CollectionsBookmark,
                            )
                            if (query.isBlank()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (onOpenLibrary != null) EmptyStateButton(stringResource(StringRes.series_empty_open_library), onOpenLibrary, Modifier.fillMaxWidth())
                                // One filled button; the server link is quiet (QA-BUG-2262).
                                if (!viewState.hasConnectedServer) EmberButton(stringResource(StringRes.series_empty_connect_server), onConnectServer, style = EmberButtonStyle.Text, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp))
                            }
                        }
                    }
                    items(filtered, key = { it.uuid }) { series -> SeriesCard(series, intentDispatcher, oneLine = false) }
                }
            }
        }
    }
}

/** One series as a card link; [oneLine] ends the name and meta in "…" (wide web's grid). */
@Composable
private fun SeriesCard(series: SeriesListUiModel, intentDispatcher: IntentDispatcher<SeriesListIntent>, oneLine: Boolean) {
    val maxLines = if (oneLine) 1 else Int.MAX_VALUE
    val overflow = if (oneLine) TextOverflow.Ellipsis else TextOverflow.Clip
    EmberCard(
        modifier = Modifier.siteLink(PageAddress.series(series.uuid, series.name)),
        onClick = { intentDispatcher(SeriesListIntent.OnSeriesClicked(series)) },
        contentPadding = 12.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SeriesCover(series.coverUrl, series.name, series.uuid)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(series.name, style = Ember.type.meta.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink,
                    maxLines = maxLines, overflow = overflow)
                Text(buildList {
                    add(pluralStringResource(Res.plurals.series_card_books, series.bookCount, series.bookCount))
                    add(when {
                        series.finishedCount > 0 -> stringResource(StringRes.series_card_finished, series.finishedCount)
                        series.startedCount == 0 && series.progress == 0.0 -> stringResource(StringRes.series_card_not_started)
                        else -> stringResource(StringRes.series_card_in_progress)
                    })
                    series.author?.let { add(it) }
                }.joinToString(" · "), style = Ember.type.meta, color = Ember.colors.ink2, maxLines = maxLines, overflow = overflow)
                EmberProgress(series.progress.toFloat(), Ember.style.progressHeightSmall, Modifier.fillMaxWidth())
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Ember.colors.ink2)
        }
    }
}

/**
 * Wide web Browse, direction B (design/WEB_BROWSE_DESIGN.md): no top bar, a title row with the
 * count and a 360 search pill, today's cards in a 340-adaptive grid on the 1200 site column.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WideSeriesList(
    viewState: SeriesListViewState,
    intentDispatcher: IntentDispatcher<SeriesListIntent>,
    onConnectServer: () -> Unit,
    onOpenLibrary: (() -> Unit)?,
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier,
    libraryViews: (@Composable (horizontalPadding: Dp) -> Unit)? = null,
    stateFilter: BookReadingState? = null,
    onClearStateFilter: () -> Unit = {},
) {
    val eink = Ember.style.isEink
    val hasSeries = viewState.series.isNotEmpty()
    // With no series there is no field, so an earlier search cannot hide anything.
    val search = if (hasSeries) query.trim() else ""
    val filtered = viewState.series.matchingState(stateFilter).filter { it.name.contains(search, true) }
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val gridName = stringResource(StringRes.series_grid_description)
    PullToRefreshBox(
        isRefreshing = viewState.isRefreshing && !eink,
        onRefresh = { intentDispatcher(SeriesListIntent.OnRefresh) },
        modifier = modifier.fillMaxSize().background(Ember.colors.bg),
        indicator = { if (!eink && viewState.isRefreshing) Text(stringResource(StringRes.series_refreshing), Modifier.align(Alignment.TopCenter), color = Ember.colors.ink2) },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val gridState = rememberLazyGridState()
            LazyVerticalGrid(
                columns = GridCells.Adaptive(340.dp),
                state = gridState,
                modifier = Modifier.fillMaxSize().semantics { contentDescription = gridName },
                contentPadding = siteColumnPadding(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item("title", span = full) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(StringRes.home_tab_series), Modifier.alignByBaseline().semantics { heading() }, style = Ember.type.screenTitle, color = Ember.colors.ink)
                            if (hasSeries) {
                                val label = seriesCountLabel(viewState.series.size, filtered.size.takeIf { search.isNotEmpty() || stateFilter != null })
                                // The count shows at once. It is a live region only while searching and only once typing
                                // has paused 500 ms, so a screen reader never hears a count from before the current search.
                                var heard by remember(search) { mutableStateOf<String?>(null) }
                                LaunchedEffect(search, label) { delay(500); heard = label }
                                Text(label, Modifier.alignByBaseline().semantics {
                                    if (search.isNotEmpty() && heard == label) { liveRegion = LiveRegionMode.Polite; contentDescription = label }
                                }, style = Ember.type.meta.copy(fontSize = 13.sp), color = Ember.colors.ink2)
                            }
                        }
                        if (hasSeries) SeriesSearch(stringResource(StringRes.series_search_placeholder), onQuery, Modifier.width(360.dp), compact = true)
                    }
                }
                if (libraryViews != null) item("library-views", span = full) { libraryViews(0.dp) }
                // The Library's reading-state filter carries here: the list narrows and the chip with its clear shows (round 3).
                if (stateFilter != null) item("state-filter", span = full) { StateFilterChip(stateFilter, onClearStateFilter) }
                if (viewState.isRefreshing && eink) item(span = full) { Text(stringResource(StringRes.series_refreshing), color = Ember.colors.ink2) }
                if (viewState.error != null) item("load-error", span = full) {
                    EmberMessageBox(stringResource(StringRes.series_load_failed_message), title = stringResource(StringRes.series_load_failed), isError = true) {
                        EmberButton(stringResource(StringRes.series_try_again), { intentDispatcher(SeriesListIntent.OnRefresh) }, style = EmberButtonStyle.Outline)
                    }
                }
                viewState.failedSources.forEach { source -> item("failure:${source.serverId}", span = full) {
                    SeriesSourceError(source.name) { intentDispatcher(SeriesListIntent.OnRefresh) }
                } }
                when {
                    viewState.isLoading -> item(span = full) { Text(stringResource(StringRes.series_loading), style = Ember.type.meta, color = Ember.colors.ink2) }
                    // A load error with nothing to show: the error box alone.
                    filtered.isEmpty() && !(viewState.error != null && !hasSeries) -> item("empty", span = full) {
                        Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            EmberEmptyState(
                                title = if (search.isNotEmpty()) stringResource(StringRes.series_empty_no_match, search) else stringResource(StringRes.series_empty_none_title),
                                message = stringResource(if (search.isNotEmpty()) StringRes.series_empty_no_match_message else StringRes.series_empty_none_message),
                                modifier = Modifier.widthIn(max = 520.dp),
                                icon = Icons.Outlined.CollectionsBookmark,
                            )
                            // EmberEmptyState ends in 40 of padding; the spec's gap to the button is 16.
                            if (search.isEmpty()) Row(Modifier.offset(y = (-24).dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (onOpenLibrary != null) EmptyStateButton(stringResource(StringRes.series_empty_open_library), onOpenLibrary)
                                if (!viewState.hasConnectedServer) EmptyStateButton(stringResource(StringRes.series_empty_connect_server), onConnectServer)
                            }
                        }
                    }
                }
                gridItems(filtered, key = { it.uuid }) { series -> SeriesCard(series, intentDispatcher, oneLine = true) }
            }
            EmberScrollbar(gridState)
        }
    }
}

/** The empty state's soft button: Connect a server, Open Library. */
@Composable
private fun EmptyStateButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    EmberButton(label, onClick, modifier, style = EmberButtonStyle.Soft, compact = true)
}
