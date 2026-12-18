package retro99.network.api

/**
 * Sees the bytes of a streamed download as the platform writer puts them on disk, so a caller can
 * hash the file without reading it a second time. [begin] is called each time the writer starts the
 * file from its first byte (a retried request starts over), then [write] with each piece in order.
 */
interface DownloadTap {
    fun begin()

    /** The first [length] bytes of [buffer]; the writer reuses the array, so copy what is kept. */
    fun write(buffer: ByteArray, length: Int)
}
