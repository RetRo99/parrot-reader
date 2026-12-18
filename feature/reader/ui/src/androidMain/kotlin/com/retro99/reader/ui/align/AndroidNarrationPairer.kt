package com.retro99.reader.ui.align

import co.touchlab.kermit.Logger
import com.retro99.books.domain.pairing.NarratedEdition
import com.retro99.books.domain.pairing.NarrationPairer
import com.retro99.books.domain.pairing.PairEstimate
import com.retro99.books.domain.pairing.PairEvent
import com.retro99.books.domain.pairing.PairFailure
import com.retro99.books.domain.pairing.PairPlan
import com.retro99.books.domain.pairing.PairRequest
import com.retro99.books.domain.pairing.PairStage
import com.retro99.books.domain.pairing.PairState
import com.retro99.books.domain.pairing.pairEstimate
import com.retro99.books.domain.pairing.reduce
import com.retro99.books.domain.pairing.resumeEstimate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.zip.ZipException

/**
 * "Pair with audiobook" on Android: one job at a time, run in its own scope behind [AlignForegroundService]. The pair's
 * folder `align/<pairId>/` holds `pair.json` (the record: ebook, audiobook and the narrated book once it exists) and, while
 * the job runs, its checkpoint and files. The narrated EPUB is imported as a library book of its own, then its files go.
 */
@Single(binds = [NarrationPairer::class])
class AndroidNarrationPairer(
    private val job: AlignJob,
    private val library: PairLibrary,
    private val platform: PairPlatform,
    private val hub: AlignProgressHub,
) : NarrationPairer {
    internal var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Logger.withTag("Pairing")
    private val mutableState = MutableStateFlow<PairState>(PairState.Idle)
    override val state: StateFlow<PairState> = mutableState
    private val mutableNotificationsOff = MutableStateFlow(false)
    override val notificationsOff: StateFlow<Boolean> = mutableNotificationsOff
    private var running: Job? = null

    /** Changes when a pair is made or removed, so the editions are read again. */
    private val version = MutableStateFlow(0)

    override suspend fun plan(ebookId: String, audioId: String): PairPlan = withContext(Dispatchers.IO) {
        if (state.value is PairState.Working) return@withContext PairPlan.Blocked(PairPlan.Reason.AnotherJobRunning)
        if (editions().any { it.ebookId == ebookId || it.audioId == audioId }) return@withContext PairPlan.Blocked(PairPlan.Reason.AlreadyPaired)
        val ebook = library.ebook(ebookId) ?: return@withContext PairPlan.Blocked(PairPlan.Reason.EbookNotOnPhone)
        val audio = library.audio(audioId) ?: return@withContext PairPlan.Blocked(PairPlan.Reason.AudioNotOnPhone)
        val model = job.modelBytesMissing()
        val estimate = pairEstimate(audio.durationMs, audio.bytes, ebook.bytes, model, 0, job.freeBytes())
        // A resumed pairing shows the time left: each checkpoint line is one window of speech already heard.
        val checkpoint = findInterrupted(ebookId)?.takeIf { it.ebookId == ebookId && it.audioId == audioId }?.let { File(job.pairDir(it.pairId), "asr.jsonl") }
        val doneMs = checkpoint?.takeIf { it.isFile }?.useLines { it.count() }?.times(AsrJob.STEP_MS) ?: 0L
        PairPlan.Ready(resumeEstimate(estimate, doneMs), ebook.english, model > 0)
    }

    @Synchronized
    override fun start(request: PairRequest) {
        if (state.value is PairState.Working) return
        val pairId = "${request.ebookId}-${request.audioId}"
        mutableState.update { it.reduce(PairEvent.Start(pairId, request.ebookId, request.audioId)) }
        val previous = running
        // A stopped job deletes its files first: a new start never meets them.
        running = scope.launch {
            previous?.join()
            runJob(request, pairId)
        }
    }

    override fun cancel() {
        val current = running ?: return
        // Once the edition is being imported there is nothing left to stop: it ends as Done.
        val now = state.value
        if (now !is PairState.Working || now.stage == PairStage.Import) return
        mutableState.update { it.reduce(PairEvent.Cancel) }
        current.cancel()
    }

    override fun dismiss() {
        mutableState.update { it.reduce(PairEvent.Dismiss) }
    }

    override fun narratedEditionOf(bookId: String): Flow<NarratedEdition?> = version.map {
        editions().firstOrNull { it.involves(bookId) }?.let { NarratedEdition(it.narratedId, it.ebookId, it.audioId) }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun unpair(bookId: String): Unit = withContext(Dispatchers.IO + NonCancellable) {
        val edition = editions().firstOrNull { it.involves(bookId) } ?: return@withContext
        library.delete(edition.narratedId)
        job.pairDir(edition.pairId).deleteRecursively()
        version.update { it + 1 }
    }

    override suspend fun interrupted(bookId: String): PairRequest? = withContext(Dispatchers.IO) {
        findInterrupted(bookId)?.let { PairRequest(it.ebookId, it.audioId, it.title.removeSuffix(NARRATED)) }
    }

    override suspend fun discardInterrupted(bookId: String): Unit = withContext(Dispatchers.IO) {
        findInterrupted(bookId)?.let { job.pairDir(it.pairId).deleteRecursively() }
    }

    override suspend fun cleanUp(): Unit = withContext(Dispatchers.IO) {
        val active = activePairId()
        for (id in job.pairIds()) {
            if (id == active) continue
            val spec = readSpec(id)
            val keep = when {
                spec == null -> false
                spec.narratedId.isNotEmpty() -> !library.gone(spec.narratedId)
                else -> resumable(spec)
            }
            if (!keep) job.pairDir(id).deleteRecursively()
        }
        version.update { it + 1 }
    }

    /** The pair whose files this session still needs: the running job, or the failed one (Try again continues from its checkpoint). */
    private fun activePairId(): String? = when (val s = state.value) {
        is PairState.Working -> s.pairId
        is PairState.Failed -> s.pairId
        else -> null
    }

    /** A pair that never finished, on disk and not of this session's job, whose ebook or audiobook is [bookId], and that can still be resumed. */
    private suspend fun findInterrupted(bookId: String): PairSpec? {
        val active = activePairId()
        return job.pairIds().asSequence().filter { it != active }.mapNotNull { readSpec(it) }
            .filter { it.narratedId.isEmpty() && (it.ebookId == bookId || it.audioId == bookId) }
            .firstOrNull { resumable(it) }
    }

    /** Worth resuming: it has a speech checkpoint, was started within [INTERRUPTED_KEEP_MS] and both books are still on the phone. */
    private suspend fun resumable(spec: PairSpec): Boolean {
        val dir = job.pairDir(spec.pairId)
        return File(dir, "asr.jsonl").isFile &&
            System.currentTimeMillis() - File(dir, "pair.json").lastModified() < INTERRUPTED_KEEP_MS &&
            library.ebook(spec.ebookId) != null && library.audio(spec.audioId) != null
    }

    private fun PairSpec.involves(bookId: String) = bookId in listOf(ebookId, audioId, narratedId)

    /** The pairs whose narrated book is on the shelf. A read only: a record whose book is gone for good is removed by [cleanUp]; one whose book is in the trash stays. */
    private suspend fun editions(): List<PairSpec> = job.pairIds().mapNotNull { id ->
        readSpec(id)?.takeIf { it.narratedId.isNotEmpty() && library.exists(it.narratedId) }
    }

    private fun readSpec(pairId: String): PairSpec? =
        runCatching { SpecJson.decodeFromString(PairSpec.serializer(), File(job.pairDir(pairId), "pair.json").readText()) }.getOrNull()

    private fun writeSpec(spec: PairSpec) {
        job.pairDir(spec.pairId).mkdirs()
        File(job.pairDir(spec.pairId), "pair.json").writeText(SpecJson.encodeToString(PairSpec.serializer(), spec))
    }

    private fun fail(reason: PairFailure) = mutableState.update { it.reduce(PairEvent.Fail(reason)) }

    private suspend fun runJob(request: PairRequest, pairId: String) {
        val dir = job.pairDir(pairId)
        try {
            mutableNotificationsOff.value = !platform.askNotifications()
            val ebook = library.ebook(request.ebookId) ?: return fail(PairFailure.EbookMissing)
            val audio = library.audio(request.audioId) ?: return fail(PairFailure.AudioUnreadable)
            val title = "${request.title}$NARRATED"
            val spec = PairSpec(
                pairId = pairId,
                ebookPath = ebook.path,
                tracks = audio.tracks.map { PairTrack(it.path, it.name, it.mediaType) },
                title = title,
                ebookId = request.ebookId,
                audioId = request.audioId,
            )
            // A checkpoint from other files (the audiobook was replaced since) is not this job's.
            if (readSpec(pairId)?.let { old -> old.tracks.map { it.source } != spec.tracks.map { it.source } || old.ebookPath != spec.ebookPath } == true) dir.deleteRecursively()
            writeSpec(spec)
            platform.startService()
            val narrated = coroutineScope {
                val watcher = launch {
                    hub.flow(pairId).filterNotNull().collect { status ->
                        status.stage.toPairStage()?.let { s -> mutableState.update { it.reduce(PairEvent.Progress(s, status.fraction)) } }
                    }
                }
                try { job.run(spec) } finally { watcher.cancel() }
            }
            mutableState.update { it.reduce(PairEvent.Progress(PairStage.Import, 0f)) }
            // Past this point stopping would leave a book on the shelf that no record names.
            withContext(NonCancellable + Dispatchers.IO) {
                val narratedId = library.importEdition(narrated)
                if (narratedId == null) {
                    cleanFiles(dir)
                    fail(PairFailure.Failed)
                } else {
                    writeSpec(spec.copy(narratedId = narratedId, narratedTitle = title))
                    cleanFiles(dir)
                    version.update { it + 1 }
                    mutableState.update { it.reduce(PairEvent.Finish(narratedId, title)) }
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
            throw cancelled
        } catch (error: Throwable) {
            val stage = hub.lastStage(pairId)
            val reason = pairFailureOf(error, stage)
            log.w(error) { "Pairing $pairId failed ($reason) at $stage" }
            withContext(NonCancellable + Dispatchers.IO) {
                // Another book: nothing is worth keeping. Anything else keeps its speech checkpoint, so Try again continues.
                if (reason == PairFailure.NotSameBook) dir.deleteRecursively() else {
                    File(dir, "narrated.epub").delete()
                    File(dir, "narrated.epub.tmp").delete()
                }
            }
            fail(reason)
        } finally {
            hub.set(pairId, null)
        }
    }

    /** The job's files are not needed once the edition is imported: its checkpoint, the narrated EPUB and any downloaded audio. */
    private fun cleanFiles(dir: File) {
        File(dir, "narrated.epub").delete()
        File(dir, "narrated.epub.tmp").delete()
        File(dir, "asr.jsonl").delete()
        File(dir, "audio").deleteRecursively()
    }
}

private const val NARRATED = " (narrated)"

/** An interrupted pairing older than this is cleaned up instead of offered (two weeks). */
private const val INTERRUPTED_KEEP_MS = 14L * 24 * 3600 * 1000

private fun AlignStage.toPairStage(): PairStage? = when (this) {
    AlignStage.MODEL -> PairStage.Model
    AlignStage.FETCH -> PairStage.Audio
    AlignStage.SPEECH -> PairStage.Speech
    AlignStage.BUILD -> PairStage.Build
    AlignStage.DONE, AlignStage.FAILED -> null
}

/** How a pairing that threw is told to the person. [stage] is the last stage the job reported. */
internal fun pairFailureOf(error: Throwable, stage: AlignStage?): PairFailure = when {
    error is BooksDontMatch -> PairFailure.NotSameBook
    error is NotEnoughStorage || error is IOException && error.message.orEmpty().let { "ENOSPC" in it || "No space left" in it } -> PairFailure.NoSpace
    stage == AlignStage.MODEL && error is IOException -> PairFailure.ModelDownload
    stage == AlignStage.FETCH || stage == AlignStage.SPEECH -> PairFailure.AudioUnreadable
    stage == AlignStage.BUILD && (error is ZipException || error is FileNotFoundException || error is IllegalArgumentException) -> PairFailure.EbookMissing
    else -> PairFailure.Failed
}
