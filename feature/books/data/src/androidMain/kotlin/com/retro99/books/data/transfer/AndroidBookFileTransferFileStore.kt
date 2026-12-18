package com.retro99.books.data.transfer

import android.content.Context
import com.retro99.base.file.safeFileName
import com.retro99.books.data.NotEnoughSpaceToMove
import com.retro99.books.data.calculateFileContentHash
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [BookFileTransferFileStore::class])
class AndroidBookFileTransferFileStore(
    @Provided private val context: Context,
) : BookFileTransferFileStore {
    override fun stagingPath(transferId: String): String =
        File(stagingDirectory, "${transferId.safeFileName()}.part").absolutePath

    override fun libraryFilePath(libraryBookId: String, mediaType: String, extension: String): String =
        File(libraryDirectory, "${libraryBookId.safeFileName()}_${mediaType.safeFileName()}.${extension.safeFileName()}")
            .absolutePath

    override suspend fun exists(path: String): Boolean = File(path).exists()

    override suspend fun freeSpaceBytes(): Long? = libraryDirectory.usableSpace.takeIf { it > 0 }

    override suspend fun size(path: String): Long = File(path).length()

    override fun contentHash(path: String): String = calculateFileContentHash(path)

    override suspend fun readRange(path: String, offset: Long, length: Int): ByteArray =
        RandomAccessFile(path, "r").use { input ->
            val size = input.length()
            if (offset >= size || length <= 0) return@use ByteArray(0)
            val bytes = ByteArray(minOf(length.toLong(), size - offset).toInt())
            input.seek(offset)
            input.readFully(bytes)
            bytes
        }

    override suspend fun truncate(path: String) {
        File(path).parentFile?.mkdirs()
        FileOutputStream(path, false).use { }
    }

    override suspend fun write(path: String, offset: Long, bytes: ByteArray) {
        val file = File(path)
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { output ->
            output.seek(offset)
            output.write(bytes)
        }
    }

    override suspend fun moveToImportedStore(stagingPath: String, destinationPath: String) =
        moveIntoStore(File(stagingPath), File(destinationPath))

    override suspend fun copyToImportedStore(sourcePath: String, destinationPath: String) =
        copyIntoStore(File(sourcePath), File(destinationPath))

    override suspend fun deleteStaleParts() = sweepStaleParts(libraryDirectory)

    override fun coverPath(libraryBookId: String): String =
        File(coversDirectory, "${libraryBookId.safeFileName()}.png").absolutePath

    override suspend fun writeCover(libraryBookId: String, bytes: ByteArray): String {
        val cover = File(coverPath(libraryBookId))
        cover.writeBytes(bytes)
        return cover.absolutePath
    }

    override suspend fun delete(path: String): Boolean {
        val file = File(path)
        return !file.exists() || file.deleteRecursively()
    }

    private val stagingDirectory: File
        // D4: partial transfers belong in the purgeable cache, never in the
        // import store. A vanished staging file simply restarts the transfer.
        get() = File(context.cacheDir, "book_file_transfers").apply { mkdirs() }

    // Separate from the reader cache in filesDir/ebooks (I6).
    private val libraryDirectory: File
        get() = File(context.filesDir, "library").apply { mkdirs() }

    private val coversDirectory: File
        get() = File(context.filesDir, "imported_covers").apply { mkdirs() }
}

/**
 * Moves a file, or an audiobook's folder, into the library store: a rename, else a copy that is
 * checked against the source before the source goes. [rename] is a parameter for tests.
 */
internal fun moveIntoStore(
    source: File,
    destination: File,
    rename: (File, File) -> Boolean = File::renameTo,
    copy: (File, File) -> Unit = { from, to -> from.copyRecursively(to, overwrite = true) },
    freeSpace: (File) -> Long = { folder -> folder.usableSpace },
) {
    destination.parentFile?.mkdirs()
    // An empty or partial folder an earlier copy left is replaced, never kept as the book.
    if (destination.exists() && !destination.deleteRecursively()) error("Could not replace restored book file")
    if (rename(source, destination)) return

    // Only a copy needs a second copy's room (QA-BUG-2119); the source stays when it does not fit.
    val needed = source.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    val free = freeSpace(destination.parentFile ?: destination)
    // 0 is unknown (the filesystem call failed), as in freeSpaceBytes(): it lets the copy go ahead.
    if (free in 1 until needed) throw NotEnoughSpaceToMove(needed, free)
    val temporaryDestination = File(destination.parentFile, "${destination.name}.part")
    temporaryDestination.deleteRecursively()
    var placed = false
    runningParts.add(temporaryDestination.absolutePath)
    try {
        copy(source, temporaryDestination)
        // The source goes only once the copy holds the same files with the same bytes.
        placed = sameContent(source, temporaryDestination) && temporaryDestination.renameTo(destination)
    } finally {
        // A copy that failed (a full disk) or differs leaves no `.part` behind.
        runningParts.remove(temporaryDestination.absolutePath)
        if (!placed) temporaryDestination.deleteRecursively()
    }
    if (!placed) error("Could not atomically move restored book into the import store")
    if (!source.deleteRecursively()) error("Restored book was saved but its staging file could not be removed")
}

/**
 * As [moveIntoStore] without the delete: a `.part` copy, checked, then renamed into place. The file already
 * there goes only once the copy is checked, so a failed copy keeps it; too little free space fails first.
 */
internal fun copyIntoStore(
    source: File,
    destination: File,
    copy: (File, File) -> Unit = { from, to -> from.copyRecursively(to, overwrite = true) },
    freeSpace: (File) -> Long = { folder -> folder.usableSpace },
) {
    destination.parentFile?.mkdirs()
    val needed = source.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    // The copy sits next to the old file until checked, and other apps write too: ask for 50 MB or 5% more (QA-BUG-0345).
    if (freeSpace(destination.parentFile ?: destination) < needed + maxOf(50L * 1024 * 1024, needed / 20)) throw java.io.IOException("Not enough free space to keep the book")
    val temporaryDestination = File(destination.parentFile, "${destination.name}.part")
    temporaryDestination.deleteRecursively()
    var placed = false
    runningParts.add(temporaryDestination.absolutePath)
    try {
        copy(source, temporaryDestination)
        placed = sameContent(source, temporaryDestination) &&
            (!destination.exists() || destination.deleteRecursively()) && temporaryDestination.renameTo(destination)
    } finally {
        runningParts.remove(temporaryDestination.absolutePath)
        if (!placed) temporaryDestination.deleteRecursively()
    }
    if (!placed) error("Could not copy the book into the import store")
}

private fun sameContent(source: File, copy: File): Boolean = if (source.isDirectory) {
    val names = source.list().orEmpty().sorted()
    copy.isDirectory && names == copy.list().orEmpty().sorted() && names.all { name -> sameContent(File(source, name), File(copy, name)) }
} else {
    copy.isFile && source.length() == copy.length() &&
        calculateFileContentHash(source.absolutePath) == calculateFileContentHash(copy.absolutePath)
}

/** `.part` copies of moves running now, which the start-up sweep must not delete (QA-BUG-0249). */
private val runningParts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

/** Leftover `.part` copies in the library folder from a move that died: none is in use at app start. */
internal fun sweepStaleParts(libraryFolder: File) {
    libraryFolder.listFiles().orEmpty().filter { file -> file.name.endsWith(".part") && file.absolutePath !in runningParts }.forEach { file -> file.deleteRecursively() }
}
