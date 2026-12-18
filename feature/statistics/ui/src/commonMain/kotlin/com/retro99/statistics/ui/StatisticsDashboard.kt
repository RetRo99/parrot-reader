package com.retro99.statistics.ui

import androidx.compose.runtime.Composable
import com.retro99.base.ui.IntentDispatcher
import com.retro99.statistics.ui.model.ReadingStatisticsUiModel

internal typealias StatisticsLayout =
    @Composable (StatisticsViewState, ReadingStatisticsUiModel, showBack: Boolean, IntentDispatcher<StatisticsIntent>) -> Unit

/** A platform's own layout for Expanded windows (the web's dashboard); null keeps the shared one. */
internal expect val wideStatisticsLayout: StatisticsLayout?
