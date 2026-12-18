package com.retro99.reader.domain.audio

import com.github.michaelbull.result.getOrElse
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.audio.AudioChapter
import com.retro99.server.api.audio.ByteSource
import com.retro99.server.api.audio.EmbeddedChapters
import com.retro99.server.api.audio.chaptersAcrossTracks
import com.retro99.server.api.audio.normalizeChapters
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * An audiobook's chapters on its timeline. The server's list when it gives one (Audiobookshelf, asked
 * when the player opens and kept for offline), else the chapters inside the files, else none (the
 * player then shows files). Fewer than two chapters are none.
 */
@Factory
class GetAudiobookChaptersUseCase(
    @Provided private val repositories: AuthenticatedRepositoryProvider,
    @Provided private val preferences: Preferences,
) {
    /** The server's chapters for the book: asked now and kept, the kept ones when it cannot be asked; empty when it lists none. */
    suspend fun fromServer(serverId: String, bookUuid: String): List<AudioChapter> {
        val key = PreferencesKey.AudiobookChapters(serverId, bookUuid)
        val answer = try {
            repositories.getBooksRepository(serverId)?.fetchBookFromServer(bookUuid)?.getOrElse { null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (answer == null) return preferences.getObject<List<AudioChapter>>(key).orEmpty()
        // A full or broken store must not stop the chapters showing now.
        runCatching { if (answer.audioChapters.isEmpty()) preferences.remove(key) else preferences.putObject(key, answer.audioChapters) }
        return answer.audioChapters
    }
}

/**
 * The chapters the player uses: [server]'s when it has some, else the files' own from [embedded]
 * (read only then). [totalMs], the book's length when known, closes the last chapter.
 */
fun chooseChapters(server: List<AudioChapter>, totalMs: Long?, embedded: () -> List<AudioChapter>): List<AudioChapter> {
    val fromServer = normalizeChapters(server, totalMs)
    return (if (fromServer.size >= 2) fromServer else normalizeChapters(embedded(), totalMs)).takeIf { it.size >= 2 }.orEmpty()
}

/**
 * The chapters inside [files] ([open] gives each one's bytes, null when it cannot be read) on the book's
 * timeline; see [chaptersAcrossTracks]. A file that cannot be read has none.
 */
fun embeddedChapters(
    files: List<String>,
    trackTitles: List<String>,
    trackDurationsMs: List<Long>?,
    open: (String) -> ByteSource?,
): List<AudioChapter> {
    val perTrack = files.map { path ->
        val source = try { open(path) } catch (e: Exception) { null }
        try {
            source?.let(EmbeddedChapters::read).orEmpty()
        } finally {
            source?.close()
        }
    }
    return chaptersAcrossTracks(perTrack, trackDurationsMs, trackTitles)
}

/** Keeps the chapters the player found (two or more), so the book page can count them without opening the files. */
suspend fun rememberChapters(preferences: Preferences, serverId: String, bookUuid: String, chapters: List<AudioChapter>) {
    // A full store must not stop the player.
    if (chapters.size >= 2) runCatching { preferences.putObject(PreferencesKey.AudiobookChapters(serverId, bookUuid), chapters) }
}

/** The chapters last kept for the book (see [rememberChapters]); empty when none. */
suspend fun rememberedChapters(preferences: Preferences, serverId: String, bookUuid: String): List<AudioChapter> =
    runCatching { preferences.getObject<List<AudioChapter>>(PreferencesKey.AudiobookChapters(serverId, bookUuid)) }.getOrNull().orEmpty()

/** The chapter at [bookTimeMs] as (zero-based index, count), or null when the book has fewer than two chapters. */
fun chapterPlace(chapters: List<AudioChapter>, bookTimeMs: Long): Pair<Int, Int>? =
    if (chapters.size < 2) null else chapters.indexOfLast { it.startMs <= bookTimeMs }.coerceAtLeast(0) to chapters.size
