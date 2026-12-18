package com.retro99.reader.ui.audiobook

import com.retro99.reader.domain.audio.audiobookTimeLeftMs
import com.retro99.server.api.audio.AudioChapter
import com.retro99.server.api.audio.ChapterTimeline

/**
 * The chapters on the book's timeline as the player has them at this place, or null while the place cannot be
 * told (several files whose lengths are not known yet): the screen then shows the files, as for a book without
 * chapters. The one test for "the chapter view is on", shared by what the screen shows and what its buttons do.
 */
internal fun activeChapterTimeline(
    chapters: List<AudioChapter>,
    trackDurationsMs: List<Long>?,
    trackCount: Int,
    trackIndex: Int,
    offsetMs: Long,
): ChapterTimeline? {
    if (chapters.isEmpty()) return null
    return ChapterTimeline(chapters, trackDurationsMs, trackCount).takeIf { it.bookTimeMs(trackIndex, offsetMs) != null }
}

/**
 * [this] seen by chapter: the chapter list takes the place of the track list, and the position and length are
 * the chapter's. Unchanged when there is no [timeline].
 */
internal fun AudioPlayerState.byChapter(timeline: ChapterTimeline?): AudioPlayerState {
    timeline ?: return this
    val time = timeline.bookTimeMs(currentTrackIndex, currentPositionMs) ?: return this
    val index = timeline.indexAt(time)
    val chapter = timeline.chapters[index]
    val into = (time - chapter.startMs).coerceIn(0L, chapter.lengthMs)
    return copy(
        trackTitles = timeline.chapters.map { it.title },
        currentTrackIndex = index,
        trackCount = timeline.chapters.size,
        trackLengthsMs = timeline.chapters.map { it.lengthMs },
        currentPositionMs = into,
        totalDurationMs = chapter.lengthMs,
        byChapter = true,
        chapterTimeLeftMs = audiobookTimeLeftMs(chapter.lengthMs, into, playbackSpeed),
    )
}
