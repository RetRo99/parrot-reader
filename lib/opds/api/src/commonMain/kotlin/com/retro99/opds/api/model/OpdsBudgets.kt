package com.retro99.opds.api.model

/**
 * Initial budgets (plan §4). Tunables, not OPDS specification limits;
 * device-QA validation is a later-phase task.
 */
object OpdsBudgets {
    /** Decoded feed/description response budget. */
    const val MAX_RESPONSE_BYTES: Long = 5L * 1024 * 1024 // 5 MiB

    /** Ceiling for one downloaded book file. Separate from the feed budget above. */
    const val MAX_DOWNLOAD_BYTES: Long = 512L * 1024 * 1024 // 512 MiB

    /**
     * Ceiling for one downloaded audiobook file (an m4b or flac is often over 512 MiB). The body
     * streams to disk, so memory stays flat; the free-space check still guards the device.
     */
    const val MAX_AUDIO_DOWNLOAD_BYTES: Long = (4L shl 30) - 1 // 4 GiB minus 1 byte: the FAT32 file maximum

    /** The download ceiling for a file of this kind. */
    fun downloadLimit(audio: Boolean): Long = if (audio) MAX_AUDIO_DOWNLOAD_BYTES else MAX_DOWNLOAD_BYTES

    /** Maximum XML/JSON structural nesting depth. */
    const val MAX_NESTING_DEPTH: Int = 64

    /** Maximum entries/publications per response. */
    const val MAX_ITEMS_PER_RESPONSE: Int = 2_000

    /** A WebDAV folder lists everything in one answer (no server paging), so its entry ceiling is higher; [MAX_WEBDAV_RESPONSE_BYTES] bounds the answer. */
    const val MAX_WEBDAV_ENTRIES_PER_RESPONSE: Int = 10_000

    /** A PROPFIND answer: 16 MiB, so [MAX_WEBDAV_ENTRIES_PER_RESPONSE] entries of about 1 KB each (a long href and its properties) fit. */
    const val MAX_WEBDAV_RESPONSE_BYTES: Long = 16L * 1024 * 1024

    /** Maximum redirects a single fetch may follow (plan §4). */
    const val MAX_REDIRECTS: Int = 5

    /** In-memory parsed-document cache entries per profile (§10.10 budgets). */
    const val MAX_CACHE_ENTRIES: Int = 20

    /** Saved pages kept on disk per profile; the oldest go first. One page is at most [MAX_RESPONSE_BYTES]. */
    const val MAX_SAVED_PAGES_BYTES: Long = 25L * 1024 * 1024 // 25 MiB

    /** In-memory parsed-document cache byte budget per profile (§10.10 budgets). */
    const val MAX_CACHE_BYTES: Long = 25L * 1024 * 1024 // 25 MiB
}
