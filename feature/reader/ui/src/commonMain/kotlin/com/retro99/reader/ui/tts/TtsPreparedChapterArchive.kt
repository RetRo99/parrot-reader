package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.epub.implementation.zip.RandomAccessSource
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.openRandomAccessSource
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.random.Random
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import okio.BufferedSink
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/** What a pack or an unpack produced. */
internal sealed interface PreparedArchiveResult {
    data class Packed(val file: Path, val sizeBytes: Long, val relativePath: String) : PreparedArchiveResult
    data class Installed(val folder: Path, val manifest: PreparedChapterManifest) : PreparedArchiveResult
    data class Rejected(val reason: PreparedArchiveRejection) : PreparedArchiveResult
}

/** What [TtsPreparedChapterArchive.read] made of an archive held in memory. */
internal sealed interface PreparedChapterRead {
    /** [audio]: each `<sentence key>.m4a` entry's bytes, verified against [manifest]. */
    class Verified(val manifest: PreparedChapterManifest, val audio: Map<String, ByteArray>) : PreparedChapterRead
    data class Refused(val reason: PreparedArchiveRejection) : PreparedChapterRead
}

/** Every way an archive can be refused. A rejected archive is never installed. */
internal enum class PreparedArchiveRejection {
    CHAPTER_INCOMPLETE,
    UNREADABLE,
    MANIFEST_NOT_FIRST,
    UNSUPPORTED_VERSION,
    UNSAFE_ENTRY,
    UNLISTED_ENTRY,
    DUPLICATE_ENTRY,
    MISSING_ENTRY,
    SIZE_MISMATCH,
    TOO_LARGE,
    IDENTITY_MISMATCH,
}

/**
 * Who an archive must be for. [DEVICE_BOOK] (Parrot Cloud): this device's `bookId` and `serverId` too.
 * [BOOK_KEY_AND_HREF] (Dropbox): the folder name already proved the book (its file hash), and a local
 * import's `bookId` differs per device, so only the chapter href is compared.
 */
internal enum class PreparedArchiveIdentity { DEVICE_BOOK, BOOK_KEY_AND_HREF }

private const val MANIFEST_NAME = "manifest.json"

/**
 * Every entry gets this time, not the time of packing, so packing the same chapter again
 * gives the same bytes and hash, and the server takes it as the file it already has.
 */
internal const val PACKED_ENTRY_TIME = 1_262_304_000_000L
private val AUDIO_NAME = Regex("[0-9a-f]{64}\\.$PREPARED_AUDIO_EXTENSION")

/**
 * One prepared chapter folder as one file, and back again.
 *
 * The audio is already AAC, so the archive is a *stored* zip: nothing is
 * recompressed and the payload is byte-identical through the round trip. The
 * name carries hashes only -- no title, no href, no text -- and matches the
 * `tts-prepared/<64 hex>/<64 hex>.zip` shape the server constrains
 * `cloud_book_files.relative_path` to.
 *
 * Unpacking trusts nothing. The manifest has to be the first entry, so what is
 * allowed is known before a single byte is written; every later entry has to be
 * a plain `<sentence key>.m4a` name the manifest lists, exactly once, at exactly
 * the length the manifest claims, inside a total the caller bounds. Everything
 * lands in a staging folder beside the target and is moved into place only
 * after all of that passed, so a rejected or truncated archive installs nothing
 * and disturbs nothing already installed. Reading goes through lib/epub's
 * [ZipArchive], the same reader on Android and iPhone.
 */
internal class TtsPreparedChapterArchive(
    private val maxBytes: Long = 64L * 1024 * 1024,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val fileSystem get() = systemFileSystem

    /** Hashes only: the chapter href, then the settings that decide the audio. */
    fun relativePath(chapterHref: String, settings: PreparedVoiceSettings): String =
        "${chapterPathPrefix(chapterHref)}${settingsHash(settings)}.zip"

    /**
     * Everything the cloud holds for one chapter, whatever settings it was made
     * for, is under this prefix. A device cannot read the settings back out of
     * the path -- they are a hash -- so the prefix is how it finds a chapter's
     * audio at all, and full-path equality is how it tells whether that audio
     * matches the settings now selected.
     */
    fun chapterPathPrefix(chapterHref: String): String = "tts-prepared/${chapterHash(chapterHref)}/"

    /** The chapter part of a name: 64 hex, no href in it. */
    fun chapterHash(chapterHref: String): String = hash(chapterHref)

    /** The settings part of a name: 64 hex. */
    fun settingsHash(settings: PreparedVoiceSettings): String = hash(settingsKey(settings))

    /**
     * [forDropbox]: the manifest is written without anything that differs per device or per listen (book id,
     * server id, created and last-used time), so the same audio always packs to the same bytes.
     */
    fun pack(chapterFolder: Path, destination: Path, forDropbox: Boolean = false): PreparedArchiveResult {
        val manifest = readManifest(chapterFolder / MANIFEST_NAME)
            ?: return rejected(PreparedArchiveRejection.UNREADABLE)
        if (manifest.formatVersion != PREPARED_MANIFEST_VERSION) {
            return rejected(PreparedArchiveRejection.UNSUPPORTED_VERSION)
        }
        // A chapter that is still being prepared is never packed or uploaded.
        if (!manifest.complete || manifest.sentences.isEmpty() ||
            manifest.sentences.any { it.durationMs == null }
        ) {
            return rejected(PreparedArchiveRejection.CHAPTER_INCOMPLETE)
        }

        // Duplicate keys share one audio file; ordered positions stay in the manifest.
        val payload = manifest.sentences.distinctBy { it.key }
        for (entry in payload) {
            // Not following links: a symbolic link is not a regular file here.
            val audio = fileSystem.metadataOrNull(chapterFolder / "${entry.key}.$PREPARED_AUDIO_EXTENSION")
            if (audio == null || !audio.isRegularFile || audio.symlinkTarget != null || audio.size != entry.bytes) {
                return rejected(PreparedArchiveRejection.UNREADABLE)
            }
        }

        destination.parent?.let(fileSystem::createDirectories)
        val staging = destination.sibling("${destination.name}.part-${token()}")
        return try {
            val written = if (forDropbox) {
                manifest.copy(bookId = "", serverId = null, createdTimeMs = 0L, lastUsedTimeMs = null)
            } else {
                manifest
            }
            val manifestBytes = json.encodeToString(written).encodeToByteArray()
            fileSystem.write(staging) {
                // The manifest first, so an unpack knows what it is allowed to accept.
                writeStoredZip(
                    listOf<Pair<String, () -> ByteArray>>(MANIFEST_NAME to { manifestBytes }) +
                        payload.map { entry ->
                            val name = "${entry.key}.$PREPARED_AUDIO_EXTENSION"
                            name to { fileSystem.read(chapterFolder / name) { readByteArray() } }
                        },
                )
            }
            fileSystem.atomicMove(staging, destination)
            PreparedArchiveResult.Packed(
                file = destination,
                sizeBytes = fileSystem.metadata(destination).size ?: 0L,
                relativePath = relativePath(manifest.chapterHref, manifest.settings()),
            )
        } catch (_: Exception) {
            rejected(PreparedArchiveRejection.UNREADABLE)
        } finally {
            runCatching { fileSystem.delete(staging, mustExist = false) }
        }
    }

    fun unpack(
        archive: Path,
        expected: PreparedChapterId,
        destination: Path,
        identity: PreparedArchiveIdentity = PreparedArchiveIdentity.DEVICE_BOOK,
    ): PreparedArchiveResult {
        val metadata = fileSystem.metadataOrNull(archive)
        if (metadata == null || !metadata.isRegularFile) return rejected(PreparedArchiveRejection.UNREADABLE)
        // The archive is the uploaded file, so its own length is the bound.
        if ((metadata.size ?: 0L) > maxBytes) return rejected(PreparedArchiveRejection.TOO_LARGE)

        destination.parent?.let(fileSystem::createDirectories)
        val staging = destination.sibling("unpack-${token()}")
        try {
            fileSystem.createDirectory(staging, mustCreate = true)
            val manifest = when (val read = runInline { extractFrom(archive, expected, staging, identity) }) {
                is PreparedArchiveResult.Installed -> read.manifest
                else -> return read
            }
            // Only now does anything already installed get touched.
            if (fileSystem.exists(destination)) fileSystem.deleteRecursively(destination)
            fileSystem.atomicMove(staging, destination)
            return PreparedArchiveResult.Installed(destination, manifest)
        } catch (_: Exception) {
            return rejected(PreparedArchiveRejection.UNREADABLE)
        } finally {
            runCatching { fileSystem.deleteRecursively(staging, mustExist = false) }
        }
    }

    /**
     * The web's unpack (no files there): the same checks as [unpack], on an archive held as
     * [source], with every verified audio file kept in memory by its entry name.
     */
    suspend fun read(
        source: RandomAccessSource,
        expected: PreparedChapterId,
        identity: PreparedArchiveIdentity = PreparedArchiveIdentity.DEVICE_BOOK,
    ): PreparedChapterRead {
        if (source.size > maxBytes) return PreparedChapterRead.Refused(PreparedArchiveRejection.TOO_LARGE)
        val audio = mutableMapOf<String, ByteArray>()
        val result = try {
            extractInto(source, expected, "/".toPath(), identity) { name, bytes -> if (name != MANIFEST_NAME) audio[name] = bytes }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            rejected(PreparedArchiveRejection.UNREADABLE)
        }
        return when (result) {
            is PreparedArchiveResult.Installed -> PreparedChapterRead.Verified(result.manifest, audio)
            is PreparedArchiveResult.Rejected -> PreparedChapterRead.Refused(result.reason)
            is PreparedArchiveResult.Packed -> PreparedChapterRead.Refused(PreparedArchiveRejection.UNREADABLE)
        }
    }

    private suspend fun extractFrom(
        archive: Path,
        expected: PreparedChapterId,
        staging: Path,
        identity: PreparedArchiveIdentity,
    ): PreparedArchiveResult {
        val source = openRandomAccessSource(archive.toString())
            ?: return rejected(PreparedArchiveRejection.UNREADABLE)
        return extractInto(source, expected, staging, identity) { name, bytes -> fileSystem.write(staging / name) { write(bytes) } }
    }

    /** Hands the verified entries to [write]; returns the manifest (as installed in [staging]) or why it was refused. */
    private suspend fun extractInto(
        source: RandomAccessSource,
        expected: PreparedChapterId,
        staging: Path,
        identity: PreparedArchiveIdentity,
        write: (name: String, bytes: ByteArray) -> Unit,
    ): PreparedArchiveResult {
        ZipArchive.open(source).use { zip ->
            var manifest: PreparedChapterManifest? = null
            var expectedAudio: Map<String, Long> = emptyMap()
            val seen = mutableSetOf<String>()
            var total = 0L

            // Directory order, repeated names included, so a duplicate is seen as one.
            for (entry in zip.directoryEntries) {
                val name = entry.name
                // Bit 0: encrypted. Nothing Parrot writes is, so nothing like it is read.
                if (entry.flags and 1 != 0) return rejected(PreparedArchiveRejection.UNREADABLE)
                if (manifest == null) {
                    if (name != MANIFEST_NAME) {
                        return rejected(PreparedArchiveRejection.MANIFEST_NOT_FIRST)
                    }
                    if (entry.uncompressedSize > maxBytes) return rejected(PreparedArchiveRejection.TOO_LARGE)
                    val bytes = zip.read(name, maxBytes) ?: return rejected(PreparedArchiveRejection.UNREADABLE)
                    total += bytes.size
                    val parsed = runCatching {
                        json.decodeFromString<PreparedChapterManifest>(bytes.decodeToString())
                    }.getOrNull()
                        ?: return rejected(PreparedArchiveRejection.UNREADABLE)
                    if (parsed.formatVersion != PREPARED_MANIFEST_VERSION) {
                        return rejected(PreparedArchiveRejection.UNSUPPORTED_VERSION)
                    }
                    val sameBook = identity == PreparedArchiveIdentity.BOOK_KEY_AND_HREF ||
                        (parsed.bookId == expected.bookId && parsed.serverId.orEmpty() == expected.serverId.orEmpty())
                    if (!sameBook || parsed.chapterHref != expected.chapterHref) {
                        return rejected(PreparedArchiveRejection.IDENTITY_MISMATCH)
                    }
                    if (!parsed.complete || parsed.sentences.isEmpty() ||
                        parsed.sentences.any { it.durationMs == null }
                    ) {
                        return rejected(PreparedArchiveRejection.CHAPTER_INCOMPLETE)
                    }
                    if (parsed.sentences.any {
                            !it.key.matches(Regex("[a-f0-9]{64}")) || it.bytes <= 0 ||
                                (it.durationMs ?: 0) <= 0
                        }
                    ) {
                        return rejected(PreparedArchiveRejection.UNREADABLE)
                    }
                    expectedAudio = parsed.sentences.distinctBy { it.key }
                        .associate { "${it.key}.$PREPARED_AUDIO_EXTENSION" to it.bytes }
                    // Re-encoded, not copied: a copy uploaded before F5d may carry priming keys, which older
                    // builds' stores refuse (and delete the chapter over) and an iPhone must not time by.
                    write(MANIFEST_NAME, json.encodeToString(parsed).encodeToByteArray())
                    manifest = parsed
                    continue
                }

                // A plain, hashed file name and nothing else: that alone makes
                // escaping the target folder impossible, path traversal included.
                if (name.contains('/') || name.contains('\\') || !name.matches(AUDIO_NAME)) {
                    return rejected(PreparedArchiveRejection.UNSAFE_ENTRY)
                }
                val size = expectedAudio[name]
                    ?: return rejected(PreparedArchiveRejection.UNLISTED_ENTRY)
                if (!seen.add(name)) return rejected(PreparedArchiveRejection.DUPLICATE_ENTRY)
                if (total + size > maxBytes) return rejected(PreparedArchiveRejection.TOO_LARGE)
                // Checked before reading, so a lying header cannot make it allocate more.
                if (entry.uncompressedSize != size) return rejected(PreparedArchiveRejection.SIZE_MISMATCH)
                val bytes = zip.read(name, maxBytes) ?: return rejected(PreparedArchiveRejection.UNREADABLE)
                if (bytes.size.toLong() != size) return rejected(PreparedArchiveRejection.SIZE_MISMATCH)
                write(name, bytes)
                total += size
            }

            val complete = manifest ?: return rejected(PreparedArchiveRejection.UNREADABLE)
            if (seen != expectedAudio.keys) return rejected(PreparedArchiveRejection.MISSING_ENTRY)
            return PreparedArchiveResult.Installed(staging, complete)
        }
    }

    private fun readManifest(file: Path): PreparedChapterManifest? = runCatching {
        val metadata = fileSystem.metadata(file)
        require(metadata.isRegularFile && metadata.symlinkTarget == null && (metadata.size ?: 0L) in 1..8_388_608)
        json.decodeFromString<PreparedChapterManifest>(fileSystem.read(file) { readUtf8() })
    }.getOrNull()

    private fun rejected(reason: PreparedArchiveRejection) = PreparedArchiveResult.Rejected(reason)

    /** Lengths prefix every part, so no voice id can impersonate a delimiter. */
    private fun settingsKey(settings: PreparedVoiceSettings): String {
        val voice = settings.voiceId.orEmpty()
        val model = settings.modelVersion.orEmpty()
        return "${voice.length}:$voice${model.length}:$model" +
            "${(settings.rate * 100).toInt()}|${(settings.pitch * 100).toInt()}" +
            // RA-62: only a non-English Supertonic chapter has a language, so every other path is unchanged.
            settings.language?.let { language -> "|l$language" }.orEmpty() +
            // Version 2 kept the bare key; later versions get their own cloud path (RA-18).
            "|v$PREPARED_MANIFEST_VERSION"
    }

    private fun PreparedChapterManifest.settings() =
        PreparedVoiceSettings(voiceId, modelVersion, rate, pitch, language)

    private fun token() = Random.nextLong().toULong().toString(16)

    private fun hash(value: String) = value.encodeUtf8().sha256().hex()
}

private fun Path.sibling(name: String): Path = parent?.div(name) ?: name.toPath()

// shortcut: files on Android and iPhone are read without ever suspending, so the zip reader
// runs inline here and unpack stays callable under a lock; make unpack suspend if that changes.
internal fun <T> runInline(block: suspend () -> T): T {
    var outcome: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { outcome = it })
    return checkNotNull(outcome) { "The zip source suspended" }.getOrThrow()
}

/**
 * A stored (uncompressed) zip of [entries], in order, duplicates included. Its bytes match
 * what `java.util.zip.ZipOutputStream` wrote for the same entries before this was shared, so a
 * chapter packed again on Android keeps the hash the server already has. Each entry's bytes
 * are read only when it is written.
 */
internal fun BufferedSink.writeStoredZip(entries: List<Pair<String, () -> ByteArray>>) {
    val time = dosTime(PACKED_ENTRY_TIME)
    class Written(val name: ByteArray, val crc: Int, val size: Int, val offset: Long)
    val written = ArrayList<Written>()
    var offset = 0L
    fun header(signature: Int, entry: Written, central: Boolean) {
        writeIntLe(signature)
        if (central) writeShortLe(10) // version made by
        writeShortLe(10) // version needed: stored
        writeShortLe(0x800) // names are UTF-8
        writeShortLe(0) // method: stored
        writeIntLe(time)
        writeIntLe(entry.crc)
        writeIntLe(entry.size)
        writeIntLe(entry.size)
        writeShortLe(entry.name.size)
        writeShortLe(0) // extra length
        if (central) {
            writeShortLe(0) // comment length
            writeShortLe(0) // disk
            writeShortLe(0) // internal attributes
            writeIntLe(0) // external attributes
            writeIntLe(entry.offset.toInt())
        }
        write(entry.name)
    }
    for ((name, bytesOf) in entries) {
        val bytes = bytesOf()
        val entry = Written(name.encodeToByteArray(), crc32(bytes), bytes.size, offset)
        header(0x04034b50, entry, central = false)
        write(bytes)
        written += entry
        offset += 30 + entry.name.size + bytes.size
    }
    val directoryStart = offset
    written.forEach { header(0x02014b50, it, central = true) }
    val directorySize = written.sumOf { 46L + it.name.size }
    writeIntLe(0x06054b50)
    writeShortLe(0)
    writeShortLe(0)
    writeShortLe(written.size)
    writeShortLe(written.size)
    writeIntLe(directorySize.toInt())
    writeIntLe(directoryStart.toInt())
    writeShortLe(0) // comment length
}

/** MS-DOS date and time in the device's zone, as `ZipEntry.setTime` stores it. */
private fun dosTime(epochMillis: Long): Int {
    val local = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.currentSystemDefault())
    return ((local.year - 1980) shl 25) or ((local.month.ordinal + 1) shl 21) or (local.day shl 16) or
        (local.hour shl 11) or (local.minute shl 5) or (local.second shr 1)
}

private val CRC_TABLE = IntArray(256) { index ->
    var c = index
    repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
    c
}

internal fun crc32(bytes: ByteArray): Int {
    var crc = -1
    for (byte in bytes) crc = CRC_TABLE[(crc xor byte.toInt()) and 0xFF] xor (crc ushr 8)
    return crc.inv()
}
