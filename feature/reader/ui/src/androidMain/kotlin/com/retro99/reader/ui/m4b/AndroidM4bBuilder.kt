package com.retro99.reader.ui.m4b

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import co.touchlab.kermit.Logger
import com.github.michaelbull.result.getOr
import com.retro99.books.domain.audiobook.AudiobookEstimate
import com.retro99.books.domain.audiobook.AudiobookFailure
import com.retro99.books.domain.audiobook.AudiobookMakeProgress
import com.retro99.books.domain.audiobook.AudiobookMakeRequest
import com.retro99.books.domain.audiobook.AudiobookMaker
import com.retro99.books.domain.audiobook.AudiobookOutput
import com.retro99.books.domain.audiobook.AudiobookStep
import com.retro99.books.domain.audiobook.AudiobookUploadFolder
import com.retro99.reader.ui.tts.PreparedChapterId
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
import com.retro99.server.api.AudiobookshelfBookUploader
import com.retro99.server.api.AudiobookshelfUploadFolder
import com.retro99.server.api.DetailsEditPermission
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Turns a book into one `.m4b`. Chapter audio comes from the prepared-chapter store (what exists is reused, the
 * rest is queued through [TtsChapterAudioQueue], which is itself kept alive and resumable); the sentence files are
 * then copied into one AAC track ([AndroidM4bMuxer]) and tagged ([buildM4bUdta]). The request is kept in a file
 * while the job runs, so [resumePending] takes it up again after a kill: chapters already prepared are skipped.
 */
@Single(binds = [AudiobookMaker::class])
class AndroidM4bBuilder(
    @Provided private val context: Context,
    private val queue: TtsChapterAudioQueue,
    private val uploader: AudiobookshelfBookUploader,
) : AudiobookMaker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val state = MutableStateFlow<AudiobookMakeProgress>(AudiobookMakeProgress.Idle)
    override val progress: StateFlow<AudiobookMakeProgress> = state
    private var running: Job? = null
    private val directory get() = File(context.filesDir, "m4b").apply { mkdirs() }
    private val jobFile get() = File(directory, "job.json")

    override suspend fun estimate(bookId: String, serverId: String?): AudiobookEstimate? {
        val text = queue.openBookText(bookId, serverId) ?: return null
        val (settings, voiceName) = queue.m4bVoice(text.language)
        var characters = 0L
        var unprepared = 0L
        var chapters = 0
        for (href in text.hrefs) {
            val count = text.texts(href).sumOf { it.length }.toLong()
            if (count == 0L) continue
            chapters++
            characters += count
            if (queue.m4bState(PreparedChapterId(bookId, serverId, href), settings) !is com.retro99.reader.ui.tts.PreparedChapterState.Ready) unprepared += count
        }
        val speed = queue.m4bSpeed()
        val estimate = estimateM4b(characters, unprepared, speed.audioMsPerCharacter(settings.voiceId), speed.msPerCharacter(settings.voiceId))
        return AudiobookEstimate(chapters, estimate.audioMs, estimate.sizeBytes, estimate.workMs, voiceName, queue.m4bVoiceReady(), directory.usableSpace)
    }

    override suspend fun uploadFolders(serverId: String): List<AudiobookUploadFolder>? =
        uploader.uploadFolders(serverId).getOr(null)?.map { choice ->
            AudiobookUploadFolder(choice.folder.libraryId, choice.folder.folderId, choice.folder.folderPath, choice.libraryName)
        }

    override suspend fun mayUpload(serverId: String): Boolean? = when (uploader.addPermission(serverId)) {
        DetailsEditPermission.Allowed -> true
        DetailsEditPermission.Missing -> false
        DetailsEditPermission.Unknown -> null
    }

    override fun start(request: AudiobookMakeRequest) {
        if (running?.isActive == true) return
        jobFile.writeText(M4bJobFile.encode(request.toState()))
        launch(request)
    }

    /** The state is Working before the service starts, so a second job after Done or Failed keeps it running. */
    private fun launch(request: AudiobookMakeRequest) {
        state.value = m4bStartState(request.bookId)
        M4bForegroundService.start(context)
        running = scope.launch { run(request) }
    }

    override fun resumePending(bookId: String): Boolean {
        if (running?.isActive == true) return (state.value as? AudiobookMakeProgress.Working)?.bookId == bookId
        val request = M4bJobFile.decode(jobFile.takeIf { it.exists() }?.readText())?.toRequest()?.takeIf { it.bookId == bookId } ?: return false
        launch(request)
        return true
    }

    override fun cancel() {
        val bookId = (state.value as? AudiobookMakeProgress.Working)?.bookId
        running?.cancel()
        jobFile.delete()
        File(directory, "$bookId.m4b").delete()
        state.value = AudiobookMakeProgress.Idle
        if (bookId != null) scope.launch { queue.m4bCancel(bookId, queuedHrefs.toSet()) }
    }

    private val queuedHrefs = java.util.concurrent.CopyOnWriteArraySet<String>()

    private suspend fun run(request: AudiobookMakeRequest) {
        val bookId = request.bookId
        fun fail(reason: AudiobookFailure) {
            Logger.withTag("M4b").w { "failed: $reason" }
            state.value = AudiobookMakeProgress.Failed(bookId, reason)
            jobFile.delete()
            if (request.output !is AudiobookOutput.Upload || reason == AudiobookFailure.BookNotOnDevice || reason == AudiobookFailure.NoAudio) File(directory, "$bookId.m4b").delete()
        }
        try {
            val text = queue.openBookText(bookId, request.serverId) ?: return fail(AudiobookFailure.BookNotOnDevice)
            val (settings, voiceName) = queue.m4bVoice(text.language)
            val chapters = mutableListOf<M4bChapterFiles>()
            val pending = mutableListOf<Triple<String, String?, Int>>()
            for ((index, href) in text.hrefs.withIndex()) {
                state.value = AudiobookMakeProgress.Working(bookId, AudiobookStep.Preparing, index.toLong(), text.hrefs.size.toLong())
                if (text.texts(href).isEmpty()) continue
                val title = text.titles[href]
                queuedHrefs += href
                if (!queue.prepareForM4b(bookId, request.serverId, href, title, text.language)) continue
                pending += Triple(href, title, 0)
            }
            // The store may have evicted a chapter while later ones were read: look again just before joining and prepare
            // a missing one once more.
            for ((href, title, _) in pending) {
                val id = PreparedChapterId(bookId, request.serverId, href)
                val files = queue.m4bFiles(id, settings)
                    ?: (if (queue.prepareForM4b(bookId, request.serverId, href, title, text.language)) queue.m4bFiles(id, settings) else null)
                    ?: continue
                chapters += M4bChapterFiles(title, files.map { M4bSentenceFile(it.file.toString(), it.primingUs) })
            }
            if (chapters.isEmpty()) return fail(AudiobookFailure.NoAudio)
            state.value = AudiobookMakeProgress.Working(bookId, AudiobookStep.Joining, 0, chapters.size.toLong())
            val file = File(directory, "$bookId.m4b")
            val audio = withContext(Dispatchers.IO) {
                AndroidM4bMuxer().mux(file, chapters) { done -> state.value = AudiobookMakeProgress.Working(bookId, AudiobookStep.Joining, done.toLong(), chapters.size.toLong()) }
            }
            val metadata = M4bMetadata(request.title, request.authors, m4bNarrator(voiceName))
            val marks = buildM4bChapterMarks(audio)
            writeM4bAtoms(file, buildM4bUdta(marks, metadata, request.coverUrl?.let { cover(it) }), marks, audio.sumOf { it.durationMs })
            deliver(request, file)
        } catch (cancelled: CancellationException) {
            File(directory, "$bookId.m4b").delete()
            throw cancelled
        } catch (error: Exception) {
            Logger.withTag("M4b").e(error) { "m4b failed" }
            fail(AudiobookFailure.Failed)
        }
    }

    private suspend fun deliver(request: AudiobookMakeRequest, file: File) {
        val bookId = request.bookId
        when (val output = request.output) {
            AudiobookOutput.SaveToDevice -> {
                state.value = AudiobookMakeProgress.Working(bookId, AudiobookStep.Saving, 0, file.length())
                val where = withContext(Dispatchers.IO) { saveToDownloads(file, m4bFileName(request.title)) }
                state.value = AudiobookMakeProgress.Done(bookId, output, where)
            }
            AudiobookOutput.Share -> {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        null,
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                state.value = AudiobookMakeProgress.Done(bookId, output, file.name)
            }
            is AudiobookOutput.Upload -> {
                val total = file.length()
                state.value = AudiobookMakeProgress.Working(bookId, AudiobookStep.Uploading, 0, total)
                val failure = uploadM4b(
                    uploader, output.serverId, AudiobookshelfUploadFolder(output.folder.libraryId, output.folder.folderId, output.folder.folderPath),
                    request.title, request.authors, file.absolutePath,
                ) { sent -> state.value = AudiobookMakeProgress.Working(bookId, AudiobookStep.Uploading, sent, total) }
                if (failure != null) {
                    state.value = AudiobookMakeProgress.Failed(bookId, failure)
                } else {
                    state.value = AudiobookMakeProgress.Done(bookId, output, output.folder.folderPath)
                    file.delete()
                }
            }
        }
        jobFile.delete()
    }

    private fun saveToDownloads(file: File, name: String): String {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "audio/mp4")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Parrot")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) { "Downloads refused the file" }
        try {
            resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        return "${Environment.DIRECTORY_DOWNLOADS}/Parrot/$name"
    }

    /** The cover as JPEG, at most 1000 pixels wide; null when it cannot be had (the file then has none). */
    private suspend fun cover(url: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = if (url.startsWith("http")) {
                URL(url).openConnection().apply { connectTimeout = COVER_TIMEOUT_MS; readTimeout = COVER_TIMEOUT_MS }.getInputStream().use { it.readCapped(COVER_MAX_BYTES) }
            } else {
                File(Uri.parse(url).path ?: url).inputStream().use { it.readCapped(COVER_MAX_BYTES) }
            } ?: return@runCatching null
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            val scaled = if (bitmap.width > 1000) Bitmap.createScaledBitmap(bitmap, 1000, bitmap.height * 1000 / bitmap.width, true) else bitmap
            ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        }.getOrNull()
    }
}

private fun AudiobookMakeRequest.toState() = M4bJobState(
    bookId, serverId, title, authors, coverUrl = coverUrl,
    output = when (val o = output) {
        AudiobookOutput.SaveToDevice -> M4bOutput.SaveToDevice
        AudiobookOutput.Share -> M4bOutput.Share
        is AudiobookOutput.Upload -> M4bOutput.Upload(o.serverId, o.folder.libraryId, o.folder.folderId, o.folder.folderPath)
    },
)

private fun M4bJobState.toRequest() = AudiobookMakeRequest(
    bookId, serverId, title, authors, coverUrl,
    when (val o = output) {
        M4bOutput.SaveToDevice -> AudiobookOutput.SaveToDevice
        M4bOutput.Share -> AudiobookOutput.Share
        is M4bOutput.Upload -> AudiobookOutput.Upload(o.serverId, AudiobookUploadFolder(o.libraryId, o.folderId, o.folderPath, ""))
    },
)

private const val COVER_TIMEOUT_MS = 10_000
private const val COVER_MAX_BYTES = 5 * 1024 * 1024

/** The stream's bytes, or null when it holds more than [cap]. */
internal fun java.io.InputStream.readCapped(cap: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        out.write(buffer, 0, n)
        if (out.size() > cap) return null
    }
}
