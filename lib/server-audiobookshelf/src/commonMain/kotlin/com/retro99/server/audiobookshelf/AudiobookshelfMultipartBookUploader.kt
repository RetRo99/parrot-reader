package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.fold
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.cloud.implementation.transfer.TusLocalFileSource
import com.retro99.server.api.AudiobookshelfBookUploader
import com.retro99.server.api.AudiobookshelfUploadFailure
import com.retro99.server.api.AudiobookshelfUploadFile
import com.retro99.server.api.AudiobookshelfUploadFolder
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.api.ServerNetworkClientProvider
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.PartData
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import retro99.network.api.get
import retro99.network.api.multipart
import retro99.network.api.post
import kotlin.coroutines.cancellation.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * [AudiobookshelfBookUploader] on the server's own network client (bearer, connector relay on web).
 * The file is streamed from disk in [READ_SIZE] reads into the multipart body: never whole in memory.
 */
@Single(binds = [AudiobookshelfBookUploader::class])
class AudiobookshelfMultipartBookUploader(
    @Provided private val files: TusLocalFileSource,
    @Provided private val networkClients: ServerNetworkClientProvider,
) : AudiobookshelfBookUploader {

    override suspend fun uploadFolder(serverId: String): Result<AudiobookshelfUploadFolder, AudiobookshelfUploadFailure> =
        request(serverId) { client -> client.get<LibrariesResponse>("/api/libraries") }.andThenFolder()

    override suspend fun uploadFolders(serverId: String): Result<List<com.retro99.server.api.AudiobookshelfFolderChoice>, AudiobookshelfUploadFailure> =
        request(serverId) { client -> client.get<LibrariesResponse>("/api/libraries") }.fold(
            success = { response ->
                response.libraries.filter { library -> library.mediaType == "book" }.flatMap { library ->
                    library.folders.map { folder ->
                        com.retro99.server.api.AudiobookshelfFolderChoice(AudiobookshelfUploadFolder(library.id, folder.id, folder.fullPath), library.name.orEmpty())
                    }
                }.let { choices -> if (choices.isEmpty()) Err(AudiobookshelfUploadFailure.NoLibrary) else Ok(choices) }
            },
            failure = { failure -> Err(failure) },
        )

    override fun relPath(title: String, authors: List<String>): String = audiobookshelfRelPath(title, authors)

    override suspend fun folderExists(
        serverId: String,
        folder: AudiobookshelfUploadFolder,
        relPath: String,
    ): Result<Boolean, AudiobookshelfUploadFailure> = request(serverId) { client ->
        client.post<PathExistsResponse>("/api/filesystem/pathexists", PathExistsRequest(relPath, folder.folderPath))
    }.fold(success = { answer -> Ok(answer.exists) }, failure = { failure -> Err(failure) })

    override suspend fun upload(
        serverId: String,
        folder: AudiobookshelfUploadFolder,
        title: String,
        authors: List<String>,
        file: AudiobookshelfUploadFile,
        maxBodyBytes: Long?,
        onProgress: suspend (sentBytes: Long) -> Unit,
    ): AudiobookshelfUploadFailure? {
        val size = files.size(file.path)
        if (size <= 0) return AudiobookshelfUploadFailure.FileMissing
        // The fields and boundaries take well under 4 KiB.
        if (maxBodyBytes != null && size + BODY_OVERHEAD > maxBodyBytes) return AudiobookshelfUploadFailure.TooBig
        val client = networkClients.createForServerId(serverId) ?: return AudiobookshelfUploadFailure.Offline
        return coroutineScope {
            // ABS's own order (client/pages/upload/index.vue): the fields, then the files as parts 0, 1, ...
            val fields = listOfNotNull("title" to title, authorField(authors)?.let { "author" to it },
                "library" to folder.libraryId, "folder" to folder.folderId)
            val parts = fields.map { (name, value) -> PartData.FormItem(value, {}, disposition("name=\"$name\"")) } +
                PartData.BinaryChannelItem(
                    provider = {
                        writer {
                            var offset = 0L
                            while (offset < size) {
                                val bytes = files.read(file.path, offset, minOf(READ_SIZE.toLong(), size - offset).toInt())
                                if (bytes.isEmpty()) break
                                channel.writeFully(bytes)
                                offset += bytes.size
                                onProgress(offset)
                            }
                        }.channel
                    },
                    partHeaders = Headers.build {
                        append(HttpHeaders.ContentDisposition, "form-data; name=\"0\"; filename=\"${file.name.replace("\"", "")}\"")
                        append(HttpHeaders.ContentLength, size.toString())
                    },
                )
            client.multipart<String>(HttpMethod.Post, "/api/upload", parts).fold(success = { null }, failure = { error -> error.toFailure() })
                // A request that failed early leaves the writer waiting on a channel nobody reads.
                .also { coroutineContext.cancelChildren() }
        }
    }

    override suspend fun findItem(
        serverId: String,
        libraryId: String,
        folderId: String,
        relPath: String,
    ): Result<String?, AudiobookshelfUploadFailure> = request(serverId) { client ->
        // shortcut: the newest 100 items only; read them all if libraries ever get that many books added at once.
        client.get<ItemsResponse>("/api/libraries/$libraryId/items", queryBuilder = {
            "sort" to "addedAt"
            "desc" to "1"
            "limit" to "100"
        })
    }.fold(
        success = { items -> Ok(items.results.firstOrNull { item -> item.relPath == relPath && item.folderId == folderId }?.id) },
        failure = { failure -> Err(failure) },
    )

    override suspend fun addPermission(serverId: String): DetailsEditPermission = try {
        networkClients.createForServerId(serverId)?.get<AudiobookshelfMeResponse>("/api/me")?.fold(
            success = { me ->
                // ABS's canUpload reads the flag alone; root and admin have it unless it was turned off.
                when (me.permissions?.get("upload")?.jsonPrimitive?.booleanOrNull) {
                    true -> DetailsEditPermission.Allowed
                    false -> DetailsEditPermission.Missing
                    null -> if (me.type == "root" || me.type == "admin") DetailsEditPermission.Allowed else DetailsEditPermission.Unknown
                }
            },
            failure = { DetailsEditPermission.Unknown },
        ) ?: DetailsEditPermission.Unknown
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        DetailsEditPermission.Unknown
    }

    private suspend fun <T> request(
        serverId: String,
        block: suspend (ServerNetworkClient) -> AppResult<T>,
    ): Result<T, AudiobookshelfUploadFailure> {
        val client = networkClients.createForServerId(serverId) ?: return Err(AudiobookshelfUploadFailure.Offline)
        return block(client).fold(success = { value -> Ok(value) }, failure = { error -> Err(error.toFailure()) })
    }

    private fun Result<LibrariesResponse, AudiobookshelfUploadFailure>.andThenFolder() = fold(
        success = { response ->
            response.libraries.firstOrNull { library -> library.mediaType == "book" }?.let { library ->
                library.folders.firstOrNull()?.let { folder -> AudiobookshelfUploadFolder(library.id, folder.id, folder.fullPath) }
            }?.let { folder -> Ok(folder) } ?: Err(AudiobookshelfUploadFailure.NoLibrary)
        },
        failure = { failure -> Err(failure) },
    )

    private fun disposition(value: String) = Headers.build { append(HttpHeaders.ContentDisposition, "form-data; $value") }

    @Serializable
    private data class LibrariesResponse(val libraries: List<Library> = emptyList())

    @Serializable
    private data class Library(val id: String, val name: String? = null, val mediaType: String? = null, val folders: List<Folder> = emptyList())

    @Serializable
    private data class Folder(val id: String, val fullPath: String)

    @Serializable
    private data class PathExistsRequest(val directory: String, val folderPath: String)

    @Serializable
    private data class PathExistsResponse(val exists: Boolean = false)

    @Serializable
    private data class ItemsResponse(val results: List<Item> = emptyList())

    @Serializable
    private data class Item(val id: String, val folderId: String? = null, @SerialName("relPath") val relPath: String? = null)

    private companion object {
        const val READ_SIZE = 64 * 1024
        const val BODY_OVERHEAD = 4 * 1024L
    }
}

private fun AppError.toFailure(): AudiobookshelfUploadFailure = when (this) {
    is AppError.NetworkError -> AudiobookshelfUploadFailure.Offline
    is AppError.AuthError -> AudiobookshelfUploadFailure.NoPermission
    is AppError.ApiError -> if (code == 401 || code == 403) AudiobookshelfUploadFailure.NoPermission else AudiobookshelfUploadFailure.Failed
    else -> AudiobookshelfUploadFailure.Failed
}

/** ABS reads a folder's authors with parseNameString, which splits on `&` first; a comma may be read as "Last, First". */
private fun authorField(authors: List<String>): String? = authors.map(String::trim).filter(String::isNotEmpty)
    .joinToString(" & ").ifEmpty { null }

/**
 * The item's folder, `author/title`, as MiscController.handleUpload builds it (ABS 2.37.1,
 * server/controllers/MiscController.js:76-81): the parts that are set, each through sanitizeFilename,
 * joined the way Path.join drops empty parts.
 */
internal fun audiobookshelfRelPath(title: String, authors: List<String>): String =
    listOfNotNull(authorField(authors), title.takeIf { it.isNotEmpty() })
        .map(::sanitizeFilename)
        .filter(String::isNotEmpty)
        .joinToString("/")

private val illegal = Regex("""[/?<>\\:*|"]""")
private val control = Regex("[\\x00-\\x1f\\x80-\\x9f]")
private val onlyDots = Regex("^\\.+$")
private val lineBreaks = Regex("[\\n\\r]")
private val windowsReserved = Regex("^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?$", RegexOption.IGNORE_CASE)
private val windowsTrailing = Regex("[. ]+$")
private val whitespace = Regex("\\s+")

/**
 * ABS's sanitizeFilename (server/utils/fileUtils.js:360-420), step by step.
 * shortcut: no normalize('NFC') first (Kotlin common has no normalizer); titles come in NFC from EPUBs and Storyteller.
 */
private fun sanitizeFilename(name: String): String {
    var sanitized = name.replaceFirst(":", " - ")
        .replace(illegal, "")
        .replace(control, "")
        .replace(onlyDots, "")
        .replace(lineBreaks, "")
        .replace(windowsReserved, "")
        .replace(windowsTrailing, "")
        .replace(whitespace, " ")
    // At most 255 bytes in UTF-16 (2 per char unit), the extension kept, as Path.extname finds it.
    val dot = sanitized.lastIndexOf('.')
    val ext = if (dot > 0) sanitized.substring(dot) else ""
    val basename = sanitized.substring(0, sanitized.length - ext.length)
    if ((basename.length + ext.length) * 2 > MAX_FILENAME_BYTES) {
        val max = MAX_FILENAME_BYTES - ext.length * 2
        val trimmed = StringBuilder()
        var bytes = 0
        var index = 0
        while (index < basename.length) {
            // A character, as JavaScript's for-of reads it: a surrogate pair is one.
            val count = if (basename[index].isHighSurrogate() && index + 1 < basename.length) 2 else 1
            bytes += count * 2
            if (bytes > max) break
            trimmed.append(basename, index, index + count)
            index += count
        }
        sanitized = trimmed.toString().trim() + ext
    }
    return sanitized
}

private const val MAX_FILENAME_BYTES = 255
