package com.retro99.books.data

import com.retro99.books.domain.model.BookType
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Reads an audio file's length; null when the file cannot be read. */
interface AudioTrackDurationMeasurer {
    suspend fun measureMs(path: String): Long?
}

/** Stores the length of every library audiobook track not yet measured. */
@Single
class LibraryAudiobookDurations internal constructor(
    @Provided private val tracksDatabase: LibraryAudioTracksDatabase,
    @Provided private val deviceFilesDatabase: DeviceFilesDatabase,
    private val measurer: AudioTrackDurationMeasurer,
) {
    suspend fun measureMissing(libraryBookId: String) {
        val folder = deviceFilesDatabase.getDeviceFile(libraryBookId, BookType.AUDIOBOOK.value)?.filePath ?: return
        tracksDatabase.getTracks(libraryBookId)
            .filter { track -> track.durationMs == null }
            .forEach { track ->
                measurer.measureMs("$folder/${track.fileName}")?.let { ms ->
                    tracksDatabase.setTrackDuration(libraryBookId, track.trackIndex, ms)
                }
            }
    }
}
