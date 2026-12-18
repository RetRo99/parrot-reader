package com.retro99.books.data

import okio.FileSystem
import okio.Path.Companion.toPath
import okio.use

internal actual suspend fun openFileBytes(path: String): RandomAccessBytes? {
    val okioPath = path.toPath()
    if (!FileSystem.SYSTEM.exists(okioPath)) return null
    // A range read per sample on a handle (RandomAccessFile / fread); the file is never held whole.
    return RandomAccessBytes { offset, length ->
        FileSystem.SYSTEM.openReadOnly(okioPath).use { handle ->
            val buffer = ByteArray(length)
            // A single read may return fewer bytes than asked before end of file; KOReader hashes full samples.
            var read = 0
            while (read < length) {
                val n = handle.read(offset + read, buffer, read, length - read)
                if (n <= 0) break
                read += n
            }
            buffer.copyOf(read)
        }
    }
}
