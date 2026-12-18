package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.Buffer
import okio.ByteString.Companion.toByteString
import okio.buffer
import okio.use

private const val BLOCK = 4 * 1024 * 1024

/** Dropbox's content hash: SHA-256 over the SHA-256 of each 4 MiB block. */
internal fun dropboxContentHash(bytes: ByteArray): String {
    val blocks = Buffer()
    var offset = 0
    while (offset < bytes.size) {
        val length = minOf(BLOCK, bytes.size - offset)
        blocks.write(bytes.toByteString(offset, length).sha256())
        offset += length
    }
    return blocks.readByteString().sha256().hex()
}

/**
 * The file's SHA-256 and [dropboxContentHash] in one pass, a block at a time (the archive is never held whole in
 * memory). Same answers as hashing its bytes.
 */
internal fun hashesOfFile(file: okio.Path): Pair<String, String> {
    val hashing = okio.HashingSource.sha256(systemFileSystem.source(file))
    val blocks = Buffer()
    hashing.buffer().use { source ->
        while (true) {
            source.request(BLOCK.toLong())
            val n = minOf(source.buffer.size, BLOCK.toLong())
            if (n == 0L) break
            blocks.write(source.readByteString(n).sha256())
        }
    }
    return hashing.hash.hex() to blocks.readByteString().sha256().hex()
}
