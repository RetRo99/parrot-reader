package com.retro99.reader.data.source

import com.retro99.books.data.Sha256Digest
import okio.ByteString.Companion.toByteString
import retro99.network.api.DownloadTap

/**
 * Hashes the file a platform writer is putting on disk, as it goes (SHA-256, the library's content hash).
 * A writer that starts the file again calls [begin], which starts the hash over.
 */
internal class HashingDownloadTap : DownloadTap {
    private var digest = Sha256Digest()

    /** Bytes seen since the last [begin]. */
    var size = 0L
        private set

    override fun begin() {
        digest = Sha256Digest()
        size = 0L
    }

    override fun write(buffer: ByteArray, length: Int) {
        digest.update(buffer, 0, length)
        size += length
    }

    /** The hash in lowercase hex; call once, after the last byte. */
    fun hash(): String = digest.digest().toByteString().hex()
}
