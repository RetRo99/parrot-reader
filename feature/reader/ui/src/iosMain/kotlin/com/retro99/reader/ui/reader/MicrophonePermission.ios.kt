package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable

/** There is no own voice here, so the card never asks. */
@Composable
internal actual fun rememberMicrophonePermission(): MicrophonePermission = object : MicrophonePermission {
    override fun isGranted() = false
    override fun request(onResult: (Boolean) -> Unit) = onResult(false)
}
