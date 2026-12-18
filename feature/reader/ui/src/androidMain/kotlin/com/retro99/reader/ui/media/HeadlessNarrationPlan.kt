package com.retro99.reader.ui.media

import com.retro99.epub.api.NarrationClock
import com.retro99.epub.api.SmilClip
import com.retro99.reader.ui.reader.NarrationChapterFrame
import com.retro99.reader.ui.reader.narrationChapterFrame
import com.retro99.reader.ui.reader.narrationTrackFor
import org.readium.r2.shared.util.Url

internal data class HeadlessNarrationPlan(
    val files: List<Url>,
    val windows: List<NarrationWindow>,
    val frame: NarrationChapterFrame,
    val initialTrack: Int,
    val positionInItemMs: Long,
)

internal fun headlessNarrationPlan(
    chapter: Url,
    clips: List<SmilClip>,
    nextClips: List<SmilClip> = emptyList(),
    savedMs: Long? = null,
    savedFile: String? = null,
    progression: Double? = null,
): HeadlessNarrationPlan? {
    val playable = clips.mapNotNull { raw ->
        val audio = Url(raw.audioSrc) ?: return@mapNotNull null
        val text = Url(raw.textSrc)
        raw.copy(audioSrc = audio.toString()) to MediaOverlayClip(
            text?.removeFragment() ?: chapter, text?.fragment, audio, raw.clipBegin, raw.clipEnd,
        )
    }
    if (playable.isEmpty()) return null
    val rawClips = playable.map { it.first }
    val mediaClips = playable.map { it.second }
    val tracks = narrationTrackClips(mediaClips)
    val hrefs = tracks.map { it.first().audioHref }
    val files = hrefs.map { it.toString() }
    val windows = reusedNarrationWindows(tracks, hrefs)
    val next = nextClips.mapNotNull { raw -> Url(raw.audioSrc)?.let { raw.copy(audioSrc = it.toString()) } }
    val frame = narrationChapterFrame(files, rawClips, next.takeIf { windows.isEmpty() }.orEmpty())
    val sentences = rawClips.map { NarrationClock.sentenceKey(it.textSrc) }
    val estimate = narrationTrackFor(files, rawClips.map { it.audioSrc }, savedFile, progression, savedMs, frame.lengthsInFilesMs, sentences)
    val filePosition = frame.startInFile(savedMs, estimate)
    val track = if (windows.isEmpty()) estimate else {
        val href = hrefs[estimate]
        val clip = NarrationClock.clipIndexForProgression(progression, sentences)?.let(mediaClips::get)?.takeIf { clip ->
            clip.audioHref == href && (savedMs == null || windows.any { clip in it.clips && it.contains(filePosition) })
        }
        narrationTrackIndex(hrefs, windows, href, clip, filePosition)
    }
    val window = windows.getOrNull(track)
    val positionInItem = if (window == null || window.contains(filePosition)) window.positionInItem(filePosition) else 0L
    return HeadlessNarrationPlan(hrefs, windows, frame, track, positionInItem)
}
