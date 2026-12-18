package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use
import kotlin.random.Random

// The engine classes take okio paths; these give the tests plain file idioms in common code.
private val fileSystem get() = systemFileSystem

internal fun createTestDirectory(prefix: String): Path {
    val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "$prefix-${Random.nextLong().toULong()}"
    fileSystem.createDirectories(directory)
    return directory
}

internal fun Path.deleteTestTree() = fileSystem.deleteRecursively(this, mustExist = false)

internal fun Path.writeBytes(bytes: ByteArray) {
    parent?.let { fileSystem.createDirectories(it) }
    fileSystem.sink(this).buffer().use { it.write(bytes) }
}

internal fun Path.readBytes(): ByteArray = fileSystem.source(this).buffer().use { it.readByteArray() }

internal fun Path.lastModified(): Long = fileSystem.metadata(this).lastModifiedAtMillis ?: 0L

/** As java.io.File.copyTo. */
internal fun Path.copyTo(target: Path, overwrite: Boolean = false): Path {
    if (!overwrite) check(!fileSystem.exists(target)) { "$target exists" }
    target.parent?.let { fileSystem.createDirectories(it) }
    fileSystem.copy(this, target)
    return target
}

internal fun Path.listNames(): List<String> = fileSystem.list(this).map { it.name }

internal val Path.extension: String get() = name.substringAfterLast('.', "")

internal fun Int.littleEndianInt(): ByteArray = ByteArray(4) { (this ushr (8 * it)).toByte() }

internal fun ByteArray.readLittleEndianInt(offset: Int): Int =
    (0 until 4).sumOf { (this[offset + it].toInt() and 0xFF) shl (8 * it) }

/** The prepared store with test defaults: a clock, and a disk that always has room unless a test says otherwise. */
internal fun testPreparedStore(
    root: Path,
    now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    publish: (Path, Path) -> Unit = { staging, destination -> systemFileSystem.atomicMove(staging, destination) },
    automaticBudgetBytes: Long = 256L * 1024 * 1024,
    totalBudgetBytes: Long = 1024L * 1024 * 1024,
    usableBytes: () -> Long = { Long.MAX_VALUE },
) = TtsPreparedStore(root, usableBytes, now, publish, automaticBudgetBytes, totalBudgetBytes)
