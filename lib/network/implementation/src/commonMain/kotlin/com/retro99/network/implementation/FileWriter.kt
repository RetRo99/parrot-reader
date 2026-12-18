package com.retro99.network.implementation

import io.ktor.util.AttributeKey
import io.ktor.utils.io.ByteReadChannel
import retro99.network.api.DownloadTap

/**
 * Marks a streamed download, whose answer's Content-Length is its progress total. The web engine
 * keeps that header only for these (Platform.wasmJs.kt); other engines ignore the mark.
 */
internal val StreamedDownload = AttributeKey<Unit>("StreamedDownload")

/**
 * Platform-specific function to write a ByteReadChannel to a file.
 * This streams the data directly to disk without loading it all into memory.
 *
 * @param channel The Ktor ByteReadChannel to read from
 * @param destinationPath The local file path to write to
 */
internal expect suspend fun writeChannelToFile(channel: ByteReadChannel, destinationPath: String, tap: DownloadTap? = null)

/**
 * Platform-specific function to write a ByteReadChannel to a file with progress reporting.
 * This streams the data directly to disk without loading it all into memory.
 *
 * @param channel The Ktor ByteReadChannel to read from
 * @param destinationPath The local file path to write to
 * @param totalBytes The total size of the file (from Content-Length header), or null if unknown
 * @param onProgress Suspend callback invoked with bytes written so far and total bytes
 * @param tap Told [DownloadTap.begin] when the file starts from byte 0 and shown every piece written
 */
internal expect suspend fun writeChannelToFileWithProgress(
    channel: ByteReadChannel,
    destinationPath: String,
    totalBytes: Long?,
    onProgress: suspend (bytesWritten: Long, totalBytes: Long?) -> Unit,
    tap: DownloadTap? = null,
)

