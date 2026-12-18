package com.retro99.books.data

import okio.Buffer
import okio.HashingSink
import okio.blackholeSink

const val CONTENT_HASH_ALGORITHM = "sha-256-v1"

/** The tag of an audiobook's hash: SHA-256 over its track list ([trackListHash]), not over one file's bytes. */
const val AUDIOBOOK_CONTENT_HASH_ALGORITHM = "tracks-sha-256-v1"

/** True when a download of this role is hashed as one file's bytes; an audiobook's hash is over its tracks, which web cannot list. */
fun hashesAsOneFile(role: String): Boolean = role != "audiobook"

/** The file's SHA-256 in hex (base sha256Hex); the file is never held in memory whole. */
expect fun calculateFileContentHash(filePath: String): String

/** The file's size in bytes, or 0 when there is no file. */
internal expect fun fileSizeBytes(filePath: String): Long

/** SHA-256 over bytes held in memory, fed in pieces (okio's, on every platform). */
class Sha256Digest {
    private val sink = HashingSink.sha256(blackholeSink())

    fun update(bytes: ByteArray, offset: Int, length: Int) {
        if (length == 0) return // okio's JVM HashingSink cannot take an empty write
        sink.write(Buffer().write(bytes, offset, length), length.toLong())
    }

    fun digest(): ByteArray = sink.hash.toByteArray()
}

internal fun sha256(bytes: ByteArray): ByteArray {
    return Sha256Digest().apply { update(bytes, 0, bytes.size) }.digest()
}

internal fun ByteArray.toHexString(): String {
    return joinToString(separator = "") { byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
    }
}
