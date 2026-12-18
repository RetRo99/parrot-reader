package com.retro99.books.domain.copy

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkSuggestion
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.ServerSeriesRepository
import com.retro99.server.api.StorytellerBookUploader
import com.retro99.server.api.StorytellerUploadFailure
import com.retro99.server.api.StorytellerUploadFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** Everything a [StorytellerCopyJobs] needs, in memory, sharing [CopyJobWorld]'s jobs, links and calls. */
class StorytellerWorld(val world: CopyJobWorld = CopyJobWorld()) {
    val calls get() = world.calls
    val jobs get() = world.jobs
    val links get() = world.links
    val fetcher = StagingFetcher(world.calls)
    val libraryFiles = FakeLibraryFiles()
    val cloud = CloudDownloads(world.calls, libraryFiles)
    val uploader = FakeStorytellerUploader(world.calls)
    val matches = FakeMatches()
    val repositories = FakeRepositories(world.calls)

    fun storytellerJobs(scope: CoroutineScope) = StorytellerCopyJobs(
        jobs = world.jobs,
        fetcher = fetcher,
        libraryFiles = libraryFiles,
        transferManager = cloud,
        uploader = uploader,
        links = world.links,
        matches = matches,
        repositories = lazyOf(repositories),
        queue = world.queue,
        scope = scope,
    )
}

val LIBRARY_SOURCE = CopyKey(CopySource.Library, "lib-1")
val ABS_SOURCE = CopyKey(CopySource.Audiobookshelf, "abs-1")

fun storytellerRequest(
    source: CopyKey = LIBRARY_SOURCE,
    mediaType: String = "ebook",
    sourceFilePath: String = if (source.source == CopySource.Library) "" else "/api/items/${source.id}/file/7",
) = CopyRequest(
    source = source,
    sourceServerId = if (source.source == CopySource.Library) PARROT_CLOUD_SERVER_ID else "abs-server",
    sourceFilePath = sourceFilePath,
    mediaType = mediaType,
    title = "A Book",
    sizeBytes = null,
    localProfileId = "profile-1",
    target = CopySource.Storyteller,
    targetServerId = "st-server",
    authors = listOf("Ann Lee"),
)

/** Stages files by name; [stagingPath] follows the real fetcher's scheme. */
class StagingFetcher(private val calls: MutableList<String>) : CopySourceFetcher {
    val files = mutableMapOf<String, Long>()
    var fails = false
    var gate: CompletableDeferred<Unit>? = null

    override fun stagingPath(jobId: String) = "/staging/copy_$jobId.epub"

    override suspend fun exists(path: String) = path in files

    override suspend fun fetch(request: CopyRequest, destinationPath: String): AppResult<Long> {
        calls += "fetch:${request.sourceFilePath}->$destinationPath"
        gate?.await()
        if (fails) return Err(AppError.UnknownError(Exception("offline")))
        files[destinationPath] = 100
        return Ok(100)
    }

    override suspend fun delete(path: String) {
        calls += "delete:$path"
        files.remove(path)
    }
}

class FakeLibraryFiles : LibraryCopyFiles {
    /** Device files by "bookId/mediaType". */
    val files = mutableMapOf<String, String>()

    override suspend fun deviceFile(libraryBookId: String, mediaType: String): String? = files["$libraryBookId/$mediaType"]
}

/**
 * The Parrot Cloud download of a library book: it lands on the device unless [fails]. With
 * [vanishes] its row leaves the list (a book merge or a sign-out deletes it) without an end state.
 */
class CloudDownloads(
    private val calls: MutableList<String>,
    private val libraryFiles: FakeLibraryFiles,
) : BookFileTransferManager {
    var fails = false
    var vanishes = false
    private val transfers = MutableStateFlow<List<BookFileTransfer>>(emptyList())

    override suspend fun enqueueDownload(serverId: String, libraryBookId: String, mediaType: String): String {
        calls += "download:$serverId:$libraryBookId:$mediaType"
        val id = "download-$libraryBookId"
        if (!fails && !vanishes) libraryFiles.files["$libraryBookId/$mediaType"] = "/library/${libraryBookId}_$mediaType.epub"
        transfers.value = if (vanishes) {
            emptyList()
        } else {
            listOf(BookFileTransfer(id, serverId, libraryBookId, "download", mediaType, if (fails) "failed" else "completed", 1, 1, 1, null))
        }
        return id
    }

    override fun observeForBook(serverId: String, libraryBookId: String): Flow<List<BookFileTransfer>> = transfers

    override fun supportsUpload(serverId: String) = true
    override fun supportsDownload(serverId: String) = true
    override fun supportsDeletion(serverId: String) = true
    override suspend fun enqueueUpload(serverId: String, libraryBookId: String, mediaType: String, rightsAttestation: UploadRightsAttestation): String =
        error("Unused")
    override suspend fun backupAll(serverId: String, rightsAttestation: UploadRightsAttestation): BackupAllResult = error("Unused")
    override suspend fun removeDownload(serverId: String, libraryBookId: String, mediaType: String) = error("Unused")
    override suspend fun deleteRemoteBackup(serverId: String, libraryBookId: String, mediaType: String) = error("Unused")
    override suspend fun invalidateCloudFile(cloudBookFileId: String) = error("Unused")
    override suspend fun cancel(serverId: String, libraryBookId: String) = error("Unused")
    override suspend fun cancelTransfer(transferId: String) = error("Unused")
    override suspend fun retry(transferId: String) = error("Unused")
}

/**
 * Records each upload; a session gets `url-<n>`, and the whole file is acknowledged. A stored
 * address goes on (reported back) unless it is in [gone], as a 404 to HEAD would make it.
 */
class FakeStorytellerUploader(private val calls: MutableList<String>) : StorytellerBookUploader {
    data class Sent(val serverId: String, val bookUuid: String, val file: StorytellerUploadFile, val resumeUrl: String?)

    val sent = mutableListOf<Sent>()
    val cancelled = mutableListOf<String>()
    val details = mutableListOf<Triple<String, String, List<String>>>()
    var failure: StorytellerUploadFailure? = null
    var detailsFailure: StorytellerUploadFailure? = null
    val gone = mutableSetOf<String>()

    /** When set, an upload waits here after its session exists. */
    var gate: CompletableDeferred<Unit>? = null
    private var next = 0

    /** The bytes the server confirmed when [failure] stops the upload. */
    var confirmedBeforeFailure = 50L

    /** Each file's size and the bytes one request carries, for [sentEveryByte]: 50 bytes in is the middle. */
    var fileSize = 100L
    var chunk = 10L

    override suspend fun upload(
        serverId: String,
        bookUuid: String,
        file: StorytellerUploadFile,
        resumeUrl: String?,
        onSession: suspend (uploadUrl: String) -> Unit,
        onProgress: suspend (uploadedBytes: Long) -> Unit,
    ): StorytellerUploadFailure? {
        calls += "upload:${file.path}"
        sent += Sent(serverId, bookUuid, file, resumeUrl)
        onSession(resumeUrl?.takeUnless { url -> url in gone } ?: "url-${++next}")
        onProgress(if (failure != null) confirmedBeforeFailure else 50)
        gate?.await()
        failure?.let { return it }
        onProgress(100)
        return null
    }

    override suspend fun sentEveryByte(file: StorytellerUploadFile, uploadedBytes: Long?): Boolean =
        uploadedBytes != null && fileSize - uploadedBytes <= chunk

    override suspend fun cancel(serverId: String, uploadUrl: String) {
        calls += "tus-delete:$uploadUrl"
        cancelled += uploadUrl
    }

    override suspend fun saveDetails(serverId: String, bookUuid: String, title: String, authors: List<String>): StorytellerUploadFailure? {
        calls += "details:$bookUuid"
        details += Triple(bookUuid, title, authors)
        return detailsFailure
    }
}

class FakeMatches : CopyTargetMatches {
    var suggestions: List<LinkSuggestion> = emptyList()

    override suspend fun suggestions(): List<LinkSuggestion> = suggestions
}

/**
 * Counts refreshes of a server's book list (a collect of its books). A book read by uuid answers
 * 404 until the uuid is in [books] and it was asked [missingAnswers] times, then the book. As in the
 * app, the repository with the user's edits never ends its book flow (it follows the edits); only
 * [getOriginalBooksRepository]'s ends.
 */
class FakeRepositories(private val calls: MutableList<String>) : AuthenticatedRepositoryProvider {
    val books = mutableSetOf<String>()
    var missingAnswers = 0
    val asked = mutableListOf<String>()

    /** Books this device has a cached copy of: [ServerBooksRepository.getBook] answers them first. */
    val cached = mutableSetOf<String>()

    /** The server can't be asked: a network error. */
    var unreachable = false

    /** Every ask waits forever (a server that takes the request and never answers). */
    var hangs = false

    private fun book(uuid: String, id: String) = ServerBook(
        uuid = uuid, serverId = id, title = "A Book", description = null, coverUrl = null,
        authors = emptyList(), narrators = emptyList(), series = emptyList(), tags = emptyList(),
        hasEbook = true, hasAudiobook = false, hasReadaloud = false,
    )

    private fun serverAnswer(uuid: String, id: String): AppResult<ServerBook> = when {
        unreachable -> Err(AppError.NetworkError(Exception("offline"), isConnectivity = true))
        uuid in books && asked.size > missingAnswers -> Ok(book(uuid, id))
        else -> Err(AppError.ApiError(code = 404, message = "Not found"))
    }

    private fun books(id: String, followsEdits: Boolean) = object : ServerBooksRepository {
        override val serverId = id
        override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flow {
            calls += "refresh:$id"
            emit(Ok(emptyList()))
        }
        override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flow {
            if (hangs) awaitCancellation()
            asked += uuid
            // As cachedRemoteFlow: the cached copy first, then the server's answer unless it failed.
            if (uuid in cached) emit(Ok(book(uuid, id)))
            val answer = serverAnswer(uuid, id)
            if (answer.isOk || uuid !in cached) emit(answer)
            if (followsEdits) awaitCancellation()
        }
        override suspend fun fetchBookFromServer(uuid: String): AppResult<ServerBook> {
            if (hangs) awaitCancellation()
            asked += uuid
            return serverAnswer(uuid, id)
        }
        override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
        override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(emptyList())
    }

    override fun observeBooksRepositories(): Flow<List<ServerBooksRepository>> = MutableStateFlow(emptyList<ServerBooksRepository>()).map { it }
    override suspend fun getBooksRepositories(): List<ServerBooksRepository> = emptyList()
    override suspend fun getBooksRepository(serverId: String): ServerBooksRepository = books(serverId, followsEdits = true)
    override suspend fun getOriginalBooksRepository(serverId: String): ServerBooksRepository = books(serverId, followsEdits = false)
    override suspend fun getReaderRepository(serverId: String): ServerReaderRepository? = null
    override fun observeSeriesRepositories(): Flow<List<ServerSeriesRepository>> = emptyFlow()
    override suspend fun getSeriesRepositories(): List<ServerSeriesRepository> = emptyList()
}
