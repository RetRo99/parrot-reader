package com.retro99.reader.domain.audio

import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.durationsMsWhenAllMeasured
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Each audio file's length: cached from the server (Audiobookshelf), or measured on this device
 * for a library audiobook. Null when any is unknown.
 */
@Factory
class GetAudioTrackDurationsUseCase(
    @Provided private val booksDatabase: BooksDatabase,
    @Provided private val libraryAudioTracks: LibraryAudioTracksDatabase,
) {
    suspend operator fun invoke(serverId: String, bookUuid: String): List<Long>? =
        booksDatabase.getBookByServerAndUuid(serverId, bookUuid)?.audioTrackDurationsMs
            // A library book's uuid is its library book id.
            ?: libraryAudioTracks.getTracks(bookUuid).durationsMsWhenAllMeasured()
}
