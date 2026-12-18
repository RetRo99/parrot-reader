package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.FileNotFoundException
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random

/**
 * Resolves [relativePath] under this directory and fails if the canonical result
 * escapes it, so no manifest value can redirect a write, link or delete.
 */
internal fun Path.resolveInside(relativePath: String): Path {
    val base = canonicalOrMissing()
    // Like java.io.File(parent, child): an absolute child stays under the parent.
    val resolved = (base / relativePath.trimStart('/')).canonicalOrMissing()
    if (!resolved.toString().startsWith(base.toString() + Path.DIRECTORY_SEPARATOR)) {
        throw IOException("Path escapes $base: $relativePath")
    }
    return resolved
}

/**
 * Returns [anchor]/[segments] when no component below [anchor] is a symlink,
 * else null, so a planted link cannot become the trusted base directory.
 */
internal fun trustedDirectory(anchor: Path, vararg segments: String): Path? {
    val expected = segments.fold(anchor.canonicalOrMissing()) { parent, name -> parent / name }
    return expected.takeIf { directory -> directory.canonicalOrMissing() == directory }
}

/** Removes the tree; symlinks are removed, never followed. */
internal fun Path.deleteRecursivelyNoFollow(): Boolean = try {
    systemFileSystem.deleteRecursively(this, mustExist = false)
    true
} catch (error: IOException) {
    false
}

/**
 * As java.io.File.canonicalFile: dots collapsed first, then links resolved in the longest
 * part that exists, and the missing rest appended. okio's canonicalize needs the whole path.
 */
internal fun Path.canonicalOrMissing(): Path {
    val normalized = toString().toPath(normalize = true)
    val missing = ArrayDeque<String>()
    var existing: Path? = normalized
    while (existing != null) {
        try {
            return missing.fold(systemFileSystem.canonicalize(existing)) { parent, name -> parent / name }
        } catch (_: FileNotFoundException) {
            missing.addFirst(existing.name)
            existing = existing.parent
        }
    }
    return normalized
}

/** As java.io.File.isFile() && length() > 0. */
internal fun Path.isNonEmptyFile(): Boolean =
    systemFileSystem.metadataOrNull(this)?.let { metadata -> metadata.isRegularFile && (metadata.size ?: 0L) > 0L } == true

/** As java.io.File.exists() && length() > 0. */
internal fun Path.existsNonEmpty(): Boolean =
    systemFileSystem.metadataOrNull(this)?.let { metadata -> (metadata.size ?: 0L) > 0L } == true

/** As java.io.File.delete(): false instead of an exception. */
internal fun Path.deleteQuietly(): Boolean = try {
    systemFileSystem.delete(this, mustExist = true)
    true
} catch (_: IOException) {
    false
}

/** As java.io.File.createTempFile: a new, empty file with a name no other file has. */
internal fun createTempFile(prefix: String, suffix: String, directory: Path): Path {
    while (true) {
        val candidate = directory / "$prefix${Random.nextLong().toULong()}$suffix"
        try {
            systemFileSystem.write(candidate, mustCreate = true) {}
            return candidate
        } catch (error: IOException) {
            if (!systemFileSystem.exists(candidate)) throw error
        }
    }
}

// java.io.File's checks on okio, for the prepared-audio store and its queues. Metadata is read
// without following links, so a link is never mistaken for what it points at.

/** As java.nio.file.Files.isSymbolicLink. */
internal fun Path.isSymlink(): Boolean = systemFileSystem.metadataOrNull(this)?.symlinkTarget != null

/** As java.io.File.isDirectory(). */
internal fun Path.isDirectory(): Boolean = systemFileSystem.metadataOrNull(this)?.isDirectory == true

/** As java.io.File.isFile(). */
internal fun Path.isFile(): Boolean = systemFileSystem.metadataOrNull(this)?.isRegularFile == true

/** As java.io.File.exists(). */
internal fun Path.exists(): Boolean = systemFileSystem.metadataOrNull(this) != null

/** As java.io.File.length(): 0 when missing. */
internal fun Path.length(): Long = systemFileSystem.metadataOrNull(this)?.size ?: 0L

/** As java.io.File.listFiles(): null when this is not a directory that can be read. */
internal fun Path.listFiles(): List<Path>? = systemFileSystem.listOrNull(this)

/** As java.io.File.mkdirs(): true only when it made the directory. */
internal fun Path.mkdirs(): Boolean {
    if (exists()) return false
    return try {
        systemFileSystem.createDirectories(this)
        isDirectory()
    } catch (_: IOException) {
        false
    }
}

/** As java.io.File.deleteRecursively(), which reports failure instead of throwing. */
internal fun Path.deleteRecursively(): Boolean = deleteRecursivelyNoFollow()

internal fun Path.readText(): String = systemFileSystem.read(this) { readUtf8() }

internal fun Path.writeText(text: String) = systemFileSystem.write(this) { writeUtf8(text) }
