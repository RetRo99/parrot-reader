package com.retro99.base.file

import okio.FileSystem
import okio.HashingSink
import okio.Path
import okio.blackholeSink
import okio.buffer
import okio.use

/** The file's SHA-256 in lowercase hex, streamed (never held whole): the content hash that names a synced book. */
fun FileSystem.sha256Hex(path: Path): String = HashingSink.sha256(blackholeSink()).use { sink ->
    source(path).buffer().use { source -> source.readAll(sink) }
    sink.hash.hex()
}

/** The file's size in bytes, or 0 when there is no file. */
fun FileSystem.sizeOrZero(path: Path): Long = metadataOrNull(path)?.size ?: 0L
