package com.retro99.reader.ui.reader

internal actual fun announceOnWeb(text: String) = jsAnnounce(text)

private fun jsAnnounce(text: String) { js("globalThis.parrotScreenReader?.announce?.(text, false)") }
