package com.retro99.reader.ui.tts

import okio.Path
import okio.Path.Companion.toPath

// shortcut: no read aloud on web yet; a folder in the browser file system when it comes.
actual class TtsCacheDirectory {
    actual val path: Path get() = "/cache".toPath()
}
