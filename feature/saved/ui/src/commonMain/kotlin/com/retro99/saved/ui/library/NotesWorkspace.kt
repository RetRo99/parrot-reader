package com.retro99.saved.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.retro99.base.ui.IntentDispatcher

internal typealias NotesLayout = @Composable (
    NotesHighlightsViewState,
    IntentDispatcher<NotesHighlightsIntent>,
    onSignIn: () -> Unit,
    /** False when the screen was opened for one book, so leaving that book leaves the screen. */
    canBrowseAll: Boolean,
    Modifier,
) -> Unit

/** A platform's own body for Expanded windows (the web's workspace); null keeps the shared one. */
internal expect val wideNotesLayout: NotesLayout?
