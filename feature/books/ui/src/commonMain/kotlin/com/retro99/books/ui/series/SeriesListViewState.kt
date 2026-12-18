package com.retro99.books.ui.series

import com.retro99.base.result.AppError
import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.series.model.SeriesListUiModel

/** [name] is null when the server has none to show. */
data class SeriesFailureUiModel(val serverId: String, val name: String?)

data class SeriesListViewState(
    val series: List<SeriesListUiModel> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: AppError? = null,
    val failedSources: List<SeriesFailureUiModel> = emptyList(),
    val hasConnectedServer: Boolean = false,
)

/** The series that have a book in [state]; every series when it is null. A series' counts say which: started and finished are exclusive, the rest are not started. */
fun List<SeriesListUiModel>.matchingState(state: BookReadingState?): List<SeriesListUiModel> = when (state) {
    null -> this
    BookReadingState.NotStarted -> filter { it.bookCount - it.startedCount - it.finishedCount > 0 }
    BookReadingState.Started -> filter { it.startedCount > 0 }
    BookReadingState.Finished -> filter { it.finishedCount > 0 }
}
