package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import co.touchlab.kermit.Logger
import com.retro99.base.file.safeFileName
import com.retro99.books.domain.model.BookKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import kotlin.random.Random
import kotlin.time.Clock

internal fun TtsVoice.isChapterExportVoice(acceptedSupertonicTerms: Boolean): Boolean =
    !requiresNetwork && !needsDownload && !id.isEndpointVoice() && !id.isOwnVoice() &&
        (!id.isSupertonicVoice() || acceptedSupertonicTerms)

/**
 * Keeps a finished export in cache while the system's asynchronous file picker uses it, until
 * [discardChapterAudioExport]. Starts by deleting what an earlier, killed export left, except the folders of [keep],
 * the files copies are still reading.
 */
internal suspend fun renderChapterAudioExport(
    cacheDirectory: Path,
    fileTitle: String,
    encoder: TtsPreparedAudioEncoder,
    keep: Set<Path> = emptySet(),
    writeWave: suspend (Path) -> Unit,
): Path {
    val fs = systemFileSystem
    val exports = cacheDirectory / EXPORTS_FOLDER
    val directory = exports / Random.nextLong().toULong().toString()
    val wav = directory / "chapter.wav"
    var created = false
    var finished = false
    try {
        return withContext(Dispatchers.IO) {
            fs.createDirectories(exports)
            // One export at a time, and a finished one is deleted when its dialog closes: whatever is here now
            // belongs to an export that was killed, whatever its age.
            fs.list(exports).forEach { child ->
                if (keep.none { it.parent == child }) runCatching { fs.deleteRecursively(child) }
            }
            fs.createDirectory(directory, mustCreate = true)
            created = true
            fs.write(wav, mustCreate = true) {}
            val name = fileTitle.take(70).safeFileName().trim('_').ifBlank { "chapter" }
            val output = directory / "$name.$PREPARED_AUDIO_EXTENSION"
            writeWave(wav)
            val result = encoder.encode(wav, output)
            check(result is PreparedAudioEncoding.Success && result.file == output && output.existsNonEmpty()) {
                "The chapter encoder produced no M4A file"
            }
            fs.delete(wav)
            output
        }.also { finished = true }
    } finally {
        if (created && !finished) withContext(NonCancellable + Dispatchers.IO) {
            runCatching { fs.deleteRecursively(directory) }
        }
    }
}

/** Deletes a finished export and its folder once the reader is done with it; never a file outside the export folders. */
internal fun discardChapterAudioExport(file: Path) {
    val folder = file.parent ?: return
    if (folder.parent?.name != EXPORTS_FOLDER) return
    runCatching { systemFileSystem.deleteRecursively(folder) }
}

/**
 * What keeps Parrot working while a chapter is exported with the app in the background, and shows its progress with a
 * Cancel. Android: a foreground service and its notification. Nothing here knows about a platform.
 */
interface ChapterExportKeepAlive {
    /** The person pressed Cancel in the notification. */
    val cancelRequests: Flow<Unit>

    /** An export began. Called once while any export runs. */
    fun start()

    fun update(completed: Int, total: Int)

    /** No export runs any more (done, failed or cancelled). */
    fun stop()
}

/**
 * Deletes the exports an earlier run left, killed before its dialog closed; a folder that is not there is fine.
 * A folder changed less than [spareYoungerThanMillis] ago stays: a Save copy or a share may still be using its file
 * after a restart, and the next start removes it if it was a real leftover.
 */
fun purgeChapterExportLeftovers(
    cacheDirectory: Path,
    nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    spareYoungerThanMillis: Long = SPARE_YOUNGER_THAN_MILLIS,
) {
    val fs = systemFileSystem
    val exports = cacheDirectory / EXPORTS_FOLDER
    if (!fs.exists(exports)) return
    fs.list(exports).forEach { child ->
        val changed = runCatching { fs.metadata(child).lastModifiedAtMillis }.getOrNull()
        if (changed == null || nowMillis - changed >= spareYoungerThanMillis) runCatching { fs.deleteRecursively(child) }
    }
}

/**
 * One chapter export at a time: a new one waits for the cancelled one to unwind, and only the newest reports.
 * [keepAlive] runs from the first export's start until the last one has unwound, whatever ended it.
 */
internal class ChapterAudioExportJobs(
    private val scope: CoroutineScope,
    private val keepAlive: ChapterExportKeepAlive? = null,
    onCancelRequested: () -> Unit = {},
) {
    private var job: Job? = null
    private var latest = 0
    private var active = 0

    init {
        keepAlive?.let { alive ->
            scope.launch { alive.cancelRequests.collect { if (active > 0) onCancelRequested() } }
        }
    }

    fun isLatest(run: Int) = run == latest

    fun start(block: suspend (run: Int) -> Unit) {
        val previous = job
        val run = ++latest
        if (active++ == 0) {
            // Refused (Android 12+ background start, a missing permission): the export runs without the notification,
            // which only keeps it alive while Parrot is in front. The count stays right so the next export asks again.
            try {
                keepAlive?.start()
            } catch (error: Exception) {
                Logger.w(error, tag = "ChapterAudioExport") { "The export keep-alive could not start" }
            }
        }
        // ATOMIC: a cancel before the first step still runs the finally, or the keep-alive would never stop.
        job = scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                previous?.cancelAndJoin()
                block(run)
            } finally {
                if (--active == 0) keepAlive?.stop()
            }
        }
    }

    fun progress(run: Int, completed: Int, total: Int) {
        if (isLatest(run)) keepAlive?.update(completed, total)
    }

    fun cancel() {
        latest++
        job?.cancel()
    }
}

/**
 * Keeps the saved file until the system's copy of it has ended: Close pressed in the middle must not delete the
 * file under the copy (QA-BUG-0887 review), so the delete waits for [finishSave]. Each save has an id, so a late
 * callback of an ended save changes nothing of a newer one.
 */
internal class ChapterExportSaveGuard {
    private class Save(val file: Path, var closed: Boolean = false)

    private val saves = mutableMapOf<Int, Save>()
    private var lastId = 0

    /** The files copies are reading now. */
    val savingFiles: Set<Path> get() = saves.values.map { it.file }.toSet()

    /** Null while a save of [file] is running: a second Save arriving before the state updates must not open a second picker. */
    fun beginSave(file: Path): Int? {
        if (saves.values.any { it.file == file }) return null
        saves[++lastId] = Save(file)
        return lastId
    }

    /** False for a save that already ended: its callback is stale. */
    fun isActive(id: Int): Boolean = id in saves

    /** Close was pressed on [file]: true when it may be deleted now. */
    fun close(file: Path): Boolean {
        val reading = saves.values.filter { it.file == file }
        reading.forEach { it.closed = true }
        return reading.isEmpty()
    }

    /** Save [id] ended: the file to delete now (Close was pressed meanwhile), or null. */
    fun finishSave(id: Int): Path? {
        val save = saves.remove(id) ?: return null
        return if (save.closed) save.file else null
    }

    /** The reader is going away holding [file]: true when it may be deleted now. */
    fun mayDeleteWhenCleared(file: Path): Boolean = saves.values.none { it.file == file }
}

/**
 * Export needs the read-aloud (neural or system voice) mode of an EPUB. Whether read-aloud is playing right now
 * is deliberately not an input: on the Samsung S24 (2026-11-17) a Kokoro export ran at about the same speed beside
 * live Kokoro read-aloud, which kept its position, with no buffering and no crash, so playing never blocks it.
 */
internal fun canExportChapterAudio(isTtsReadAloud: Boolean, bookKind: BookKind): Boolean =
    isTtsReadAloud && bookKind == BookKind.EPUB

private const val EXPORTS_FOLDER = "chapter-exports"

/** An hour covers a slow Save to a cloud folder or a recipient app still reading; a real leftover waits at most one more start. */
private const val SPARE_YOUNGER_THAN_MILLIS = 60 * 60 * 1000L
