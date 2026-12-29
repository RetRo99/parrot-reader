package com.retro99.dictionary

import com.retro99.base.file.systemFileSystem
import com.retro99.dictionary.resources.Res
import com.retro99.packs.PackFile
import com.retro99.packs.discardObsoletePackFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.HashingSink
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Source
import okio.buffer
import okio.use

internal const val ANDROID_ASSET_URI_PREFIX = "file:///android_asset/"

internal fun androidAssetPath(uri: String): String? =
    uri.takeIf { it.startsWith(ANDROID_ASSET_URI_PREFIX) }?.removePrefix(ANDROID_ASSET_URI_PREFIX)

/** Streams [source] to [destination] via a temporary file, verifying size and SHA-256 without buffering it in memory. */
internal fun streamVerifiedFile(
    source: Source,
    destination: Path,
    size: Long,
    sha256: String,
    fs: FileSystem = systemFileSystem,
) {
    val directory = destination.parent
    if (directory != null) fs.createDirectories(directory)
    val temporary = if (directory != null) directory / "${destination.name}.tmp" else "${destination.name}.tmp".toPath()
    try {
        val copied: Long
        val digest: String
        source.buffer().use { input ->
            HashingSink.sha256(fs.sink(temporary)).use { hashing ->
                hashing.buffer().use { output ->
                    copied = output.writeAll(input)
                }
                digest = hashing.hash.hex()
            }
        }
        check(copied == size && digest == sha256) {
            "The included dictionary is invalid. Reinstall the app."
        }
        fs.atomicMove(temporary, destination)
    } finally {
        fs.delete(temporary, mustExist = false)
    }
}

internal suspend fun readBundledDictionary() = Res.readBytes("files/english.sqlite")

/** SQLite needs a real file. Materialise the app resource atomically, without HTTP. */
internal class BundledDictionaryPack(
    private val root: Path,
    private val availableBytes: () -> Long,
    private val file: PackFile = ENGLISH_PACK.files.single(),
    private val readBytes: suspend () -> ByteArray = ::readBundledDictionary,
    private val fs: FileSystem = systemFileSystem,
    private val install: suspend (Path, PackFile) -> Boolean = { _, _ -> false },
    private val discardDownloads: (Set<String>) -> Boolean = { true },
) {
    private var pruned = false

    fun discardObsolete() {
        if (pruned) return
        val files = setOf(file.path, "${file.path}.tmp", "${file.path}.part",
            "${file.path}-journal", "${file.path}-wal", "${file.path}-shm")
        try {
            fs.discardObsoletePackFiles(root / "bundled-dictionary", files, ::obsoleteDictionaryVersion)
            pruned = discardDownloads(files)
        } catch (_: IOException) { /* Retry on the next reader access. */ }
    }

    suspend fun file(): Path = withContext(Dispatchers.IO) {
        val directory = root / "bundled-dictionary" / ENGLISH_PACK.version
        val destination = directory / file.path
        if (fs.metadataOrNull(destination)?.size != file.size) {
            val required = file.size + 4 * 1024 * 1024
            if (availableBytes() < required) {
                discardObsolete()
                check(availableBytes() >= required) { "Not enough storage. Free some space to open the included dictionary." }
            }
            if (!install(destination, file)) {
                val bytes = readBytes()
                check(bytes.size.toLong() == file.size && bytes.toByteString().sha256().hex() == file.sha256) {
                    "The included dictionary is invalid. Reinstall the app."
                }
                fs.createDirectories(directory)
                val temporary = directory / "${file.path}.tmp"
                try {
                    fs.write(temporary) { write(bytes) }
                    fs.atomicMove(temporary, destination)
                } finally { fs.delete(temporary, mustExist = false) }
            }
        }
        discardObsolete()
        destination
    }
}
