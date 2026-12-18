package com.retro99.reader.ui.media

import com.retro99.epub.api.NarrationClip
import org.readium.r2.shared.util.Url

/**
 * Represents a single text-audio synchronization point from SMIL.
 *
 * @param textHref The href of the XHTML file containing the text
 * @param fragmentId The ID of the span element to highlight (e.g., "s1", "s2")
 * @param audioHref The href of the audio file
 * @param startTime Start time in seconds
 * @param endTime End time in seconds
 */
data class MediaOverlayClip(
    val textHref: Url,
    val fragmentId: String?,
    val audioHref: Url,
    val startTime: Double,
    val endTime: Double,
) : NarrationClip {
    override val clipBegin: Double get() = startTime
    override val clipEnd: Double get() = endTime
}


/** The clip a text fragment starts at. A sentence spanning two audio files has two clips with its id; the first holds its start. */
internal fun firstClipForFragment(clips: List<MediaOverlayClip>, fragmentId: String?): MediaOverlayClip? =
    fragmentId?.let { id -> clips.firstOrNull { it.fragmentId == id } }


/** The clips assigned to each media item, in playback order. */
internal fun narrationTrackClips(clips: List<MediaOverlayClip>): List<List<MediaOverlayClip>> =
    buildList {
        var start = 0
        for (index in 1..clips.size) {
            if (index == clips.size || clips[index].audioHref != clips[start].audioHref) {
                add(clips.subList(start, index))
                start = index
            }
        }
    }
