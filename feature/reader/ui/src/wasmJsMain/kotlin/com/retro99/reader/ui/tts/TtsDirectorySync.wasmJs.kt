package com.retro99.reader.ui.tts

import okio.Path

// The browser has no file system to flush: BrowserFileSystem keeps files in memory (and the web has no TtsPreparedStore).
internal actual fun flushDirectory(directory: Path) = Unit
