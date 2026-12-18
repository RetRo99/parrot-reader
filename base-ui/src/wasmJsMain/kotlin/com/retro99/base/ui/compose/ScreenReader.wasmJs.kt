package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable

// shortcut: web screen readers are not detected; add them when their reader taps are checked.
@Composable
actual fun rememberScreenReaderOn(): Boolean = false
