package com.retro99.reader.ui.audiobook

import co.touchlab.kermit.Logger
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.reader.domain.audio.GetAudiobookChaptersUseCase
import com.retro99.reader.domain.audio.chooseChapters
import com.retro99.reader.domain.audio.embeddedChapters
import com.retro99.reader.domain.audio.rememberChapters
import com.retro99.server.api.ServerType
import com.retro99.server.api.audio.AudioChapter
import com.retro99.translations.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import resources.translations.audiobook_chapter_number

/** Finds an audiobook's chapters for the player screen and for a queued book started without one. */
@Single
class AudiobookChapterLoader(
    @Provided private val host: AudiobookPlaybackHost,
    @Provided private val getChapters: GetAudiobookChaptersUseCase,
    @Provided private val preferences: com.retro99.preferences.api.Preferences,
) {
    /**
     * The chapters of [book], whose files are [files] (named [trackTitles], [trackDurationsMs] long when known),
     * each with a title; empty when it has none. Never fails: chapters are an extra over the files.
     */
    suspend fun load(
        book: BookDomainModel?,
        serverId: String,
        bookUuid: String,
        files: List<String>,
        trackTitles: List<String>,
        trackDurationsMs: List<Long>?,
    ): List<AudioChapter> = try {
        val server = if (book?.serverType == ServerType.Audiobookshelf) getChapters.fromServer(serverId, bookUuid) else emptyList()
        // Reading the files is blocking work.
        val chapters = withContext(Dispatchers.Default) {
            chooseChapters(server, trackDurationsMs?.sum()) { embeddedChapters(files, trackTitles, trackDurationsMs, host::openTrackFile) }
        }
        rememberChapters(preferences, serverId, bookUuid, chapters)
        chapters.mapIndexed { index, chapter ->
            if (chapter.title.isBlank()) chapter.copy(title = getString(StringRes.audiobook_chapter_number, index + 1)) else chapter
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(e) { "Could not read the audiobook's chapters; showing its files" }
        emptyList()
    }
}
