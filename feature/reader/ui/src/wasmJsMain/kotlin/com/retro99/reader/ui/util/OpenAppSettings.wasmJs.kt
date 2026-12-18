package com.retro99.reader.ui.util

import androidx.compose.runtime.Composable

// There is no app settings page for a web page.
@Composable
actual fun rememberOpenAppSettings(): () -> Unit = {}
