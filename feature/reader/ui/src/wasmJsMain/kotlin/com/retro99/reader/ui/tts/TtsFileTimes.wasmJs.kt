package com.retro99.reader.ui.tts

import okio.Path

// shortcut: the browser has no read aloud yet, so the cache never ages files; implement with read aloud on web.
internal actual fun Path.setLastModified(millis: Long): Boolean = false
