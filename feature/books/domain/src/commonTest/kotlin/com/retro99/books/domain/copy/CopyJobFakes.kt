package com.retro99.books.domain.copy

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedBookImportManager
import com.retro99.books.domain.StagedBookImportOutcome
import com.retro99.books.domain.StagedBookImportResult
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecision
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.model.links.repeatsSource
import com.retro99.books.domain.usecase.StartBookFileUploadUseCase
import com.retro99.cloudaccount.domain.CloudStorageUsage
import com.retro99.cloudaccount.domain.CloudStorageUsageRepository
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.cloudaccount.domain.model.UploadAttestationRecord
import com.retro99.cloudaccount.domain.usecase.GetCurrentUploadRightsAttestationUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

/** Everything a [ParrotCloudCopyJobs] needs, in memory, with a record of what happened. */
class CopyJobWorld {
    val calls = mutableListOf<String>()
    val jobs = InMemoryCopyJobs()
    val fetcher = FakeFetcher(calls)
    val importer = FakeImporter(calls, fetcher)
    val links = FakeLinks(calls)
    val transfers = FakeTransferManager(calls)
    val attestations = FakeAttestations()
    val usage = FakeStorageUsage()
    val keepAlive = FakeKeepAlive()
    val queue = CopyJobQueue(keepAlive).apply { setInFront(true) }

    val analytics = com.retro99.analytics.testing.RecordingAnalytics()

    fun copyJobs(scope: CoroutineScope) = ParrotCloudCopyJobs(
        jobs = jobs,
        fetcher = fetcher,
        importer = importer,
        links = links,
        startUpload = StartBookFileUploadUseCase(transfers, GetCurrentUploadRightsAttestationUseCase(attestations)),
        transferManager = transfers,
        attestations = attestations,
        storageUsage = usage,
        queue = queue,
        scope = scope,
        analytics = analytics,
    )
}

val STORYTELLER_SOURCE = CopyKey(CopySource.Storyteller, "st-uuid-1")

fun request(
    source: CopyKey = STORYTELLER_SOURCE,
    mediaType: String = "ebook",
    sizeBytes: Long? = 1_000,
) = CopyRequest(
    source = source,
    sourceServerId = "server-1",
    sourceFilePath = "/books/${source.id}",
    mediaType = mediaType,
    title = "A Book",
    sizeBytes = sizeBytes,
    localProfileId = "profile-1",
)

class InMemoryCopyJobs : CopyJobRepository {
    private val rows = MutableStateFlow<Map<String, CopyJob>>(emptyMap())

    /** Every state each job was saved in, in order. */
    val history = mutableMapOf<String, MutableList<CopyJobState>>()

    /** Every save, in order. */
    val saved = mutableListOf<CopyJob>()

    override suspend fun save(job: CopyJob) {
        saved += job
        val states = history.getOrPut(job.jobId) { mutableListOf() }
        if (states.lastOrNull() != job.state) states += job.state
        rows.value = rows.value + (job.jobId to job)
    }

    override suspend fun get(jobId: String): CopyJob? = rows.value[jobId]

    override suspend fun unfinished(): List<CopyJob> =
        rows.value.values.filterNot { job -> job.state.isFinished }.sortedBy { job -> job.createdAt }

    override fun observe(): Flow<List<CopyJob>> = rows.map { map -> map.values.toList() }

    override suspend fun delete(jobId: String) {
        rows.value = rows.value - jobId
    }

    override suspend fun deleteAll() {
        rows.value = emptyMap()
    }

    fun all(): List<CopyJob> = rows.value.values.toList()
}

class FakeFetcher(private val calls: MutableList<String>) : CopySourceFetcher {
    val files = mutableMapOf<String, Long>()
    var size: Long = 1_000
    var fails = false

    /** When set, a fetch waits here before writing the file. */
    var gate: CompletableDeferred<Unit>? = null

    override fun stagingPath(jobId: String) = "/staging/$jobId.epub"

    override suspend fun exists(path: String) = path in files

    override suspend fun fetch(request: CopyRequest, destinationPath: String): AppResult<Long> {
        calls += "fetch:${request.source.value}"
        gate?.await()
        if (fails) return Err(AppError.UnknownError(Exception("offline")))
        files[destinationPath] = size
        return Ok(size)
    }

    override suspend fun delete(path: String) {
        calls += "delete:$path"
        files.remove(path)
    }
}

class FakeImporter(
    private val calls: MutableList<String>,
    private val fetcher: FakeFetcher,
) : StagedBookImportManager {
    var fails = false

    /** Library books by the staged file's size: same size stands for same bytes. */
    val booksByBytes = mutableMapOf<Long, String>()
    var mediaType = "ebook"
    private var next = 0

    override suspend fun importStagedEpub(file: StagedBookFile): AppResult<StagedBookImportResult> {
        calls += "import:${file.path}"
        if (fails) return Err(AppError.UnknownError(Exception("disk full")))
        val bytes = fetcher.files.remove(file.path) ?: return Err(AppError.UnknownError(Exception("no file")))
        val existing = booksByBytes[bytes]
        val id = existing ?: "library-book-${++next}".also { id -> booksByBytes[bytes] = id }
        return Ok(
            StagedBookImportResult(
                libraryBookId = id,
                mediaType = mediaType,
                outcome = if (existing == null) StagedBookImportOutcome.NewBook else StagedBookImportOutcome.ExistingBook,
            ),
        )
    }

    override suspend fun settleInterruptedImports() {
        calls += "settle"
    }

    override suspend fun findBookOnDevice(contentSha256: String): String? = null
}

class FakeLinks(private val calls: MutableList<String>) : BookLinksRepository {
    val links = MutableStateFlow<List<BookLink>>(emptyList())

    override fun observeLinks(): Flow<List<BookLink>> = links

    override fun observeDecisions(): Flow<Map<String, LinkDecision>> = MutableStateFlow(emptyMap())

    override suspend fun link(first: CopyKey, second: CopyKey): AppResult<BookLink> {
        calls += "link:${first.value}+${second.value}"
        val current = links.value
        val touched = current.filter { link -> first in link.members || second in link.members }
        val members = touched.flatMap { link -> link.members }.toSet() + first + second
        if (members.repeatsSource()) return Err(AppError.UnknownError(Exception("same source")))
        val link = BookLink(touched.firstOrNull()?.linkId ?: "link-${current.size + 1}", members)
        links.value = current - touched.toSet() + link
        return Ok(link)
    }

    override suspend fun unlink(copy: CopyKey, blockSuggestions: Boolean): CompletableResult = Ok(Unit)

    override suspend fun decide(first: CopyKey, second: CopyKey, decision: LinkDecisionType): CompletableResult =
        Ok(Unit)
}

class FakeTransferManager(private val calls: MutableList<String>) : BookFileTransferManager {
    var uploads = true

    /** What each enqueue does, in turn; an empty list queues. */
    val failures = ArrayDeque<Exception>()

    override fun supportsUpload(serverId: String) = uploads
    override fun supportsDownload(serverId: String) = true
    override fun supportsDeletion(serverId: String) = true

    override suspend fun enqueueUpload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        rightsAttestation: UploadRightsAttestation,
    ): String {
        calls += "upload:$serverId:$libraryBookId:$mediaType"
        failures.removeFirstOrNull()?.let { exception -> throw exception }
        return "transfer-$libraryBookId"
    }

    override suspend fun backupAll(serverId: String, rightsAttestation: UploadRightsAttestation): BackupAllResult =
        error("Unused")
    override suspend fun enqueueDownload(serverId: String, libraryBookId: String, mediaType: String): String =
        error("Unused")
    override suspend fun removeDownload(serverId: String, libraryBookId: String, mediaType: String) = error("Unused")
    override suspend fun deleteRemoteBackup(serverId: String, libraryBookId: String, mediaType: String) =
        error("Unused")
    override suspend fun invalidateCloudFile(cloudBookFileId: String) = error("Unused")
    override suspend fun cancel(serverId: String, libraryBookId: String) = error("Unused")
    override suspend fun cancelTransfer(transferId: String) = error("Unused")
    override suspend fun retry(transferId: String) = error("Unused")
    override fun observeForBook(serverId: String, libraryBookId: String): Flow<List<BookFileTransfer>> = emptyFlow()
}

class FakeAttestations : UploadRightsAttestationRepository {
    var required = false

    override suspend fun current(localProfileId: String) =
        if (required) null else UploadAttestationRecord("2026-10-16T00:00:00Z", "tos-1", "attest-1")

    override suspend fun record(localProfileId: String): UploadAttestationRecord = error("The job never records it")

    override suspend fun requiresReattestation(localProfileId: String) = required
}

class FakeStorageUsage : CloudStorageUsageRepository {
    var available: Long = 200L * 1024 * 1024
    var unreachable = false
    var reads = 0

    override suspend fun getStorageUsage(): CloudStorageUsage {
        reads++
        if (unreachable) throw Exception("offline")
        return CloudStorageUsage(usedBytes = 0, reservedBytes = 0, quotaBytes = available, availableBytes = available)
    }
}

/** Counts the queue's asks to keep Parrot running. */
class FakeKeepAlive : CopyKeepAlive {
    var starts = 0

    /** Answers as Android does to a service start from the background. */
    var refuses = false

    /** Runs inside [start], as Android's loss callback can arrive while the service starts. */
    var onStart: () -> Unit = {}

    override fun start(): Boolean {
        starts++
        onStart()
        return !refuses
    }
}
