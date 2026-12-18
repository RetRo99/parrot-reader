package com.retro99.base.ui.compose

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable

// WindowInsetsCompat.isVisible(ime): false for a docked or floating keyboard's leftover inset and the frame after hide.
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal actual fun imeShown(): Boolean = WindowInsets.isImeVisible
