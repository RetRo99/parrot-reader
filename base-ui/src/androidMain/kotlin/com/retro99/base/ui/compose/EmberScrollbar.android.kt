package com.retro99.base.ui.compose

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Touch platforms show their own scroll indicators, or none. */
@Composable
internal actual fun PlatformVerticalScrollbar(state: ScrollableState, modifier: Modifier) = Unit
