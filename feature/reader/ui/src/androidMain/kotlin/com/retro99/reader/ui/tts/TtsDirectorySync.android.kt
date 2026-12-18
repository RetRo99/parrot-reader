package com.retro99.reader.ui.tts

import okio.Path
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

// FileInputStream refuses a directory; a read-only FileChannel opens one (minSdk 29 has java.nio.file), and force() is
// fsync on that descriptor, which flushes the directory's entries.
internal actual fun flushDirectory(directory: Path) {
    FileChannel.open(directory.toNioPath(), StandardOpenOption.READ).use { it.force(true) }
}
