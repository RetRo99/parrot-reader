package com.retro99.reader.ui.playback.auto

import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.server.api.audio.bookTimeMs

/** A book's single saved clock can belong to either of its two downloaded recordings. */
internal data class PairedCarPlace(val resumeFrom: PositionDomainModel?, val maySave: Boolean)

internal fun pairedAudiobookPlace(saved: PositionDomainModel?, trackCount: Int, durations: List<Long>?): PairedCarPlace {
    if (saved == null) return PairedCarPlace(null, true)
    val track = saved.chapterIndex ?: if (trackCount == 1) 0 else return PairedCarPlace(null, false)
    val offset = saved.audioTimestampMs
    val lengths = durations?.takeIf { it.size == trackCount && it.all { length -> length > 0L } }
    if (offset == null || offset < 0 || track !in 0 until trackCount ||
        (saved.totalChapters != null && saved.totalChapters != trackCount) ||
        (lengths != null && offset > lengths[track])) return PairedCarPlace(null, false)
    // An audiobook save may retain an older EPUB locator. Its whole-book clock must then agree with these files.
    val matchesTimeline = lengths != null && saved.totalDurationMs == lengths.sum() &&
        saved.bookTimeMs == bookTimeMs(lengths, track, offset)
    val audioOnly = saved.locatorHref == null && (lengths == null || saved.bookTimeMs == null || matchesTimeline)
    return if (audioOnly || matchesTimeline) PairedCarPlace(saved, true) else PairedCarPlace(null, false)
}

internal fun pairedNarrationPlace(saved: PositionDomainModel?, narratedChapter: String?, matchingAudioFile: Boolean): PairedCarPlace {
    if (saved == null) return PairedCarPlace(null, true)
    if (narratedChapter == null) return PairedCarPlace(null, false)
    if (matchingAudioFile) return PairedCarPlace(saved.copy(locatorHref = narratedChapter), true)
    // The reading locator still belongs to this chapter, even when the clock alongside it came from an audiobook.
    val chapter = saved.copy(locatorHref = narratedChapter, audioTimestampMs = null, progression = saved.progression?.takeIf { it in 0.0..1.0 })
    return PairedCarPlace(chapter, saved.audioTimestampMs == null && saved.bookTimeMs == null)
}
