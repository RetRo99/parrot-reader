package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable

/** True while the soft keyboard is shown (Android: the platform's own flag, not "IME inset above 0"). */
@Composable
internal expect fun imeShown(): Boolean
