package com.retro99.books.ui.series.detail

import com.retro99.base.ui.compose.siteLink
import com.retro99.base.ui.compose.PageAddress
import com.retro99.base.progressPercentOf
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.formatSeriesNumber
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.*
import com.retro99.books.ui.model.BookUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_continue_listening
import resources.translations.book_detail_continue_reading
import resources.translations.continue_reading_resume
import resources.translations.series_card_books
import resources.translations.*
import com.retro99.books.ui.series.SeriesCover
import com.retro99.books.ui.series.SeriesSearch
import com.retro99.books.ui.series.SeriesSourceError
import com.retro99.books.ui.series.siteColumnPadding
import com.retro99.books.ui.series.wideWebBrowse
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SeriesDetailScreen(
    seriesUuid: String,
    seriesName: String,
    onNavigateToBookDetail: (BookUiModel) -> Unit,
    onContinue: (BookUiModel) -> Unit,
    onBack: () -> Unit,
    onOpenSeriesList: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SeriesDetailViewModel = koinViewModel { parametersOf(seriesUuid, seriesName, onNavigateToBookDetail, onBack) },
) {
    BaseScreen(modifier = modifier, viewModel = viewModel) { state, dispatch ->
        SeriesDetailScreenContent(state, IntentDispatcher { intent ->
            when (intent) {
                SeriesDetailIntent.OnOpenSeriesList -> onOpenSeriesList()
                is SeriesDetailIntent.OnContinueClicked -> onContinue(intent.book)
                else -> dispatch(intent)
            }
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesDetailScreenContent(viewState: SeriesDetailViewState, intentDispatcher: IntentDispatcher<SeriesDetailIntent>, modifier: Modifier = Modifier) {
    if (wideWebBrowse()) return WideSeriesDetail(viewState, intentDispatcher, modifier)
    var query by rememberSaveable { mutableStateOf("") }
    var searchVisible by rememberSaveable { mutableStateOf(viewState.isSearchVisible) }
    val eink = Ember.style.isEink
    val rows = viewState.rows.filter { row -> row.book.title.contains(query, true) || row.book.authors.any { it.contains(query, true) } }
    Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
        EmberTopBar(viewState.seriesName, onBack = { intentDispatcher(SeriesDetailIntent.OnBackClicked) }, actions = {
            TooltipIconButton(stringResource(StringRes.series_detail_search_books), Icons.Default.Search, {
                searchVisible = !searchVisible
                intentDispatcher(SeriesDetailIntent.OnSearchToggled)
            })
        })
        if (searchVisible) SeriesSearch(stringResource(StringRes.series_detail_search_placeholder), { query = it }, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        else LaunchedEffect(Unit) { query = "" }
        if (!viewState.notFound) Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(summary(viewState), style = Ember.type.meta, color = Ember.colors.ink2)
            EmberProgress(viewState.progress.toFloat(), Ember.style.progressHeightSmall, Modifier.fillMaxWidth())
            SeriesContinueAction(viewState, intentDispatcher)
        }
        PullToRefreshBox(
            isRefreshing = viewState.isRefreshing && !Ember.style.isEink,
            onRefresh = { intentDispatcher(SeriesDetailIntent.OnRefresh) },
            modifier = Modifier.fillMaxSize(),
            indicator = { if (!Ember.style.isEink && viewState.isRefreshing) Text(stringResource(StringRes.series_refreshing), Modifier.align(Alignment.TopCenter), color = Ember.colors.ink2) },
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (viewState.isRefreshing && eink) item { Text(stringResource(StringRes.series_refreshing), color = Ember.colors.ink2) }
                if (viewState.error != null) item("load-error") {
                    EmberEmptyState(stringResource(StringRes.series_detail_load_failed), stringResource(StringRes.series_detail_load_failed_message),
                        actionLabel = stringResource(StringRes.series_try_again), onAction = { intentDispatcher(SeriesDetailIntent.OnRefresh) })
                }
                viewState.failedSources.forEach { source -> item("failure:${source.serverId}") { SeriesSourceError(source.name) { intentDispatcher(SeriesDetailIntent.OnRefresh) } } }
                when {
                    viewState.isLoading -> item { Text(stringResource(StringRes.series_detail_loading), style = Ember.type.meta, color = Ember.colors.ink2) }
                    viewState.notFound -> item("not-found") { NotFound(intentDispatcher) }
                    rows.isEmpty() -> item { EmberEmptyState(emptyTitle(query),
                        stringResource(StringRes.series_detail_empty_message), actionLabel = stringResource(StringRes.series_try_again), onAction = { intentDispatcher(SeriesDetailIntent.OnRefresh) }) }
                    else -> {
                        val numbered = rows.filter { it.position != null }
                        val unnumbered = rows.filter { it.position == null }.sortedBy { it.book.title.lowercase() }
                        if (numbered.isNotEmpty()) item("numbered") { SeriesRows(numbered, intentDispatcher) }
                        if (unnumbered.isNotEmpty()) {
                            item("also-label") { EmberSectionLabel(stringResource(StringRes.series_detail_also)) }
                            item("unnumbered") { SeriesRows(unnumbered, intentDispatcher) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun format(book: BookUiModel): String = stringResource(when {
    book.hasReadaloud -> StringRes.series_detail_format_readalong
    book.hasEbook -> StringRes.series_detail_format_ebook
    book.hasAudiobook -> StringRes.series_detail_format_audiobook
    else -> StringRes.series_detail_format_unavailable
})

@Composable
private fun summary(state: SeriesDetailViewState): String {
    val count = state.rows.size
    return if (count <= 1 || state.finishedCount == 0 && state.inProgressCount == 0) {
        pluralStringResource(Res.plurals.series_card_books, count, count)
    } else {
        pluralStringResource(Res.plurals.series_detail_summary, count, count, state.finishedCount, state.inProgressCount)
    }
}

@Composable
private fun SeriesContinueAction(
    state: SeriesDetailViewState,
    dispatch: IntentDispatcher<SeriesDetailIntent>,
    modifier: Modifier = Modifier,
) {
    val book = state.rows.firstOrNull { row ->
        row.state == BookReadingState.Started && (row.book.hasEbook || row.book.hasReadaloud || row.book.hasAudiobook)
    }?.book ?: return
    EmberButton(
        text = stringResource(
            when {
                book.hasAudiobook && (book.hasEbook || book.hasReadaloud) -> StringRes.continue_reading_resume
                book.hasAudiobook -> StringRes.book_detail_continue_listening
                else -> StringRes.book_detail_continue_reading
            },
        ),
        onClick = { dispatch(SeriesDetailIntent.OnContinueClicked(book)) },
        modifier = modifier,
    )
}

/** An old or mistyped series address: says so, with the way back to Series. */
@Composable
private fun NotFound(dispatch: IntentDispatcher<SeriesDetailIntent>, modifier: Modifier = Modifier) {
    EmberEmptyState(stringResource(StringRes.series_not_found), stringResource(StringRes.series_not_found_message), modifier,
        actionLabel = stringResource(StringRes.series_detail_back_description), onAction = { dispatch(SeriesDetailIntent.OnOpenSeriesList) })
}

@Composable
private fun emptyTitle(query: String): String =
    if (query.isBlank()) stringResource(StringRes.series_detail_empty) else stringResource(StringRes.series_detail_no_match, query)

@Composable
private fun SeriesRows(rows: List<SeriesDetailRow>, dispatch: IntentDispatcher<SeriesDetailIntent>) {
    EmberCard(contentPadding = 0.dp) {
        rows.forEachIndexed { index, row ->
            SeriesBookRow(row, dispatch, Modifier.fillMaxWidth().heightIn(min = 76.dp), oneLine = false)
            if (index < rows.lastIndex) HorizontalDivider(color = Ember.colors.line)
        }
    }
}

/** Wide web: one book as its own card, today's row content, title and meta on one line each. */
@Composable
private fun SeriesBookCard(row: SeriesDetailRow, dispatch: IntentDispatcher<SeriesDetailIntent>) {
    EmberCard(Modifier.emberFocusRing(RoundedCornerShape(20.dp)), contentPadding = 0.dp) {
        SeriesBookRow(row, dispatch, Modifier.fillMaxWidth().heightIn(min = 84.dp), oneLine = true)
    }
}

@Composable
private fun SeriesBookRow(row: SeriesDetailRow, dispatch: IntentDispatcher<SeriesDetailIntent>, modifier: Modifier, oneLine: Boolean) {
    val maxLines = if (oneLine) 1 else Int.MAX_VALUE
    val overflow = if (oneLine) TextOverflow.Ellipsis else TextOverflow.Clip
    val percent = progressPercentOf(row.progress)
    val status = when {
        row.state == BookReadingState.Finished -> stringResource(StringRes.series_detail_finished)
        row.state == BookReadingState.NotStarted -> stringResource(StringRes.series_detail_not_started)
        row.progress == null || row.progress <= 0.0 -> stringResource(StringRes.series_detail_started)
        else -> stringResource(StringRes.series_detail_percent_spoken, percent)
    }
    val format = format(row.book)
    val description = listOfNotNull(row.position?.let { stringResource(StringRes.series_detail_book_number, formatSeriesNumber(it)) }, row.book.title, format, status).joinToString(", ")
    Row(modifier
        .siteLink(PageAddress.book(row.book.serverId, row.book.uuid))
        .clickable(role = Role.Button) { dispatch(SeriesDetailIntent.OnBookClicked(row.book)) }
        .semantics(mergeDescendants = true) { contentDescription = description }
        .padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        row.position?.let { Text(formatSeriesNumber(it), Modifier.width(28.dp), style = Ember.type.screenTitle.copy(fontSize = 17.sp), color = Ember.colors.ink2) }
        SeriesCover(row.book.coverUrl, row.book.title, row.key, if (oneLine) Modifier else Modifier.size(56.dp, 76.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(row.book.title, style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink,
                maxLines = maxLines, overflow = overflow)
            Text((row.book.authors + format).joinToString(" · "), style = Ember.type.meta, color = Ember.colors.ink2,
                maxLines = maxLines, overflow = overflow)
            if (row.state == BookReadingState.Started && row.progress != null && row.progress > 0.0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmberProgress(row.progress.toFloat(), Ember.style.progressHeightSmall, Modifier.weight(1f))
                    Text(stringResource(StringRes.series_detail_percent, percent), style = Ember.type.meta.copy(fontWeight = FontWeight.Bold), color = Ember.colors.ink)
                }
            } else Text(status, style = Ember.type.meta.copy(fontWeight = FontWeight.Bold), color = if (row.state == BookReadingState.Finished) Ember.colors.success else Ember.colors.ink2)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Ember.colors.ink2)
    }
}

/**
 * Wide web series page, direction B (design/WEB_BROWSE_DESIGN.md "Series page"): "‹ Browse" back,
 * a title row with the always-open search and a 360 bar, the books as cards in Browse's grid.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WideSeriesDetail(viewState: SeriesDetailViewState, intentDispatcher: IntentDispatcher<SeriesDetailIntent>, modifier: Modifier) {
    var query by rememberSaveable { mutableStateOf("") }
    val eink = Ember.style.isEink
    val rows = viewState.rows.filter { row -> row.book.title.contains(query, true) || row.book.authors.any { it.contains(query, true) } }
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    PullToRefreshBox(
        isRefreshing = viewState.isRefreshing && !eink,
        onRefresh = { intentDispatcher(SeriesDetailIntent.OnRefresh) },
        modifier = modifier.fillMaxSize().background(Ember.colors.bg),
        indicator = { if (!eink && viewState.isRefreshing) Text(stringResource(StringRes.series_refreshing), Modifier.align(Alignment.TopCenter), color = Ember.colors.ink2) },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val gridState = rememberLazyGridState()
            LazyVerticalGrid(
                columns = GridCells.Adaptive(340.dp),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = siteColumnPadding(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item("back", span = full) {
                    Box {
                        // Offset by the button's own 12 padding so the "‹" lines up with the column's edge.
                        val backName = stringResource(StringRes.series_detail_back_description)
                        EmberButton(
                            text = stringResource(StringRes.series_detail_back),
                            onClick = { intentDispatcher(SeriesDetailIntent.OnBackClicked) },
                            style = EmberButtonStyle.Text,
                            modifier = Modifier.offset(x = (-12).dp).clearAndSetSemantics {
                                contentDescription = backName; role = Role.Button
                                onClick { intentDispatcher(SeriesDetailIntent.OnBackClicked); true }
                            },
                        )
                    }
                }
                if (!viewState.notFound) item("title", span = full) {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(viewState.seriesName, Modifier.semantics { heading() }, style = Ember.type.screenTitle, color = Ember.colors.ink,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(8.dp))
                            Text(summary(viewState), style = Ember.type.meta, color = Ember.colors.ink2)
                            Spacer(Modifier.height(10.dp))
                            EmberProgress(viewState.progress.toFloat(), Ember.style.progressHeightSmall, Modifier.width(360.dp))
                            SeriesContinueAction(viewState, intentDispatcher, Modifier.padding(top = 12.dp))
                        }
                        SeriesSearch(stringResource(StringRes.series_detail_search_placeholder), { query = it }, Modifier.width(360.dp), compact = true)
                    }
                }
                if (viewState.isRefreshing && eink) item(span = full) { Text(stringResource(StringRes.series_refreshing), color = Ember.colors.ink2) }
                if (viewState.error != null) item("load-error", span = full) {
                    EmberMessageBox(stringResource(StringRes.series_detail_load_failed_message), title = stringResource(StringRes.series_detail_load_failed), isError = true) {
                        EmberButton(stringResource(StringRes.series_try_again), { intentDispatcher(SeriesDetailIntent.OnRefresh) }, style = EmberButtonStyle.Outline)
                    }
                }
                viewState.failedSources.forEach { source -> item("failure:${source.serverId}", span = full) { SeriesSourceError(source.name) { intentDispatcher(SeriesDetailIntent.OnRefresh) } } }
                when {
                    viewState.isLoading -> item(span = full) { Text(stringResource(StringRes.series_detail_loading), style = Ember.type.meta, color = Ember.colors.ink2) }
                    viewState.notFound -> item("not-found", span = full) {
                        Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.TopCenter) { NotFound(intentDispatcher, Modifier.widthIn(max = 520.dp)) }
                    }
                    // A load error with no books at all: the error box alone.
                    rows.isEmpty() && !(viewState.error != null && viewState.rows.isEmpty()) -> item("empty", span = full) {
                        Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.TopCenter) {
                            EmberEmptyState(emptyTitle(query),
                                stringResource(StringRes.series_detail_empty_message), Modifier.widthIn(max = 520.dp),
                                actionLabel = stringResource(StringRes.series_try_again), onAction = { intentDispatcher(SeriesDetailIntent.OnRefresh) })
                        }
                    }
                    else -> {
                        val numbered = rows.filter { it.position != null }
                        val unnumbered = rows.filter { it.position == null }.sortedBy { it.book.title.lowercase() }
                        gridItems(numbered, key = { it.key }) { SeriesBookCard(it, intentDispatcher) }
                        if (unnumbered.isNotEmpty()) {
                            item("also-label", span = full) { EmberSectionLabel(stringResource(StringRes.series_detail_also), Modifier.padding(top = 12.dp)) }
                            gridItems(unnumbered, key = { it.key }) { SeriesBookCard(it, intentDispatcher) }
                        }
                    }
                }
            }
            EmberScrollbar(gridState)
        }
    }
}
