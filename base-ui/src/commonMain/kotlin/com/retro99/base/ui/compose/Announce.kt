package com.retro99.base.ui.compose

import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier

/**
 * Speaks [text] through the web page's hidden live regions (screen-reader.mjs): Compose draws on a
 * canvas and its web bridge carries no liveRegion. Android and iPhone read live regions themselves.
 */
expect fun announceOnWeb(text: String)

/** [SnackbarHost] whose message is also spoken on the web, where a canvas toast is invisible to a screen reader. */
@Composable
fun EmberSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    announce: (String) -> Unit = ::announceOnWeb,
    snackbar: @Composable (SnackbarData) -> Unit = { Snackbar(it) },
) {
    val message = hostState.currentSnackbarData?.visuals?.message
    LaunchedEffect(message) { message?.let(announce) }
    SnackbarHost(hostState, modifier, snackbar)
}
