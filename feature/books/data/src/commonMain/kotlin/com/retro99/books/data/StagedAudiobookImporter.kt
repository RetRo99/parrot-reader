package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.onSuccess
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.source.AddedLibraryFile
import com.retro99.books.data.source.ImportedAudioTrack
import com.retro99.books.data.source.ImportedAudiobookCandidate
import com.retro99.books.data.source.LibraryLocalSource
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryAudioTrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException

/** A staged audiobook file, in the order it plays. */
data class StagedAudioTrack(
    val stagedPath: String,
    /** The file's own extension (mp3, m4a, m4b), kept on the library file. */
    val extension: String,
)

/**
 * What the library book is called. [sourceBookId] is where it came from (an Audiobookshelf
 * item, say); the library book always gets a new id of its own.
 */
data class AudiobookMetadata(
    val title: String,
    val author: String?,
    val coverBytes: ByteArray? = null,
    val origin: String = DeviceFileEntity.ORIGIN_IMPORT,
    val sourceBookId: String? = null,
    val narrator: String? = null,
    val series: String? = null,
    val seriesPart: String? = null,
)

/** The library's disk has [freeBytes]; a move that has to copy needs [neededBytes]. The staged files stay. */
class NotEnoughSpaceToMove(val neededBytes: Long, val freeBytes: Long) :
    Exception("No space left: moving needs $neededBytes bytes, $freeBytes are free")

/**
 * Turns staged audiobook tracks into a library audiobook (docs/library-audiobooks-plan.md §2):
 * hashes them, hands them to [LibraryLocalSource] (which moves them in under
 * the import journal), then measures the track lengths it can.
 */
@Single
class StagedAudiobookImporter internal constructor(
    @Provided private val libraryLocalSource: LibraryLocalSource,
    @Provided private val fileStore: BookFileTransferFileStore,
    private val durations: LibraryAudiobookDurations,
    @Provided private val transferManager: BookFileTransferManager,
) {

    /** The library book that holds an audiobook with this hash ([trackListHash]), or null. */
    suspend fun findOnDevice(contentHash: String): String? =
        libraryLocalSource.findBookWithDeviceFile(AUDIOBOOK_CONTENT_HASH_ALGORITHM, contentHash)

    suspend fun importStagedTracks(
        tracks: List<StagedAudioTrack>,
        metadata: AudiobookMetadata,
        addToLibraryBookId: String? = null,
    ): AppResult<AddedLibraryFile> = try {
        withContext(Dispatchers.IO) { import(tracks, metadata, addToLibraryBookId) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Err(AppError.UnknownError(e))
    }

    private suspend fun import(
        staged: List<StagedAudioTrack>,
        metadata: AudiobookMetadata,
        addToLibraryBookId: String?,
    ): AppResult<AddedLibraryFile> {
        require(staged.isNotEmpty()) { "An audiobook needs at least one track" }
        val tracks = staged.map { track ->
            val extension = track.extension.lowercase()
            require(extension.isNotEmpty() && extension.length <= 8 && extension.all(Char::isLetterOrDigit)) {
                "Not a track extension: ${track.extension}"
            }
            ImportedAudioTrack(
                stagedPath = track.stagedPath,
                extension = extension,
                sizeBytes = fileStore.size(track.stagedPath),
                contentHash = fileStore.contentHash(track.stagedPath),
            )
        }
        // No space check here: the move is a rename (no second copy). A store that has to copy instead
        // checks the space itself and throws [NotEnoughSpaceToMove] with the staged tracks untouched (QA-BUG-2119).
        return libraryLocalSource.addStagedAudiobook(
            ImportedAudiobookCandidate(
                tracks = tracks,
                contentHash = trackListHash(tracks),
                contentHashAlgorithm = AUDIOBOOK_CONTENT_HASH_ALGORITHM,
                metadata = metadata,
                addToLibraryBookId = addToLibraryBookId,
            ),
        ).onSuccess { added ->
            try {
                durations.measureMissing(added.libraryBookId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The book is in; the player measures what is still missing when it plays.
            }
            // New tracks for a book Parrot Cloud may hold others of: it goes up again to match.
            if (!added.isNewBook) {
                try {
                    transferManager.backUpReplacedAudiobook(added.libraryBookId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The book is in; its Parrot Cloud state shows what is not backed up.
                }
            }
        }
    }
}

/** The library file name of the track at [index] (from 0): 0001.mp3, 0002.m4a... */
internal fun audioTrackFileName(index: Int, extension: String): String =
    (index + 1).toString().padStart(4, '0') + "." + extension

/**
 * One hash for the whole audiobook, so the same tracks again find the same book: SHA-256 over
 * "0001.mp3<TAB>size<TAB>sha256" lines joined by newlines.
 */
fun trackListHash(tracks: List<ImportedAudioTrack>): String =
    trackLinesHash(
        tracks.mapIndexed { index, track ->
            "${audioTrackFileName(index, track.extension)}\t${track.sizeBytes}\t${track.contentHash}"
        },
    )

/**
 * The same hash from track rows. The line names are the canonical ones (0001.mp3...) whatever the rows are called, so a
 * download that saved its tracks as 01.mp3, or as 01 with no extension, hashes by the same rule as an import.
 */
internal fun trackRowsHash(tracks: List<LibraryAudioTrackEntity>): String =
    trackLinesHash(
        tracks.mapIndexed { index, track ->
            "${audioTrackFileName(index, track.fileName.substringAfterLast('.', ""))}\t${track.sizeBytes}\t${track.contentHash}"
        },
    )

/** The hash an audiobook kept before stage S3 was recorded with: its lines named the saved files (`01`), not the import's names. */
internal fun legacyTrackRowsHash(tracks: List<LibraryAudioTrackEntity>): String =
    trackLinesHash(tracks.map { track -> "${track.fileName}\t${track.sizeBytes}\t${track.contentHash}" })

private fun trackLinesHash(lines: List<String>): String =
    sha256(lines.joinToString("\n").encodeToByteArray()).toHexString()
