package com.retro99.books.ui.series

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.BaseViewModel
import com.retro99.base.ui.BaseIntent
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberCover
import com.retro99.books.domain.model.ContinueSeriesItem
import com.retro99.books.domain.model.continueSeries
import com.retro99.reader.domain.usecase.ObserveSeriesBrowseUseCase
import com.retro99.translations.StringRes
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import resources.translations.continue_series_book
import resources.translations.continue_series_title

data class ContinueSeriesViewState(val items: List<ContinueSeriesItem> = emptyList())

data object ContinueSeriesIntent : BaseIntent

/** The series the person has finished a book of, with the next book each one is waiting on. */
@KoinViewModel
class ContinueSeriesViewModel(
    @Provided private val observeBrowse: ObserveSeriesBrowseUseCase,
) : BaseViewModel<ContinueSeriesViewState, ContinueSeriesIntent>(ContinueSeriesViewState()) {
    init {
        observeBrowse().map { snapshot -> continueSeries(snapshot.series) }
            .catch { emit(emptyList()) }
            .onEach { items -> updateState { it.copy(items = items) } }
            .launchIn(viewModelScope)
    }

    override fun onIntent(intent: ContinueSeriesIntent) = Unit
}

/** "Continue series": one row of covers on the Library, shown only when a series has a next book. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContinueSeriesShelf(
    onOpenBook: (serverId: String, bookUuid: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ContinueSeriesViewModel = koinViewModel(),
) {
    val items by viewModel.viewState.collectAsState()
    ContinueSeriesRow(items.items, onOpenBook, modifier)
}

@Composable
internal fun ContinueSeriesRow(
    items: List<ContinueSeriesItem>,
    onOpenBook: (serverId: String, bookUuid: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        Text(
            text = stringResource(StringRes.continue_series_title),
            style = Ember.type.section,
            color = Ember.colors.ink,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp).semantics { heading() },
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(items, key = { "${it.seriesKey}:${it.book.serverId}:${it.book.uuid}" }) { item ->
                val name = stringResource(StringRes.continue_series_book, item.book.title, item.seriesName)
                Column(
                    Modifier
                        .width(92.dp)
                        .clickable(role = Role.Button) { onOpenBook(item.book.serverId, item.book.uuid) }
                        .clearAndSetSemantics { contentDescription = name },
                ) {
                    EmberCover(
                        data = item.book.coverUrl,
                        cacheKey = item.book.uuid,
                        contentDescription = null,
                        fallbackLabel = item.book.title,
                        modifier = Modifier.size(width = 92.dp, height = 138.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = item.seriesName,
                        style = Ember.type.meta,
                        color = Ember.colors.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}
