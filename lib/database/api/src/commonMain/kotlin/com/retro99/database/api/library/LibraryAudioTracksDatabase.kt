package com.retro99.database.api.library

import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.coroutines.flow.Flow

/** One track of a library book's audiobook on this device. [durationMs] is null until measured. */
data class LibraryAudioTrackEntity(
    val libraryBookId: String,
    /** 0-based play order. */
    val trackIndex: Int,
    /** The file's name inside the book's audiobook folder ('0001.mp3'). */
    val fileName: String,
    val sizeBytes: Long,
    /** SHA-256 of the track's bytes. */
    val contentHash: String,
    val durationMs: Long?,
)

/** A library audiobook is a folder (its `device_files` row, media type `audiobook`) of these tracks. */
interface LibraryAudioTracksDatabase {
    fun observeAllTracks(): Flow<List<LibraryAudioTrackEntity>>

    suspend fun getTracks(libraryBookId: String): List<LibraryAudioTrackEntity>

    suspend fun setTrackDuration(libraryBookId: String, trackIndex: Int, durationMs: Long)

    /** A new book with its audiobook device file, its tracks and its outbox upsert, in one transaction. */
    suspend fun insertImportedAudiobook(
        book: LibraryBookEntity,
        file: DeviceFileEntity,
        tracks: List<LibraryAudioTrackEntity>,
        outboxEntry: SyncOutboxEntry,
    )

    /** An existing book's audiobook device file and tracks, replacing any it had, in one transaction. */
    suspend fun attachAudiobook(file: DeviceFileEntity, tracks: List<LibraryAudioTrackEntity>)
}

/** Every track's length in play order; null until each one is measured. */
fun List<LibraryAudioTrackEntity>.durationsMsWhenAllMeasured(): List<Long>? =
    sortedBy(LibraryAudioTrackEntity::trackIndex)
        .map(LibraryAudioTrackEntity::durationMs)
        .takeIf { durations -> durations.isNotEmpty() && null !in durations }
        ?.filterNotNull()
