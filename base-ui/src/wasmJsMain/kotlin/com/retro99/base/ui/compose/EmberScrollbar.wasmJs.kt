package com.retro99.base.ui.compose

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal actual fun PlatformVerticalScrollbar(state: ScrollableState, modifier: Modifier) {
    if (!Ember.dense) return
    val adapter = when (state) {
        is ScrollState -> rememberScrollbarAdapter(state)
        is LazyListState -> rememberScrollbarAdapter(state)
        is LazyGridState -> rememberScrollbarAdapter(state)
        else -> return
    }
    val ink = Ember.colors.ink
    VerticalScrollbar(
        adapter = adapter,
        modifier = modifier,
        style = ScrollbarStyle(
            minimalHeight = 48.dp,
            thickness = 8.dp,
            shape = RoundedCornerShape(4.dp),
            hoverDurationMillis = if (Ember.style.animations) 200 else 0,
            unhoverColor = ink.copy(alpha = 0.25f),
            hoverColor = ink.copy(alpha = 0.5f),
        ),
    )
}
