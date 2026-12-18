package com.retro99.books.domain.copy

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.server.api.AudiobookshelfBookUploader
import com.retro99.server.api.AudiobookshelfUploadFailure
import com.retro99.server.api.AudiobookshelfUploadFile
import com.retro99.server.api.AudiobookshelfUploadFolder
import com.retro99.server.api.DetailsEditPermission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.Duration.Companion.milliseconds

/** Everything an [AudiobookshelfCopyJobs] needs, in memory, sharing [StorytellerWorld]'s fakes. */
class AudiobookshelfWorld(val st: StorytellerWorld = StorytellerWorld()) {
    val calls get() = st.calls
    val jobs get() = st.jobs
    val links get() = st.links
    val uploader = FakeAudiobookshelfUploader(st.calls)

    fun absJobs(test: TestScope, scope: CoroutineScope, requestBodyCap: Long? = null) = AudiobookshelfCopyJobs(
        jobs = st.jobs,
        fetcher = st.fetcher,
        libraryFiles = st.libraryFiles,
        transferManager = st.cloud,
        uploader = uploader,
        links = st.links,
        matches = st.matches,
        repositories = lazyOf(st.repositories),
        queue = st.world.queue,
        scope = scope,
        clock = testClock(test),
        requestBodyCap = requestBodyCap,
    )
}

val CLOCK_START: Instant = Instant.parse("2026-10-18T10:00:00Z")

/** The test scheduler's virtual time, from [CLOCK_START]. */
fun testClock(test: TestScope) = object : Clock {
    override fun now(): Instant = CLOCK_START + test.testScheduler.currentTime.milliseconds
}

const val ABS_REL_PATH = "Ann Lee/A Book"
const val ABS_UPLOAD_URL = "lib-b/fol-1/$ABS_REL_PATH"

fun absRequest(source: CopyKey = LIBRARY_SOURCE, sizeBytes: Long? = null) = storytellerRequest(source).copy(
    target = CopySource.Audiobookshelf,
    targetServerId = "abs-server",
    sizeBytes = sizeBytes,
)

/**
 * An ABS that takes each upload whole. The new item shows from the [foundOnFind]th look for it
 * (null: never). [existing] are the folders `pathexists` says are there.
 */
class FakeAudiobookshelfUploader(private val calls: MutableList<String>) : AudiobookshelfBookUploader {
    data class Sent(val title: String, val authors: List<String>, val file: AudiobookshelfUploadFile, val maxBodyBytes: Long?)

    var folder = AudiobookshelfUploadFolder("lib-b", "fol-1", "/audiobooks")
    val sent = mutableListOf<Sent>()
    val existing = mutableSetOf<String>()
    var foundOnFind: Int? = 1
    var finds = 0
    var failure: AudiobookshelfUploadFailure? = null
    var permission = DetailsEditPermission.Allowed

    /** When set, an upload waits here after its first bytes. */
    var gate: CompletableDeferred<Unit>? = null
    var aborted = false

    /** When set, the bytes reported as sent, in order, in place of 50 and 100. */
    var progress: List<Long>? = null

    override suspend fun uploadFolder(serverId: String): Result<AudiobookshelfUploadFolder, AudiobookshelfUploadFailure> = Ok(folder)

    override fun relPath(title: String, authors: List<String>) = (authors + title).joinToString("/")

    override suspend fun folderExists(
        serverId: String,
        folder: AudiobookshelfUploadFolder,
        relPath: String,
    ): Result<Boolean, AudiobookshelfUploadFailure> {
        calls += "pathexists:$relPath"
        return Ok(relPath in existing)
    }

    override suspend fun upload(
        serverId: String,
        folder: AudiobookshelfUploadFolder,
        title: String,
        authors: List<String>,
        file: AudiobookshelfUploadFile,
        maxBodyBytes: Long?,
        onProgress: suspend (sentBytes: Long) -> Unit,
    ): AudiobookshelfUploadFailure? {
        calls += "abs-upload:${file.path}"
        sent += Sent(title, authors, file, maxBodyBytes)
        failure?.let { return it }
        progress?.let { sentBytes ->
            sentBytes.forEach { bytes -> onProgress(bytes) }
            return null
        }
        onProgress(50)
        try {
            gate?.await()
        } catch (exception: CancellationException) {
            aborted = true
            throw exception
        }
        onProgress(100)
        return null
    }

    override suspend fun findItem(
        serverId: String,
        libraryId: String,
        folderId: String,
        relPath: String,
    ): Result<String?, AudiobookshelfUploadFailure> {
        calls += "find:$libraryId/$folderId/$relPath"
        finds++
        val on = foundOnFind
        return if (on != null && finds >= on) Ok("item-1") else Ok(null)
    }

    override suspend fun addPermission(serverId: String) = permission
}
