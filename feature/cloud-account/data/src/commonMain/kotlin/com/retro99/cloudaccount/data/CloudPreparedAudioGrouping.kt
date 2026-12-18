package com.retro99.cloudaccount.data

import com.retro99.cloudaccount.domain.CloudPreparedAudioBook
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

internal const val PREPARED_AUDIO_MEDIA_TYPE = "tts_prepared_audio"

/** One of the owner's cloud_book_files rows, read under RLS. */
@Serializable
internal data class CloudFileRow(
    val id: String,
    @SerialName("cloud_book_id") val cloudBookId: String,
    @SerialName("media_type") val mediaType: String,
    val status: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("orphan_object_counted") val orphanObjectCounted: Boolean = false,
    @SerialName("orphan_object_bytes") val orphanObjectBytes: Long = 0,
)

/** Groups the owner's file rows into books with prepared audio. */
internal fun groupPreparedAudio(
    files: List<CloudFileRow>,
    titles: Map<String, String>,
    covers: Map<String, String>,
    // book_has_available_backup, minus its blocklist check, which the owner cannot read.
    inCloud: Set<String> = files.filter { it.mediaType != PREPARED_AUDIO_MEDIA_TYPE && it.status == STATUS_AVAILABLE }
        .mapTo(HashSet()) { it.cloudBookId },
): List<CloudPreparedAudioBook> {
    return files
        // Counted as get_storage_usage counts them, so the total matches the storage card.
        .filter { it.mediaType == PREPARED_AUDIO_MEDIA_TYPE && (it.status in COUNTED_STATUSES || it.orphanObjectCounted) }
        .groupBy { it.cloudBookId }
        .map { (bookId, rows) ->
            val live = bookId in inCloud
            // Only 'deleting' rows are being removed; available audio of a deleted book is still deletable (F3).
            val deletable = rows.filter { it.status == STATUS_AVAILABLE }
            CloudPreparedAudioBook(
                cloudBookId = bookId,
                title = titles[bookId],
                coverPath = if (live) covers[bookId] else null,
                chapterCount = rows.size,
                bytes = rows.sumOf { it.countedBytes },
                bookInCloud = live,
                deletableFileIds = deletable.map { it.id },
                deletableBytes = deletable.sumOf { it.countedBytes },
            )
        }
        .sortedWith(compareByDescending<CloudPreparedAudioBook> { it.bookInCloud }.thenByDescending { it.bytes })
}

private const val STATUS_AVAILABLE = "available"
private val COUNTED_STATUSES = setOf(STATUS_AVAILABLE, "deleting")

private val CloudFileRow.countedBytes: Long get() = if (orphanObjectCounted) orphanObjectBytes else sizeBytes

/** Deletes the book's audio through [deleteFile], the existing per-file delete. */
internal suspend fun deletePreparedAudioFiles(
    book: CloudPreparedAudioBook,
    deleteFile: suspend (cloudBookFileId: String) -> Unit,
): Unit = book.deletableFileIds.forEach { deleteFile(it) }
