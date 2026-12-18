package com.retro99.books.ui.detail

import androidx.compose.runtime.Composable

/** Keeps the screen on while [enabled] and this is composed (Android; elsewhere it does nothing). */
@Composable
internal expect fun KeepScreenOnWhile(enabled: Boolean)
