package com.retro99.reader.data.source

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.getOrElse
import com.retro99.base.file.encodeFileNameSegment
import com.retro99.base.file.sha256Hex
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.AUDIOBOOK_CONTENT_HASH_ALGORITHM
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.source.ImportedAudioTrack
import com.retro99.books.data.trackListHash
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.openRandomAccessSource
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import okio.FileSystem
import okio.HashingSink
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import retro99.network.api.NetworkClient

/** A platform's way to fetch one file outside Parrot's own client (iPhone's background session); false when it did not. */
internal typealias BackgroundDownload = suspend (
    url: String,
    destinationPath: String,
    onProgress: suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
) -> Boolean

/** What a finished download hashes to: the library's [algorithm] and [hash] of the bytes written, [size] their count. */
internal class DownloadedFingerprint(val algorithm: String, val hash: String, val size: Long)

/** The hash and size of one finished file, filled in by [EbookFiles.download]; null until the file is whole. */
internal class WrittenFile {
    var hash: String? = null
    var size = 0L
}

/**
 * Where a server download is saved and under which name, on Android and iPhone alike. The names
 * are stored in the database, so they never change: `<id>_<type>.<kind>` for one file (`.epub`
 * unless its bytes say PDF or comic), `<id>_<type>/01`, `02`… for a multi-file download.
 */
internal class EbookFiles(
    private val fileSystem: FileSystem,
    private val ebooksRoot: () -> Path,
    // FileSystem.openZip: okio has it on Android and iPhone, not in the browser.
    private val openZip: (Path) -> FileSystem,
    private val backgroundDownload: BackgroundDownload? = null,
) {

    private val ebooksDir: Path
        get() = ebooksRoot().also { fileSystem.createDirectories(it) }

    // One unpack at a time, so opening a book and finishing its download cannot unpack together.
    private val unpackLock = SynchronizedObject()

    suspend fun downloadEbook(
        ebookFilePath: String,
        bookUuid: String,
        bookType: BookType,
        networkClient: NetworkClient,
        onFingerprint: (suspend (DownloadedFingerprint) -> Unit)? = null,
    ): AppResult<String> = downloadEbookWithProgress(ebookFilePath, bookUuid, bookType, networkClient, onFingerprint, null)

    suspend fun downloadEbookWithProgress(
        ebookFilePath: String,
        bookUuid: String,
        bookType: BookType,
        networkClient: NetworkClient,
        onFingerprint: (suspend (DownloadedFingerprint) -> Unit)? = null,
        onProgress: (suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit)?,
    ): AppResult<String> = withContext(Dispatchers.IO) {
        // Only when the caller wants a fingerprint: nothing is hashed otherwise.
        val tracks = if (onFingerprint != null && bookType == BookType.AUDIOBOOK) mutableListOf<ImportedAudioTrack>() else null
        val written = onFingerprint?.let { WrittenFile() }
        val result = if (ebookFilePath.isMultiFileDownload()) {
            downloadMultipleFiles(ebookFilePath, bookUuid, bookType, networkClient, onProgress, tracks, written != null)
        } else {
            val localFile = ebooksDir / getSingleFileName(bookUuid, bookType)
            download(networkClient, ebookFilePath, localFile, onProgress, written)
                .unpackedIfAudiobook(bookUuid, bookType, tracks, written, ebookFilePath.extensionHint())
                .namedByKind(bookUuid, bookType)
        }
        if (result.isOk && onFingerprint != null) {
            fingerprintOf(tracks, written)?.let { fingerprint ->
                try {
                    onFingerprint(fingerprint)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The book is downloaded; its fingerprint is taken again at the next download.
                }
            }
        }
        result
    }

    /** An audiobook is named by its track list, anything else by the one file's bytes. Null when nothing was hashed. */
    private fun fingerprintOf(tracks: List<ImportedAudioTrack>?, written: WrittenFile?): DownloadedFingerprint? = when {
        !tracks.isNullOrEmpty() -> DownloadedFingerprint(AUDIOBOOK_CONTENT_HASH_ALGORITHM, trackListHash(tracks), tracks.sumOf { it.sizeBytes })
        tracks == null && written?.hash != null -> DownloadedFingerprint(CONTENT_HASH_ALGORITHM, written.hash!!, written.size)
        else -> null
    }

    fun getCachedEbookPath(bookUuid: String, bookType: BookType): String? {
        val multiFileDir = ebooksDir / getDirectoryName(bookUuid, bookType)
        if (multiFileDir.isNonEmptyDirectory()) return multiFileDir.toString()
        val singleFile = existingSingleFile(bookUuid, bookType) ?: return null
        // An audiobook saved as one file before tracks were unpacked: unpack it now.
        return if (bookType == BookType.AUDIOBOOK) unpackAudiobook(bookUuid) else singleFile.toString()
    }

    fun isEbookCached(bookUuid: String, bookType: BookType): Boolean =
        (ebooksDir / getDirectoryName(bookUuid, bookType)).isNonEmptyDirectory() ||
            existingSingleFile(bookUuid, bookType) != null

    fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean {
        val dirName = getDirectoryName(bookUuid, bookType)
        fileSystem.deleteRecursively(ebooksDir / (dirName + UNPACKING_SUFFIX), mustExist = false)
        fileSystem.deleteRecursively(ebooksDir / (dirName + PARTIAL_SUFFIX), mustExist = false)
        val dirDeleted = runCatching { fileSystem.deleteRecursively(ebooksDir / dirName, mustExist = false) }.isSuccess
        val singleDeleted = BookKind.entries.all { kind ->
            runCatching { fileSystem.delete(ebooksDir / getSingleFileName(bookUuid, bookType, kind), mustExist = false) }.isSuccess
        }
        return dirDeleted && singleDeleted
    }

    private fun Path.isNonEmptyDirectory(): Boolean =
        fileSystem.metadataOrNull(this)?.isDirectory == true && fileSystem.listOrNull(this)?.isNotEmpty() == true

    private fun AppResult<String>.unpackedIfAudiobook(
        bookUuid: String,
        bookType: BookType,
        trackHashes: MutableList<ImportedAudioTrack>?,
        written: WrittenFile?,
        extension: String?,
    ): AppResult<String> {
        if (isErr || bookType != BookType.AUDIOBOOK) return this
        val tracks = unpackAudiobook(bookUuid, trackHashes, written, extension)
            ?: return Err(AppError.UnknownError(IOException("Audiobook download could not be unpacked")))
                .also { fileSystem.delete(ebooksDir / getSingleFileName(bookUuid, BookType.AUDIOBOOK), mustExist = false) }
        return Ok(tracks)
    }

    /**
     * A downloaded PDF or comic gets its own extension, from its bytes: Readium will not open a PDF
     * named `.epub`. An EPUB, or anything unknown, keeps the `.epub` name it always had.
     */
    private fun AppResult<String>.namedByKind(bookUuid: String, bookType: BookType): AppResult<String> {
        if (bookType == BookType.AUDIOBOOK) return this
        val downloaded = getOrElse { return this }.toPath()
        val kind = detectKind(downloaded)?.takeIf { it != BookKind.EPUB } ?: return this
        val named = ebooksDir / getSingleFileName(bookUuid, bookType, kind)
        try {
            fileSystem.atomicMove(downloaded, named)
        } catch (_: IOException) {
            return Err(AppError.UnknownError(IOException("Downloaded ${kind.value} could not be named")))
        }
        return Ok(named.toString())
    }

    /** The one-file download under whichever kind's name it was saved. */
    private fun existingSingleFile(bookUuid: String, bookType: BookType): Path? =
        BookKind.entries.map { kind -> ebooksDir / getSingleFileName(bookUuid, bookType, kind) }.firstOrNull(fileSystem::exists)

    /** The audiobook's track folder, unpacked from its one-file download if needed; null if that fails. */
    private fun unpackAudiobook(
        bookUuid: String,
        trackHashes: MutableList<ImportedAudioTrack>? = null,
        written: WrittenFile? = null,
        extension: String? = null,
    ): String? = synchronized(unpackLock) {
        val dir = ebooksDir / getDirectoryName(bookUuid, BookType.AUDIOBOOK)
        val singleFile = ebooksDir / getSingleFileName(bookUuid, BookType.AUDIOBOOK)
        when {
            !fileSystem.exists(singleFile) && fileSystem.listOrNull(dir)?.isNotEmpty() == true -> dir.toString()
            unpackAudiobookArchive(singleFile, dir, trackHashes, written, extension) -> dir.toString()
            else -> null
        }
    }

    /** Downloads beside [localFile] and moves it into place only when whole, so a failed or cancelled download is never taken as cached. */
    private suspend fun download(
        networkClient: NetworkClient,
        ebookFilePath: String,
        localFile: Path,
        onProgress: (suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit)?,
        written: WrittenFile? = null,
    ): AppResult<String> {
        val (path, requested) = ebookFilePath.parseDownloadPath()
        val queryParams = requested - EXTENSION_HINT // the hint is Parrot's own, not a parameter of the server's request
        val tap = written?.let { HashingDownloadTap() }
        val partial = localFile.parent!! / (localFile.name + PARTIAL_SUFFIX)
        val destination = partial.toString()
        try {
            // The system moves a finished background download into place in one step, even after a
            // relaunch (when nothing here would move a .part), so it goes to the final name.
            val backgroundFinished = backgroundDownload?.let { download ->
                val request = networkClient.downloadRequest(path) { queryParams.forEach { (k, v) -> k to v } }
                // iOS background sessions follow redirects without consulting the redirect delegate.
                request != null && request.headers.isEmpty() &&
                    download(request.url, localFile.toString(), onProgress ?: { _, _ -> })
            } ?: false
            if (backgroundFinished) {
                // The system wrote it: hash the finished file.
                written?.let { it.hash = fileSystem.sha256Hex(localFile); it.size = fileSystem.metadata(localFile).size ?: 0L }
                return Ok(localFile.toString())
            }
            val result = if (onProgress == null) {
                networkClient.downloadFileToPath(
                    path = path,
                    destinationPath = destination,
                    queryBuilder = { queryParams.forEach { (k, v) -> k to v } },
                    tap = tap,
                )
            } else {
                networkClient.downloadFileToPathWithProgress(
                    path = path,
                    destinationPath = destination,
                    onProgress = onProgress,
                    queryBuilder = { queryParams.forEach { (k, v) -> k to v } },
                    tap = tap,
                )
            }
            if (result.isErr) return result
            if (written != null && tap != null) {
                // A tap that saw every byte of the file is the file's hash; any other count (an engine that
                // ignored the tap) is not to be trusted, so the finished file is hashed instead.
                written.size = fileSystem.metadata(partial).size ?: 0L
                written.hash = if (tap.size == written.size) tap.hash() else fileSystem.sha256Hex(partial)
            }
            fileSystem.atomicMove(partial, localFile)
            return Ok(localFile.toString())
        } catch (e: IOException) {
            return Err(AppError.UnknownError(e))
        } finally {
            fileSystem.delete(partial, mustExist = false)
        }
    }

    private suspend fun downloadMultipleFiles(
        ebookFilePath: String,
        bookUuid: String,
        bookType: BookType,
        networkClient: NetworkClient,
        onProgress: (suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit)?,
        trackHashes: MutableList<ImportedAudioTrack>?,
        hash: Boolean,
    ): AppResult<String> {
        val paths = ebookFilePath.multiFilePaths()
        val targetDir = ebooksDir / getDirectoryName(bookUuid, bookType)
        // Tracks go to a staging folder first: a folder with some tracks would count as cached.
        // A crashed run's folder is cleared, so none of its extra tracks move in.
        val staging = (ebooksDir / (targetDir.name + PARTIAL_SUFFIX)).also {
            fileSystem.deleteRecursively(it, mustExist = false)
            fileSystem.createDirectories(it)
        }
        try {
            for ((index, path) in paths.withIndex()) {
                onProgress?.invoke(index.toLong(), paths.size.toLong())
                // Per-track progress is the track count, not bytes.
                val track = if (hash) WrittenFile() else null
                // Saved with the extension the server names for the file (when it does), as an import of the same tracks is.
                val extension = path.extensionHint().orEmpty()
                val result = download(networkClient, path, staging / (formatFileIndex(index) + extension.withDot()), onProgress?.let { NO_PROGRESS }, track)
                if (result.isErr) return result
                track?.hash?.let { trackHashes?.add(ImportedAudioTrack("", extension, track.size, it)) }
            }
            fileSystem.deleteRecursively(targetDir, mustExist = false)
            fileSystem.atomicMove(staging, targetDir)
            // A track whose hash could not be taken leaves the list short: no fingerprint rather than a wrong one.
            if (trackHashes != null && trackHashes.size != paths.size) trackHashes.clear()
        } catch (e: IOException) {
            return Err(AppError.UnknownError(e))
        } finally {
            fileSystem.deleteRecursively(staging, mustExist = false)
        }
        onProgress?.invoke(paths.size.toLong(), paths.size.toLong())
        return Ok(targetDir.toString())
    }

    /**
     * Turns a one-file audiobook download into [target], a folder of tracks named `01.<ext>`,
     * `02.<ext>`… in the zip's entry order (Storyteller's track order). A file that is not a zip is
     * one bare track and becomes `01` (`01.<ext>` when [extension] says what it is). Each entry is streamed to disk. [source] is deleted once it worked;
     * on failure it stays (the book stays downloaded) and nothing is left in [target]'s place. Returns whether it worked.
     */
    fun unpackAudiobookArchive(
        source: Path,
        target: Path,
        trackHashes: MutableList<ImportedAudioTrack>? = null,
        written: WrittenFile? = null,
        extension: String? = null,
    ): Boolean {
        val staging = target.parent!! / (target.name + UNPACKING_SUFFIX)
        val bareTrack = formatFileIndex(0) + extension.orEmpty().withDot()
        fileSystem.deleteRecursively(staging, mustExist = false)
        var unpacked = try {
            fileSystem.createDirectories(staging)
            if (isZip(source)) {
                extractAudioEntries(source, staging, trackHashes)
            } else {
                fileSystem.atomicMove(source, staging / bareTrack)
                // One bare track: its bytes are the download's.
                written?.hash?.let { trackHashes?.add(ImportedAudioTrack("", extension.orEmpty(), written.size, it)) }
                true
            }
        } catch (_: Exception) {
            false
        }
        if (unpacked) {
            fileSystem.deleteRecursively(target, mustExist = false)
            unpacked = runCatching { fileSystem.atomicMove(staging, target) }.isSuccess
        }
        // A bare track already moved into staging goes back, so a failure keeps the download.
        if (!unpacked && !fileSystem.exists(source)) runCatching { fileSystem.atomicMove(staging / bareTrack, source) }
        fileSystem.deleteRecursively(staging, mustExist = false)
        if (unpacked) fileSystem.delete(source, mustExist = false)
        return unpacked
    }

    /** The file's kind from its content (BookKind.detect); null when it cannot be read or is none. */
    private fun detectKind(file: Path): BookKind? = try {
        val header = fileSystem.read(file) { readByteArray(minOf(BookKind.HEADER_BYTES.toLong(), fileSystem.metadata(file).size ?: 0L)) }
        BookKind.detect(header, if (isZip(file)) zipEntryNames(file) else null)
    } catch (_: Exception) {
        null
    }

    private fun isZip(file: Path): Boolean = fileSystem.read(file) {
        request(2) && readByte() == 'P'.code.toByte() && readByte() == 'K'.code.toByte()
    }

    // In directory order, with the names as written: okio's zip file system sorts and resolves them.
    private fun zipEntryNames(file: Path): List<String> = runBlocking {
        val source = openRandomAccessSource(file.toString()) ?: throw IOException("Cannot open $file")
        ZipArchive.open(source).use { zip -> zip.directoryEntries.map { it.name } }
    }

    // Streamed through okio's zip file system, which takes sizes from the central directory:
    // Storyteller's zips are STORED entries with data descriptors and zero local sizes.
    private fun extractAudioEntries(source: Path, dir: Path, trackHashes: MutableList<ImportedAudioTrack>?): Boolean {
        val names = zipEntryNames(source)
        if (names.any { name -> name.isUnsafeEntryName() }) return false
        val audio = names.filter { name ->
            !name.endsWith("/") && name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS
        }
        val zip = openZip(source)
        audio.forEachIndexed { index, name ->
            val extension = name.substringAfterLast('.').lowercase()
            zip.source(ZIP_ROOT / name).use { input ->
                val hashing = HashingSink.sha256(fileSystem.sink(dir / "${formatFileIndex(index)}.$extension"))
                val size = hashing.buffer().use { output -> output.writeAll(input) }
                trackHashes?.add(ImportedAudioTrack("", extension, size, hashing.hash.hex()))
            }
        }
        return audio.isNotEmpty()
    }

    // Server ids: encode so they cannot traverse or collide; safe ids keep
    // their existing cache names.
    private fun getSingleFileName(bookUuid: String, bookType: BookType, kind: BookKind = BookKind.EPUB): String =
        "${bookUuid.encodeFileNameSegment()}_${bookType.value}.${kind.value}"

    private fun getDirectoryName(bookUuid: String, bookType: BookType): String =
        "${bookUuid.encodeFileNameSegment()}_${bookType.value}"
}

private const val UNPACKING_SUFFIX = ".unpacking"

private const val PARTIAL_SUFFIX = ".part"

private val ZIP_ROOT = "/".toPath()

private val NO_PROGRESS: suspend (Long, Long?) -> Unit = { _, _ -> }

/**
 * The audio extension an Audiobookshelf download path carries (`/api/items/<id>/file/<ino>?ext=mp3`): the server's own file
 * name or mime type, put there by its mapper. Null when the path names none, or something that is no extension.
 */
private fun String.extensionHint(): String? =
    parseDownloadPath().queryParams[EXTENSION_HINT]?.lowercase()?.takeIf { hint -> hint.length in 1..5 && hint.all { c -> c in 'a'..'z' || c in '0'..'9' } }

private fun String.withDot(): String = if (isEmpty()) "" else ".$this"

private const val EXTENSION_HINT = "ext"

private fun formatFileIndex(index: Int): String =
    (index + 1).toString().padStart(2, '0')

// What Storyteller counts as audio (its server's audio extension list).
private val AUDIO_EXTENSIONS = setOf(
    "mp3", "aac", "mp4", "m4a", "m4b", "opus", "ogg", "oga", "mogg", "wav", "aiff", "flac", "alac", "weba",
)

private fun String.isUnsafeEntryName(): Boolean =
    startsWith("/") || startsWith("\\") || split('/', '\\').any { segment -> segment == ".." }
