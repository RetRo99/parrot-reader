package com.retro99.reader.ui.tts

import kotlinx.cinterop.ExperimentalForeignApi
import okio.Path
import platform.posix.O_RDONLY
import platform.posix.close
import platform.posix.fsync
import platform.posix.open

// fsync on a directory descriptor flushes its entries. On Apple platforms it reaches the drive's cache only
// with F_FULLFSYNC, which iOS does not ask for here: the entries are at least handed to the file system.
@OptIn(ExperimentalForeignApi::class)
internal actual fun flushDirectory(directory: Path) {
    val descriptor = open(directory.toString(), O_RDONLY)
    check(descriptor >= 0) { "Cannot open $directory to sync it" }
    try {
        check(fsync(descriptor) == 0) { "fsync failed on $directory" }
    } finally {
        close(descriptor)
    }
}
