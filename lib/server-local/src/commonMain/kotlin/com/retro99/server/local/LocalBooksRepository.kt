package com.retro99.server.local

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.base.text.containsSearch
import com.retro99.books.data.audiobookTrackRows
import com.retro99.books.data.holdsWholeAudiobook
import com.retro99.books.data.source.LibraryBookRecord
import com.retro99.books.data.storedAudiobookTrackCount
import com.retro99.books.data.source.LibraryLocalSource
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.server.api.MediaResource
import com.retro99.server.api.ParrotCloudLibraryState
import com.retro99.server.api.RemoteFileAvailability
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBookSeries
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull

/**
 * Your library: books with a copy on this device and/or in Parrot Cloud, one entry per
 * book. The book id is the entry's uuid.
 */
class LocalBooksRepository(
    private val localSource: LibraryLocalSource,
    private val parrotCloudLibraryState: ParrotCloudLibraryState,
    override val serverId: String,
) : ServerBooksRepository {

    override fun getBooks(): Flow<AppResult<List<ServerBook>>> = observeLibrary().map { (books, _) ->
        Ok(books)
    }

    // A Parrot Cloud book not on this device is listed only once the cloud session is restored,
    // so "not found" waits for that instead of answering for a library that is not complete yet.
    override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = observeLibrary().mapNotNull { (books, restoring) ->
        val book = books.firstOrNull { book -> book.uuid == uuid }
        when {
            book != null -> Ok(book)
            restoring -> null
            else -> Err(AppError.NotFoundError("Book not found: $uuid"))
        }
    }

    override suspend fun saveBook(book: ServerBook): CompletableResult {
        // Books are added through the import flow, not through this method.
        return Err(AppError.UnknownError(NotImplementedError("Use importEpubFile to add books")))
    }

    override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> {
        val books = observeLibrary().first().first
        return Ok(
            books.filter { book ->
                book.title.containsSearch(query) || book.authors.any { author -> author.containsSearch(query) }
            },
        )
    }

    /** The listed books, and whether the cloud session is still being restored. */
    private fun observeLibrary(): Flow<Pair<List<ServerBook>, Boolean>> = combine(
        localSource.observeLibrary(),
        parrotCloudLibraryState.observeIsActive(),
    ) { records, parrotActive ->
        val books = records.mapNotNull { record ->
            record.toLibraryServerBook(serverId = serverId, parrotActive = parrotActive == true)
        }
        books to (parrotActive == null)
    }
}

private val VISIBLE_PARROT_STATES = setOf(
    RemoteFileAvailability.Available,
    RemoteFileAvailability.UploadPending,
    RemoteFileAvailability.Uploading,
)

/**
 * One [MediaResource] per media type that has a device file or a Parrot file. Returns null
 * when the book isn't listed: it has no device copy and no Parrot copy that is available
 * or on its way, and no content notice waits for the owner.
 */
/**
 * A library audiobook in Parrot Cloud is one row per track (`audio/0001.mp3`...), read here as
 * one file: the size of all its tracks, available only when tracks 1..n are, n being the count
 * the rows carry (else this device's own). With no count known it is never whole.
 */
private fun LibraryBookRecord.audiobookInParrot(): CloudBookFileEntity? {
    val all = parrotFiles.filter { file -> file.mediaType == AUDIOBOOK && file.relativePath.startsWith("audio/") }
        .sortedBy { file -> file.relativePath }
    // A 'deleting' row is an old version on its way out: not counted, not part of the book (N2).
    val tracks = parrotFiles.audiobookTrackRows()
    val first = tracks.firstOrNull() ?: all.firstOrNull() ?: return null
    val allThere = tracks.holdsWholeAudiobook(tracks.storedAudiobookTrackCount() ?: audioTrackCount)
    val status = when {
        allThere -> "available"
        all.any { file -> file.status == "uploading" } -> "uploading"
        all.any { file -> file.status == "upload_pending" } -> "upload_pending"
        all.any { file -> file.status == "deleting" } -> "deleting"
        // Some tracks there and nothing going up: the book's upload stopped part-way.
        else -> "upload_failed"
    }
    return first.copy(status = status, sizeBytes = tracks.sumOf { file -> file.sizeBytes })
}

internal fun LibraryBookRecord.toLibraryServerBook(
    serverId: String,
    parrotActive: Boolean,
): ServerBook? {
    val deviceByType = deviceFiles.associateBy { file -> file.mediaType }
    val missingByType = missingDeviceFiles.associateBy { file -> file.mediaType }
    val parrotByType = if (parrotActive) {
        val books = parrotFiles.filter { file -> file.relativePath.isEmpty() && file.mediaType != AUDIOBOOK }
            .associateBy { file -> file.mediaType }
        books + listOfNotNull(audiobookInParrot()).associateBy { file -> file.mediaType }
    } else {
        emptyMap()
    }
    val resources = (deviceByType.keys + missingByType.keys + parrotByType.keys).map { mediaType ->
        val device = deviceByType[mediaType] ?: missingByType[mediaType]
        val missing = mediaType in missingByType
        val parrot = parrotByType[mediaType]
        MediaResource(
            mediaType = mediaType,
            localPath = device?.filePath?.takeUnless { missing },
            remoteAvailability = parrot?.status
                ?.let(RemoteFileAvailability::fromFileStatus)
                ?: RemoteFileAvailability.None,
            size = device?.fileSize ?: parrot?.sizeBytes,
            contentHash = device?.contentHash ?: parrot?.contentHash,
            contentHashAlgorithm = device?.contentHashAlgorithm ?: parrot?.contentHashAlgorithm,
            localOrigin = device?.origin,
            cloudBookFileId = parrot?.cloudBookFileId,
            localFileMissing = missing,
            // A book only in Parrot Cloud: its file is named by kind (`<id>_ebook.pdf`).
            kind = device?.kind ?: parrot?.fileName?.substringAfterLast('.', "")?.lowercase()?.ifEmpty { null },
        )
    }
    // A book whose file is missing stays listed, so it can be imported again.
    val visible = resources.any { resource ->
        resource.localPath != null || resource.localFileMissing ||
            resource.remoteAvailability in VISIBLE_PARROT_STATES ||
            // An audiobook stopped part-way is listed as partly there, never hidden or whole.
            (resource.mediaType == AUDIOBOOK && resource.remoteAvailability == RemoteFileAvailability.UploadFailed)
    }
    if (!visible && !hasContentNotice) return null
    // Kept only for its content notice: a bare record, nothing to open or download.
    val listedResources = if (visible) resources else emptyList()
    fun path(type: String) = listedResources.firstOrNull { resource -> resource.mediaType == type }
    return ServerBook(
        uuid = libraryBookId,
        serverId = serverId,
        title = title,
        description = description,
        coverUrl = coverPath?.let { path -> "file://$path" },
        authors = listOfNotNull(author),
        narrators = listOfNotNull(narrator),
        series = listOfNotNull(series?.let { name -> ServerBookSeries(id = null, name = name, sequence = seriesPart?.toFloatOrNull()) }),
        tags = emptyList(),
        hasEbook = path(EBOOK) != null,
        hasAudiobook = path(AUDIOBOOK) != null,
        hasReadaloud = path(READALOUD) != null,
        ebookFilepath = path(EBOOK)?.localPath,
        audiobookFilepath = path(AUDIOBOOK)?.localPath,
        readaloudFilepath = path(READALOUD)?.localPath,
        ebookFileSize = path(EBOOK)?.size,
        audiobookFileSize = path(AUDIOBOOK)?.size,
        readaloudFileSize = path(READALOUD)?.size,
        createdAt = addedAt,
        lastOpenedAt = lastOpenedAt,
        publicationDate = publicationDate,
        isLocal = true,
        serverType = ServerType.Local,
        libraryBookId = libraryBookId,
        mediaResources = listedResources,
        isbn = isbn,
        audioTrackDurationsMs = audioTrackDurationsMs.takeIf { path(AUDIOBOOK) != null },
    )
}

private const val EBOOK = "ebook"
private const val AUDIOBOOK = "audiobook"
private const val READALOUD = "readaloud"
