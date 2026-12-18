package com.retro99.books.data.transfer

import com.retro99.base.file.safeFileName
import com.retro99.books.data.NotEnoughSpaceToMove
import com.retro99.books.data.calculateFileContentHash
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSUserDomainMask
import platform.Foundation.closeFile
import platform.Foundation.create
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.readDataOfLength
import platform.posix.memcpy
import platform.Foundation.seekToFileOffset
import platform.Foundation.truncateFileAtOffset
import platform.Foundation.writeData
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import org.koin.core.annotation.Single

@OptIn(ExperimentalForeignApi::class)
@Single(binds = [BookFileTransferFileStore::class])
class IosBookFileTransferFileStore : BookFileTransferFileStore {
    override fun stagingPath(transferId: String): String =
        // D4: partial transfers belong in the purgeable temporary directory,
        // never in Documents. A vanished staging file simply restarts the
        // transfer.
        "${NSTemporaryDirectory()}book_file_transfers/${transferId.safeFileName()}.part"

    // Documents/library holds your library; server downloads live in Application Support/ebooks.
    override fun libraryFilePath(libraryBookId: String, mediaType: String, extension: String): String =
        "${documentsDirectory()}/library/${libraryBookId.safeFileName()}_${mediaType.safeFileName()}.${extension.safeFileName()}"

    override suspend fun exists(path: String): Boolean = NSFileManager.defaultManager.fileExistsAtPath(path)

    override suspend fun freeSpaceBytes(): Long? {
        val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(documentsDirectory(), error = null)
        return (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue
    }

    override suspend fun size(path: String): Long =
        (NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)?.get("NSFileSize") as? Long)
            ?: 0L

    override fun contentHash(path: String): String = calculateFileContentHash(path)

    override suspend fun truncate(path: String) {
        ensureParent(path)
        if (!NSFileManager.defaultManager.createFileAtPath(path, contents = null, attributes = null) &&
            !NSFileManager.defaultManager.fileExistsAtPath(path)
        ) error("Could not create download staging file")
        val handle = NSFileHandle.fileHandleForWritingAtPath(path) ?: error("Could not open staging file")
        try {
            handle.truncateFileAtOffset(0uL)
        } finally {
            handle.closeFile()
        }
    }

    override suspend fun readRange(path: String, offset: Long, length: Int): ByteArray {
        val handle = NSFileHandle.fileHandleForReadingAtPath(path) ?: error("Could not open the file to read")
        try {
            handle.seekToFileOffset(offset.toULong())
            val data = handle.readDataOfLength(length.toULong())
            val bytes = ByteArray(data.length.toInt())
            if (bytes.isNotEmpty()) bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
            return bytes
        } finally {
            handle.closeFile()
        }
    }

    override suspend fun write(path: String, offset: Long, bytes: ByteArray) {
        ensureParent(path)
        if (!NSFileManager.defaultManager.fileExistsAtPath(path)) {
            NSFileManager.defaultManager.createFileAtPath(path, contents = null, attributes = null)
        }
        val handle = NSFileHandle.fileHandleForWritingAtPath(path) ?: error("Could not open download staging file")
        try {
            handle.seekToFileOffset(offset.toULong())
            bytes.usePinned { pinned ->
                handle.writeData(
                    NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong()),
                )
            }
        } finally {
            handle.closeFile()
        }
    }

    override suspend fun moveToImportedStore(stagingPath: String, destinationPath: String) {
        ensureParent(destinationPath)
        val fileManager = NSFileManager.defaultManager
        if (fileManager.fileExistsAtPath(destinationPath)) {
            if (!fileManager.removeItemAtPath(destinationPath, error = null)) error("Could not replace restored book file")
        }
        if (fileManager.moveItemAtPath(stagingPath, destinationPath, error = null)) return

        // Only a copy needs a second copy's room (QA-BUG-2119); the source stays when it does not fit.
        val needed = size(stagingPath)
        val free = freeSpaceBytes()
        if (free != null && free < needed) throw NotEnoughSpaceToMove(needed, free)
        val temporaryDestination = "$destinationPath.part"
        // Registered before the stale part is touched or the copy exists, so the sweep never sees it unregistered.
        RunningPartCopies.add(temporaryDestination)
        try {
            if (fileManager.fileExistsAtPath(temporaryDestination)) {
                fileManager.removeItemAtPath(temporaryDestination, error = null)
            }
            if (!fileManager.copyItemAtPath(stagingPath, temporaryDestination, error = null) ||
                !fileManager.moveItemAtPath(temporaryDestination, destinationPath, error = null)
            ) {
                fileManager.removeItemAtPath(temporaryDestination, error = null)
                error("Could not atomically move restored book into the import store")
            }
        } finally {
            RunningPartCopies.remove(temporaryDestination)
        }
        if (!fileManager.removeItemAtPath(stagingPath, error = null)) {
            error("Restored book was saved but its staging file could not be removed")
        }
    }

    // A `.part` copy, checked against the source, then put in place: a failed copy keeps the file already there.
    override suspend fun copyToImportedStore(sourcePath: String, destinationPath: String) {
        ensureParent(destinationPath)
        val fileManager = NSFileManager.defaultManager
        val temporaryDestination = "$destinationPath.part"
        if (fileManager.fileExistsAtPath(temporaryDestination)) fileManager.removeItemAtPath(temporaryDestination, error = null)
        val placed = fileManager.copyItemAtPath(sourcePath, temporaryDestination, error = null) &&
            fileManager.contentsEqualAtPath(sourcePath, temporaryDestination) &&
            if (fileManager.fileExistsAtPath(destinationPath)) {
                fileManager.replaceItemAtURL(
                    NSURL.fileURLWithPath(destinationPath), NSURL.fileURLWithPath(temporaryDestination),
                    backupItemName = null, options = 0uL, resultingItemURL = null, error = null,
                )
            } else {
                fileManager.moveItemAtPath(temporaryDestination, destinationPath, error = null)
            }
        if (!placed) {
            fileManager.removeItemAtPath(temporaryDestination, error = null)
            error("Could not copy the book into the import store")
        }
    }

    // As Android's sweepStaleParts: a `.part` copy in the library is from a move that died (the app was killed mid-copy).
    override suspend fun deleteStaleParts() = sweepStaleParts()

    internal fun sweepStaleParts(betweenCheckAndDelete: (String) -> Unit = {}) {
        val library = "${documentsDirectory()}/library"
        val fileManager = NSFileManager.defaultManager
        fileManager.contentsOfDirectoryAtPath(library, error = null).orEmpty()
            .filterIsInstance<String>()
            .filter { name -> name.endsWith(".part") }
            .forEach { name ->
                val part = "$library/$name"
                // The registry check and a rename are one step; the delete itself runs outside the lock, on the renamed file.
                val claimed = RunningPartCopies.claimUnlessRunning(part) {
                    val swept = "$part.sweeping.part"
                    fileManager.removeItemAtPath(swept, error = null)
                    if (fileManager.moveItemAtPath(part, swept, error = null)) swept else null
                }
                if (claimed != null) {
                    betweenCheckAndDelete(part)
                    fileManager.removeItemAtPath(claimed, error = null)
                }
            }
    }

    override fun coverPath(libraryBookId: String): String =
        "${documentsDirectory()}/imported_covers/${libraryBookId.safeFileName()}.png"

    override suspend fun writeCover(libraryBookId: String, bytes: ByteArray): String {
        val path = coverPath(libraryBookId)
        ensureParent(path)
        val fileManager = NSFileManager.defaultManager
        if (!fileManager.createFileAtPath(path, contents = null, attributes = null) &&
            !fileManager.fileExistsAtPath(path)
        ) error("Could not create restored cover")
        val handle = NSFileHandle.fileHandleForWritingAtPath(path) ?: error("Could not open restored cover")
        try {
            handle.truncateFileAtOffset(0uL)
            if (bytes.isNotEmpty()) {
                bytes.usePinned { pinned ->
                    handle.writeData(NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong()))
                }
            }
        } finally {
            handle.closeFile()
        }
        return path
    }

    override suspend fun delete(path: String): Boolean {
        val fileManager = NSFileManager.defaultManager
        return !fileManager.fileExistsAtPath(path) || fileManager.removeItemAtPath(path, error = null)
    }

    private fun documentsDirectory(): String =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: error("Could not find documents directory")

    private fun ensureParent(path: String) {
        val parent = path.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(
                parent,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
    }
}
