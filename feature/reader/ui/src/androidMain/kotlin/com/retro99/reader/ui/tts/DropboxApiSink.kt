package com.retro99.reader.ui.tts

import com.retro99.server.dropbox.DropboxEntry
import com.retro99.server.dropbox.DropboxException
import kotlin.coroutines.cancellation.CancellationException
import okio.buffer
import okio.use

/**
 * [DropboxPreparedSink] over Dropbox calls, which arrive as functions so the mapping is testable
 * without a network. Answers are conservative: "absent" only when the parent folder was listed and
 * does not hold the name (DropboxApi maps unknown error tags to PathNotFound, so the error alone proves
 * nothing); anything else that goes wrong is [DropboxPreparedFolder.Unavailable].
 */
internal class DropboxApiSink(
    /** Every entry directly inside [path] (all pages); `""` is Dropbox's root. Throws [DropboxException]. */
    private val listAll: suspend (path: String) -> List<DropboxEntry>,
    private val readRange: suspend (path: String, first: Long, last: Long) -> ByteArray,
    /** One upload that replaces the file, through `DropboxLibraries.writing` so missing_scope is recorded. */
    private val upload: suspend (path: String, bytes: ByteArray) -> Unit,
    /** One delete, through `DropboxLibraries.writing`. */
    private val remove: suspend (path: String) -> Unit,
    /** The whole file into a sink (flushed, not closed), through `DropboxLibraries.reading`. */
    private val download: suspend (path: String, out: okio.BufferedSink, maxBytes: Long) -> Long = { _, _, _ -> throw UnsupportedOperationException() },
) : DropboxPreparedSink, DropboxPreparedSource {
    private val sizes = mutableMapOf<String, Long>()

    override suspend fun list(folder: String): DropboxPreparedFolder = try {
        val files = listAll(folder)
            .filter { it.kind == DropboxEntry.Kind.File && it.pathLower != null }
            .map { DropboxListedFile(checkNotNull(it.pathLower), it.size ?: 0L, it.contentHash) }
        files.forEach { sizes[it.path.lowercase()] = it.size }
        DropboxPreparedFolder.Found(files)
    } catch (_: DropboxException.PathNotFound) {
        if (verifiedAbsent(folder)) DropboxPreparedFolder.Absent else DropboxPreparedFolder.Unavailable
    } catch (_: DropboxException.ReconnectRequired) {
        DropboxPreparedFolder.NotConnected
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        DropboxPreparedFolder.Unavailable
    }

    private suspend fun verifiedAbsent(path: String): Boolean {
        val name = path.substringAfterLast('/').lowercase()
        if (name.isEmpty()) return false
        val parent = path.substringBeforeLast('/', "")
        return try {
            listAll(parent).none { it.name?.lowercase() == name }
        } catch (_: DropboxException.PathNotFound) {
            verifiedAbsent(parent)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    /** Never says Absent: a read that failed says nothing about the file. Needs the size from the last listing. */
    override suspend fun readSidecar(path: String): DropboxSidecarRead {
        val size = sizes[path.lowercase()]?.takeIf { it in 1..MAX_SIDECAR_BYTES } ?: return DropboxSidecarRead.Unavailable
        return try {
            DropboxSidecarRead.Read(readRange(path, 0, size - 1))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DropboxSidecarRead.Unavailable
        }
    }

    /** The file at [path] into [destination]. A partly written file is deleted; only a path of the layout is asked for. */
    override suspend fun fetch(path: String, destination: okio.Path, maxBytes: Long): DropboxFetchResult {
        if (!DropboxPreparedLayout.isFilePath(path)) return DropboxFetchResult.Unavailable
        val result = try {
            DropboxFetchResult.Ok(okio.FileSystem.SYSTEM.sink(destination).buffer().use { out -> download(path, out, maxBytes) })
        } catch (_: DropboxException.PathNotFound) {
            DropboxFetchResult.Gone
        } catch (_: DropboxException.ReconnectRequired) {
            DropboxFetchResult.NotConnected
        } catch (_: DropboxException.TooLarge) {
            DropboxFetchResult.TooLarge
        } catch (cancelled: CancellationException) {
            runCatching { okio.FileSystem.SYSTEM.delete(destination, mustExist = false) }
            throw cancelled
        } catch (_: Exception) {
            DropboxFetchResult.Unavailable
        }
        // A failed fetch leaves no file; on success the caller verifies it and deletes it.
        if (result !is DropboxFetchResult.Ok) runCatching { okio.FileSystem.SYSTEM.delete(destination, mustExist = false) }
        return result
    }

    override suspend fun put(path: String, bytes: ByteArray): DropboxPutResult =
        if (!DropboxPreparedLayout.isFilePath(path)) DropboxPutResult.Refused else write(notFoundIsOk = false) { upload(path, bytes) }

    override suspend fun delete(path: String): DropboxPutResult =
        if (!DropboxPreparedLayout.isFilePath(path)) DropboxPutResult.Refused else write(notFoundIsOk = true) { remove(path) }

    private suspend fun write(notFoundIsOk: Boolean, call: suspend () -> Unit): DropboxPutResult = try {
        call()
        DropboxPutResult.Ok
    } catch (_: DropboxException.PathNotFound) {
        // A delete of a file already gone is done. For an upload DropboxApi maps unknown error tags to this, so it is a failure.
        if (notFoundIsOk) DropboxPutResult.Ok else DropboxPutResult.Unavailable
    } catch (_: DropboxException.InsufficientSpace) {
        DropboxPutResult.Full
    } catch (_: DropboxException.MissingScope) {
        DropboxPutResult.NeedsWrite
    } catch (_: DropboxException.ReconnectRequired) {
        DropboxPutResult.NotConnected
    } catch (_: DropboxException.TooLarge) {
        DropboxPutResult.TooLarge
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        DropboxPutResult.Unavailable
    }

    private companion object {
        const val MAX_SIDECAR_BYTES = 64L * 1024
    }
}
