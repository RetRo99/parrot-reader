package com.retro99.reader.ui.audiobook

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.ui.Modifier
import com.retro99.base.ui.replay.LocalReplayHidesWindows
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.reader.ui.reader.ReaderOpenTrace
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun AudiobookPlayerScreen(
    serverId: String,
    bookUuid: String,
    readerOpenEntryPoint: String? = null,
    readerOpenCorrelationId: String? = null,
    onClose: () -> Unit,
    consumeStartRequest: () -> Boolean = { false },
    onOpenBookDetails: (() -> Unit)? = null,
) {
    // The Up next queue can start the next book while this screen is open: the screen follows it.
    var shown by remember(serverId, bookUuid) { mutableStateOf(serverId to bookUuid) }
    val viewModel: AudiobookPlayerViewModel = koinViewModel(key = "audiobook:${shown.first}:${shown.second}") {
        parametersOf(
            shown.first, shown.second, ReaderOpenTrace(readerOpenEntryPoint, readerOpenCorrelationId), onClose,
            shown == (serverId to bookUuid) && consumeStartRequest(),
        )
    }
    val advancedTo = viewModel.viewState.collectAsState().value.advancedTo
    LaunchedEffect(advancedTo) {
        advancedTo?.let { next -> shown = next.serverId to next.bookUuid }
    }

    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        onBackCompleted = { viewModel.close() },
    )

    // The player shows the book's title, chapters and notes: never in a session recording (owner, 2026-11-18).
    CompositionLocalProvider(LocalReplayHidesWindows provides true) { Box(Modifier.noSessionReplay()) { AudiobookPlayerBody(viewModel, onOpenBookDetails) } }
}
