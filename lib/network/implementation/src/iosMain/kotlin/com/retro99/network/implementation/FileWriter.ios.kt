package com.retro99.network.implementation

import io.ktor.utils.io.ByteReadChannel
import retro99.network.api.DownloadTap
import io.ktor.utils.io.readAvailable
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.closeFile
import platform.Foundation.create
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.writeData

// 256KB buffer - optimized for performance (fewer operations = less CPU overhead)
private const val BUFFER_SIZE = 256 * 1024

// Update progress every 1MB - reduces callback overhead significantly
private const val PROGRESS_UPDATE_THRESHOLD = 1024 * 1024L

/**
 * iOS implementation of streaming file write.
 * Reads from the ByteReadChannel in chunks and writes directly to disk.
 */
@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun writeChannelToFile(channel: ByteReadChannel, destinationPath: String, tap: DownloadTap?) {
    val fileManager = NSFileManager.defaultManager

    // Create parent directories if they don't exist
    val parentPath = destinationPath.substringBeforeLast('/')
    if (parentPath.isNotEmpty() && !fileManager.fileExistsAtPath(parentPath)) {
        fileManager.createDirectoryAtPath(
            parentPath,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
    }

    if (!fileManager.fileExistsAtPath(destinationPath)) {
        fileManager.createFileAtPath(destinationPath, contents = null, attributes = null)
    }

    val fileHandle = NSFileHandle.fileHandleForWritingAtPath(destinationPath)
        ?: throw IllegalStateException("Could not open file for writing: $destinationPath")

    tap?.begin()
    try {
        val buffer = ByteArray(BUFFER_SIZE)
        while (!channel.isClosedForRead) {
            val bytesRead = channel.readAvailable(buffer)
            if (bytesRead > 0) {
                buffer.usePinned { pinned ->
                    val data = NSData.create(
                        bytes = pinned.addressOf(0),
                        length = bytesRead.toULong(),
                    )
                    fileHandle.writeData(data)
                }
                tap?.write(buffer, bytesRead)
            }
        }
    } finally {
        fileHandle.closeFile()
    }
}

/**
 * iOS implementation of streaming file write with progress reporting.
 * Reads from the ByteReadChannel in chunks and writes directly to disk.
 * Progress is throttled to reduce callback overhead.
 */
@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun writeChannelToFileWithProgress(
    channel: ByteReadChannel,
    destinationPath: String,
    totalBytes: Long?,
    onProgress: suspend (bytesWritten: Long, totalBytes: Long?) -> Unit,
    tap: DownloadTap?,
) {
    val fileManager = NSFileManager.defaultManager

    // Create parent directories if they don't exist
    val parentPath = destinationPath.substringBeforeLast('/')
    if (parentPath.isNotEmpty() && !fileManager.fileExistsAtPath(parentPath)) {
        fileManager.createDirectoryAtPath(
            parentPath,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
    }

    if (!fileManager.fileExistsAtPath(destinationPath)) {
        fileManager.createFileAtPath(destinationPath, contents = null, attributes = null)
    }

    val fileHandle = NSFileHandle.fileHandleForWritingAtPath(destinationPath)
        ?: throw IllegalStateException("Could not open file for writing: $destinationPath")

    tap?.begin()
    try {
        var bytesWritten = 0L
        var lastProgressUpdate = 0L
        val buffer = ByteArray(BUFFER_SIZE)
        while (!channel.isClosedForRead) {
            val bytesRead = channel.readAvailable(buffer)
            if (bytesRead > 0) {
                buffer.usePinned { pinned ->
                    val data = NSData.create(
                        bytes = pinned.addressOf(0),
                        length = bytesRead.toULong(),
                    )
                    fileHandle.writeData(data)
                }
                tap?.write(buffer, bytesRead)
                bytesWritten += bytesRead

                // Throttle progress updates to reduce overhead
                if (bytesWritten - lastProgressUpdate >= PROGRESS_UPDATE_THRESHOLD) {
                    onProgress(bytesWritten, totalBytes)
                    lastProgressUpdate = bytesWritten
                }
            }
        }
        // Final progress update to ensure 100% is reported
        if (bytesWritten != lastProgressUpdate) {
            onProgress(bytesWritten, totalBytes)
        }
    } finally {
        fileHandle.closeFile()
    }
}

