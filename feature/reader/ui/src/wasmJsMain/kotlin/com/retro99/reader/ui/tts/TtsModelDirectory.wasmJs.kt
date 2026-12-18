package com.retro99.reader.ui.tts

import okio.Path
import okio.Path.Companion.toPath

// shortcut: the browser has no voice packs; a real folder when web read-aloud gets them.
actual class TtsModelDirectory {
    actual val path: Path get() = "/".toPath()

    actual fun availableBytes(): Long = 0L

    actual fun hardLink(source: Path, destination: Path): Boolean = false
}
