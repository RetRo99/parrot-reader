package com.retro99.books.data.audio

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.books.data.AudiobookMetadata
import com.retro99.books.data.NotEnoughSpaceToMove
import com.retro99.books.data.StagedAudioTrack
import com.retro99.books.data.StagedAudiobookImporter
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.base.file.AudioFormat
import com.retro99.books.domain.AUDIO_EXTENSIONS
import com.retro99.books.domain.AudiobookDraft
import com.retro99.books.domain.AudiobookFolderPlan
import com.retro99.books.domain.AudiobookImportManager
import com.retro99.books.domain.AudiobookImportOutcome
import com.retro99.books.domain.AudiobookImportProgress
import com.retro99.books.domain.isAudioFileName
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.isDirectory
import io.github.vinceglb.filekit.list
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.readBytes
import io.github.vinceglb.filekit.size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.io.RawSource
import kotlinx.io.buffered
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.random.Random

/** One audio file to copy in: [relativeName] is its path inside the book (the order when no tag gives one). */
internal class AudioInput(
    val name: String,
    val relativeName: String,
    val size: Long,
    val open: () -> RawSource,
)

/** Copy chunk: the only memory a file of any size costs. */
internal const val COPY_CHUNK_BYTES = 1024 * 1024

private const val MAX_FOLDER_COVER_BYTES = 8L * 1024 * 1024

/** The adds-your-own-audiobook import (docs: feat-audio-import PLAN). Android and iPhone; the web keeps no audiobooks. */
@Single(binds = [AudiobookImportManager::class])
class AudiobookImportManagerImpl internal constructor(
    @Provided private val fileStore: BookFileTransferFileStore,
    private val importer: StagedAudiobookImporter,
) : AudiobookImportManager {

    override suspend fun planPickedFiles(files: List<PlatformFile>): List<AudiobookDraft> = withContext(Dispatchers.IO) {
        groupPicked(files.map { it to it.name }).map { group ->
            val names = group.map { it.name }
            AudiobookDraft(
                title = if (group.size == 1) nameAsTitle(names.single()) else commonNamePrefix(names.map(::nameAsTitle)) ?: nameAsTitle(names.first()),
                files = group,
                totalBytes = group.sumOf { maxOf(0L, it.sizeOrUnknown()) },
            )
        }
    }

    override suspend fun planFolder(folder: PlatformFile): AudiobookFolderPlan = withContext(Dispatchers.IO) {
        val scan = walkFolder(
            root = folder,
            list = { dir -> try { dir.list() } catch (_: Exception) { emptyList() } },
            isDirectory = { it.isDirectory() },
            nameOf = { it.name },
            sizeOf = { it.sizeOrUnknown() },
            isAudio = ::isAudioFileName,
        )
        val drafts = groupFolder(folder.name, scan.files).map { book ->
            val ordered = book.files.sortedWith { x, y -> naturalCompare(book.relativeName(x), book.relativeName(y)) }
            AudiobookDraft(
                title = nameAsTitle(book.name),
                files = ordered.map { it.item },
                totalBytes = ordered.sumOf { maxOf(0L, it.size) },
                trackPaths = ordered.map { book.relativeName(it) },
                coverFile = scan.covers[book.folders],
            )
        }
        AudiobookFolderPlan(drafts, scan.leftOut)
    }

    override suspend fun import(
        drafts: List<AudiobookDraft>,
        onProgress: (AudiobookImportProgress) -> Unit,
    ): List<AudiobookImportOutcome> = withContext(Dispatchers.IO) {
        val total = drafts.sumOf { it.totalBytes }
        var done = 0L
        drafts.mapIndexed { index, draft ->
            val paths = draft.trackPaths.takeIf { it.size == draft.files.size } ?: draft.files.map { it.name }
            val inputs = draft.files.mapIndexed { i, file ->
                AudioInput(file.name, paths[i], file.sizeOrUnknown()) { file.openAudioSource() }
            }
            importBook(
                title = draft.title,
                folderName = draft.title.takeIf { draft.files.size > 1 },
                tracks = inputs,
                folderCover = { draft.coverFile?.takeIf { it.sizeOrUnknown() in 0..MAX_FOLDER_COVER_BYTES }?.readBytes() },
                onBytes = { bytes ->
                    done += bytes
                    onProgress(AudiobookImportProgress(draft.title, done, total, index, drafts.size))
                },
                onFinishing = { onProgress(AudiobookImportProgress(draft.title, done, total, index, drafts.size, finishing = true)) },
            )
        }
    }

    /** Stages [tracks] (streamed), orders them by their tags, and hands them to the library importer. */
    internal suspend fun importBook(
        title: String,
        folderName: String?,
        tracks: List<AudioInput>,
        folderCover: suspend () -> ByteArray?,
        onBytes: (Long) -> Unit,
        onFinishing: () -> Unit = {},
    ): AudiobookImportOutcome {
        val staged = mutableListOf<Pair<AudioInput, String>>()
        try {
            // Staging copies the tracks on the disk the library lives on and moving them in is a rename, so the
            // space is checked once, here, before anything is copied.
            // A size that could not be read (-1) is left out of the sum: the rest are a lower bound and the copy itself reports a full disk.
            val needed = tracks.sumOf { maxOf(0L, it.size) }
            val free = fileStore.freeSpaceBytes()
            if (free != null && free < needed) return AudiobookImportOutcome.Failed(title, noSpace = true)
            for (track in tracks) {
                val path = fileStore.stagingPath("audio-" + Random.nextLong().toULong().toString(16))
                staged += track to path
                fileStore.truncate(path)
                copyStreaming(track.open(), COPY_CHUNK_BYTES, { offset, bytes -> fileStore.write(path, offset, bytes) }, onBytes)
            }
            // Reading the tags, hashing every track and filing them take a while with no byte count to show.
            onFinishing()
            val planned = staged.map { (input, path) ->
                PlannedTrack(input to path, input.relativeName, readAudioTags(StoreRangeSource(fileStore, path, fileStore.size(path))))
            }
            val ordered = orderTracks(planned)
            val extensions = ordered.associate { it.item.second to trackExtension(it.item.first.name, it.item.second) }
            val book = deriveBook(ordered, folderName)
            val cover = pickCover(ordered.map { it.tags.cover }, folderCover)
            val result = importer.importStagedTracks(
                tracks = ordered.map { StagedAudioTrack(it.item.second, extensions.getValue(it.item.second)) },
                metadata = AudiobookMetadata(
                    title = book.title.ifBlank { title },
                    author = book.author,
                    coverBytes = cover,
                    narrator = book.narrator,
                    series = book.series,
                    seriesPart = book.seriesPart,
                ),
            )
            val added = result.get()
                ?: return failure(book.title, result.getError())
            return if (added.isNewBook) {
                AudiobookImportOutcome.Added(book.title, added.libraryBookId)
            } else {
                AudiobookImportOutcome.AlreadyOnShelf(book.title, added.libraryBookId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return AudiobookImportOutcome.Failed(title, noSpace = e.isNoSpaceLeft())
        } finally {
            // The library importer removes what it took; what is left (a failure at any step) goes here.
            staged.forEach { (_, path) -> runCatching { fileStore.delete(path) } }
        }
    }

    /** The file's own extension; a shared file with none gets the one its first bytes name (else mp3). */
    private suspend fun trackExtension(name: String, stagedPath: String): String {
        val own = name.substringAfterLast('.', "").lowercase()
        if (own in AUDIO_EXTENSIONS) return own
        return AudioFormat.detect(fileStore.readRange(stagedPath, 0, 12))?.extension ?: "mp3"
    }

    private suspend fun failure(title: String, error: AppError?): AudiobookImportOutcome {
        val cause = (error as? AppError.UnknownError)?.throwable
        return AudiobookImportOutcome.Failed(title, noSpace = cause is NotEnoughSpaceToMove || cause?.isNoSpaceLeft() == true)
    }
}

/** The file's size, or -1 when it cannot be read: unknown is never counted as empty. */
private fun PlatformFile.sizeOrUnknown(): Long = try { size() } catch (_: Exception) { -1L }

internal fun Throwable.isNoSpaceLeft(): Boolean =
    generateSequence(this) { it.cause }.take(8).any { e ->
        e.message?.let { it.contains("no space left", ignoreCase = true) || it.contains("ENOSPC") } == true
    }

private class StoreRangeSource(
    private val store: BookFileTransferFileStore,
    private val path: String,
    override val size: Long,
) : RangeSource {
    override suspend fun read(offset: Long, length: Int): ByteArray = store.readRange(path, offset, length)
}

/**
 * Copies [source] to [write] in chunks of at most [chunkBytes], each filled before it is written. Nothing larger
 * than one chunk is ever held, whatever the file's size. Returns the bytes copied.
 */
internal suspend fun copyStreaming(
    source: RawSource,
    chunkBytes: Int,
    write: suspend (offset: Long, bytes: ByteArray) -> Unit,
    onBytes: (Long) -> Unit,
): Long {
    var offset = 0L
    val buffer = ByteArray(chunkBytes)
    source.buffered().use { input ->
        while (true) {
            currentCoroutineContext().ensureActive()
            var filled = 0
            while (filled < buffer.size) {
                val n = input.readAtMostTo(buffer, filled, buffer.size)
                if (n < 0) break
                filled += n
            }
            if (filled == 0) break
            write(offset, if (filled == buffer.size) buffer else buffer.copyOf(filled))
            offset += filled
            onBytes(filled.toLong())
            if (filled < buffer.size) break
        }
    }
    return offset
}
