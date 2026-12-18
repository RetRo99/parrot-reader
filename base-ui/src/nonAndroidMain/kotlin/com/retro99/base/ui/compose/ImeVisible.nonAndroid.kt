package com.retro99.base.ui.compose

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity

// shortcut: iPhone and web only expose the keyboard's height, so height above 0 is the signal here.
@Composable
internal actual fun imeShown(): Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0
