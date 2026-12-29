package com.retro99.base.ui.compose

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * Wide web pages scroll from anywhere on the page, as the Library does (QA-BUG-3200, 3211): put this on the
 * page-wide box that holds a centred column whose scroller is [state], so the wheel over the side margins reaches it.
 * The scroller's own state cannot be given to `scrollable` here (the wheel then moves nothing, seen in
 * SavedWideWebLayoutTest), so a state of its own hands the deltas on.
 */
@Composable
fun Modifier.pageScrollsList(state: ScrollableState): Modifier = pageScrolls { state }

/** Like [pageScrollsList] for a scroller found later (a [PageScroll]'s): until there is one the wheel does nothing. */
@Composable
fun Modifier.pageScrolls(target: () -> ScrollableState?): Modifier {
    val page = rememberScrollableState { delta -> -(target()?.dispatchRawDelta(-delta) ?: 0f) }
    return scrollable(page, Orientation.Vertical)
}

/**
 * The page-wide host of a pane whose content scrolls itself (Settings' subscreens). The first [EmberScrollbar] inside it
 * hands over its state: the host draws the bar at the page's edge and scrolls that state with the wheel over the margins.
 */
class PageScroll {
    var state by mutableStateOf<ScrollableState?>(null)
        internal set
}

val LocalPageScroll = staticCompositionLocalOf<PageScroll?> { null }

/**
 * Offers [state], a pane's scroller, to the enclosing [PageScroll] host (none: nothing happens). True while the host
 * takes it, so [EmberScrollbar] leaves the bar to the host; a later scroller in the same pane keeps its own bar.
 */
@Composable
fun offerToPageScroll(state: ScrollableState, host: PageScroll? = LocalPageScroll.current): Boolean {
    if (host == null) return false
    DisposableEffect(host, state) {
        if (host.state == null) host.state = state
        onDispose { if (host.state === state) host.state = null }
    }
    return host.state == null || host.state === state
}

/** `verticalScroll` for a pane's main scroller: the page host (Settings' panes) scrolls it from the margins too. */
@Composable
fun Modifier.verticalScrollOnPage(state: ScrollState = rememberScrollState()): Modifier {
    offerToPageScroll(state)
    return verticalScroll(state)
}
