package com.retro99.base.ui.compose

actual fun announceOnWeb(text: String) = jsAnnounce(text)

private fun jsAnnounce(text: String) { js("globalThis.parrotScreenReader?.announce?.(text, false)") }
