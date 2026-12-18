package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import com.retro99.base.ui.IntentDispatcher

internal actual val controlsIdleMs: Long = controlsIdleMsFor(web = false)

internal actual val listeningEndsWithReader: Boolean = false

@Composable
internal actual fun docksReaderPanels(): Boolean = false

@Composable
internal actual fun wideReaderBars(): (() -> Unit)? = null

@Composable
internal actual fun ReaderWindow(
    controls: ReaderControls,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    panel: (@Composable () -> Unit)?,
    content: @Composable () -> Unit,
) = content()
