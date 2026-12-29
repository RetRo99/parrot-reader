package com.retro99.base.ui.compose

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.retro99.base.ui.platform.isWebPlatform

/**
 * A scrollbar at the right edge of the enclosing Box for [state] (a ScrollState, LazyListState
 * or LazyGridState), drawn only on web with a mouse. Touch platforms draw nothing.
 */
@Composable
fun BoxScope.EmberScrollbar(state: ScrollableState, modifier: Modifier = Modifier) {
    // Inside a PageScroll host (Settings' panes) the host draws the first bar at the page's edge.
    if (offerToPageScroll(state)) return
    PlatformVerticalScrollbar(state, modifier.align(Alignment.CenterEnd).fillMaxHeight())
}

@Composable
internal expect fun PlatformVerticalScrollbar(state: ScrollableState, modifier: Modifier)

/**
 * Lets the text in [content] be selected and copied on web. Elsewhere it changes nothing.
 * Keep clickable rows out of it: selection fights with their clicks.
 */
@Composable
fun EmberSelectable(content: @Composable () -> Unit) {
    if (isWebPlatform()) SelectionContainer(content = content) else content()
}
