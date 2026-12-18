package com.retro99.books.ui.series.detail

import com.retro99.base.result.AppError
import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.series.SeriesFailureUiModel

data class SeriesDetailRow(
    val key: String,
    val book: BookUiModel,
    val position: Double?,
    /** The shown percent (licence left out); [state] was decided from the raw one. */
    val progress: Double?,
    /** From [BookFinish.state]; the default, for rows made from progress alone, has no mark and was not opened. */
    val state: BookReadingState = BookFinish.state(progress, null, opened = false),
)

data class SeriesDetailViewState(
    val seriesUuid: String = "",
    val seriesName: String = "",
    val isSearchVisible: Boolean = false,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: AppError? = null,
    val rows: List<SeriesDetailRow> = emptyList(),
    val failedSources: List<SeriesFailureUiModel> = emptyList(),
    val finishedCount: Int = 0,
    val inProgressCount: Int = 0,
    val progress: Double = 0.0,
    /** No series of this name, and every source answered: an old or mistyped address. */
    val notFound: Boolean = false,
)
