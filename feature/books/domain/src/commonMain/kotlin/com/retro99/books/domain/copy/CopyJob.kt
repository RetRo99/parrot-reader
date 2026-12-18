package com.retro99.books.domain.copy

import com.retro99.base.result.AppResult
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * What to copy into Parrot Cloud: one format of one server book.
 *
 * @param sourceServerId this device's entry for the source server, used to fetch the file
 * @param sourceFilePath the server path the reader downloads the format from
 * @param mediaType the format asked for (`ebook`, `readaloud`, `audiobook`)
 * @param sizeBytes the size the server reported, when it did
 * @param localProfileId the profile whose upload rights attestation the upload uses
 * @param target where the copy goes: [CopySource.Library] is Parrot Cloud (R1)
 * @param targetServerId this device's entry for the target server; null for Parrot Cloud
 * @param authors the book's authors, for the target's details when its file carries none (audio)
 */
data class CopyRequest(
    val source: CopyKey,
    val sourceServerId: String,
    val sourceFilePath: String,
    val mediaType: String,
    val title: String,
    val sizeBytes: Long?,
    val localProfileId: String,
    val target: CopySource = CopySource.Library,
    val targetServerId: String? = null,
    val authors: List<String> = emptyList(),
)

enum class CopyJobState {
    Queued,
    Downloading,
    Importing,
    Linking,

    /** Handing the library book to the existing Parrot Cloud backup. */
    Uploading,
    Done,
    Failed,
    Cancelled,
    ;

    val isFinished: Boolean get() = this == Done || this == Failed || this == Cancelled
}

enum class CopyJobFailure {
    OutOfParrotCloudSpace,

    /** Parrot Cloud's storage usage could not be read, so the space is unknown. */
    ParrotCloudUnreachable,
    DownloadFailed,
    ImportFailed,

    /** The library book is already linked to another book of the source's kind. */
    LinkRefused,
    RightsAttestationRequired,

    /** The backup engine refused the file (for example a protected EPUB). */
    UploadRejected,

    /** The target server refused the account (Storyteller needs `bookCreate`). */
    NoPermission,
    ServerOffline,

    /** The file to upload is not on this device (and could not be fetched). */
    FileMissing,

    /** Audiobookshelf has the book's folder already: copying would write into it (R3 D4, N47). */
    FolderExists,

    /** Over the web connector's request cap (R3 D6, N58). */
    TooBigForWeb,
    UploadFailed,

    /** The book is on the server and linked, but its title and authors were not saved. */
    MetadataNotSaved,
}

/** Why a copy is refused before it starts. No job is written. */
enum class CopyRefusal {
    /** Parrot Cloud has no audiobook library books (owner's question 1). */
    AudiobookNotSupported,
    SameSource,
    ParrotCloudUnavailable,
    RightsAttestationRequired,
}

/**
 * One persisted copy. [targetKey] is `library:<id>` once the file is imported;
 * [transferId] is the backup engine's upload once it is queued. A Storyteller copy has its
 * [targetKey] from the start, [uploadedFiles] files sent and the tus upload of the next one at
 * [uploadUrl], [uploadedBytes] in.
 */
data class CopyJob(
    val jobId: String,
    val request: CopyRequest,
    val state: CopyJobState,
    val failure: CopyJobFailure? = null,
    val stagingPath: String? = null,
    val downloadedBytes: Long? = null,
    val targetKey: CopyKey? = null,
    val targetMediaType: String? = null,
    val transferId: String? = null,
    val createdAt: String,
    val updatedAt: String,
    val uploadUrl: String? = null,
    val uploadedBytes: Long? = null,
    val uploadedFiles: Int = 0,
)

sealed interface CopyStart {
    data class Started(val jobId: String) : CopyStart

    /** The source is already linked to this library copy: nothing is copied. */
    data class AlreadyLinked(val target: CopyKey) : CopyStart

    data class Refused(val reason: CopyRefusal) : CopyStart

    /** The target may already have this book (duplicate rule 3): link to it, or copy anyway. */
    data class MatchOnTarget(val target: CopyKey) : CopyStart

    /** Audiobookshelf has a folder where this copy would go (R3 D4, N47/N48): nothing is copied. */
    data object FolderExists : CopyStart
}

interface CopyJobRepository {
    suspend fun save(job: CopyJob)

    suspend fun get(jobId: String): CopyJob?

    /** Jobs not yet done, failed or cancelled, oldest first. */
    suspend fun unfinished(): List<CopyJob>

    fun observe(): Flow<List<CopyJob>>

    suspend fun delete(jobId: String)

    suspend fun deleteAll()
}

/** Fetches a server book's file into a staging file on this device. */
interface CopySourceFetcher {
    /** Where [jobId]'s file is staged. The path ends in `.epub`. */
    fun stagingPath(jobId: String): String

    suspend fun exists(path: String): Boolean

    /** Writes the source file to [destinationPath], replacing any file there; its size in bytes. */
    suspend fun fetch(request: CopyRequest, destinationPath: String): AppResult<Long>

    suspend fun delete(path: String)

    /** Where file [index] of [jobId]'s copy is staged, ending in [extension]. */
    fun stagingPath(jobId: String, index: Int, extension: String): String =
        stagingPath("${jobId}_$index").substringBeforeLast('.') + ".$extension"
}

/** The copies into Parrot Cloud, as book details uses them. */
interface CopyJobs {
    fun observeJobs(): Flow<List<CopyJob>>

    /** Copies held until Parrot is in front (R2c B1, E3): their rows say "Waiting to copy" (E2). */
    fun observeHeld(): Flow<Set<String>> = flowOf(emptySet())

    suspend fun start(request: CopyRequest): CopyStart

    /** Stops a queued, running or failed copy and deletes its staged file. */
    suspend fun cancel(jobId: String)

    suspend fun retry(jobId: String)
}

/** A Storyteller entry of the active profile that a copy can go to. */
data class StorytellerCopyTarget(val serverId: String, val name: String)

/** The copies to Storyteller, as book details uses them (R2b). */
interface StorytellerCopies {
    fun observeJobs(): Flow<List<CopyJob>>

    /** The active profile's signed-in Storyteller entries. */
    fun observeTargets(): Flow<List<StorytellerCopyTarget>>

    /** Jobs whose current upload went on from where an earlier run stopped (N55). */
    fun observeResumed(): Flow<Set<String>>

    /** Copies held until Parrot is in front (R2c B1, E3): their rows say "Waiting to copy" (E2). */
    fun observeHeld(): Flow<Set<String>> = flowOf(emptySet())

    /** Whether the account on [serverId] may add books; null when the server can't say. */
    suspend fun canAddBooks(serverId: String): Boolean?

    /** [copyAnyway] after the user saw a match on Storyteller (duplicate rule 3). */
    suspend fun start(request: CopyRequest, copyAnyway: Boolean = false): CopyStart

    suspend fun cancel(jobId: String)

    suspend fun retry(jobId: String)
}

/** An Audiobookshelf entry of the active profile that a copy can go to. */
data class AudiobookshelfCopyTarget(val serverId: String, val name: String)

/** The copies to Audiobookshelf, as book details uses them (R3). */
interface AudiobookshelfCopies {
    /** The largest request body this platform sends (16 MiB on web, R3 D6); null for no cap. */
    val requestBodyCap: Long? get() = copyRequestBodyCap()

    fun observeJobs(): Flow<List<CopyJob>>

    /** The active profile's signed-in Audiobookshelf entries. */
    fun observeTargets(): Flow<List<AudiobookshelfCopyTarget>>

    /** Jobs whose upload started again from zero after an earlier run stopped (N56). */
    fun observeRestarted(): Flow<Set<String>>

    fun observeHeld(): Flow<Set<String>> = flowOf(emptySet())

    /** Whether the account on [serverId] may upload; null when the server can't say. */
    suspend fun canUpload(serverId: String): Boolean?

    suspend fun start(request: CopyRequest, copyAnyway: Boolean = false): CopyStart

    suspend fun cancel(jobId: String)

    suspend fun retry(jobId: String)

    /** The cancelled notice's OK (N62): the row goes. */
    suspend fun dismiss(jobId: String)
}

/** The request body cap of this platform's HTTP path: the web connector relays at most 16 MiB. */
expect fun copyRequestBodyCap(): Long?
