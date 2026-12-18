package com.retro99.reader.ui.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import com.retro99.epub.api.NarrationClock
import org.readium.r2.shared.util.Url

/** A bounded visit to a file that occurs in more than one part of the SMIL sequence. */
internal data class NarrationWindow(val clips: List<MediaOverlayClip>) {
    val audioHref: Url get() = clips.first().audioHref
    val startMs: Long = (clips.minOf { it.startTime } * 1_000.0).toLong()
    // The SMIL parser uses 0 for an omitted clipEnd, which means the end of the file.
    val endMs: Long? = if (clips.any { it.endTime <= it.startTime }) null else (clips.maxOf { it.endTime } * 1_000.0).toLong()
    val clippingEndUs: Long get() = endMs?.times(1_000L) ?: C.TIME_END_OF_SOURCE

    fun contains(filePositionMs: Long): Boolean =
        filePositionMs >= startMs && (endMs == null || filePositionMs < endMs)

    fun clipAt(seconds: Double): MediaOverlayClip? = NarrationClock.clipAt(clips, seconds)
        ?: clips.lastOrNull { it.endTime <= it.startTime && it.startTime <= seconds }
}

@OptIn(UnstableApi::class)
internal fun NarrationWindow?.clip(source: MediaSource): MediaSource {
    if (this == null) return source
    // On an unindexed file, Media3 reads and discards the samples before the start.
    // This can take longer for visits deep into a large file. The item stays unseekable.
    return ClippingMediaSource.Builder(source)
        .setStartPositionMs(startMs)
        .setEndPositionUs(clippingEndUs)
        .setAllowUnseekableMedia(true)
        .build()
}

internal fun reusedNarrationWindows(tracks: List<List<MediaOverlayClip>>, hrefs: List<Url>): List<NarrationWindow> =
    if (hrefs.toSet().size < hrefs.size) tracks.map(::NarrationWindow) else emptyList()

internal fun savedAudioHrefForWindows(savedAudioFile: String?, windows: List<NarrationWindow>): Url? =
    if (savedAudioFile == null) null else windows.firstOrNull { it.audioHref.toString() == savedAudioFile }?.audioHref

internal fun narrationTrackIndex(
    hrefs: List<Url>,
    windows: List<NarrationWindow>,
    href: Url?,
    clip: MediaOverlayClip?,
    savedFilePositionMs: Long? = null,
): Int {
    val exactRun = if (clip == null) -1 else windows.indexOfFirst { clip in it.clips }
    if (exactRun >= 0) return exactRun
    if (savedFilePositionMs != null) {
        // An open-ended visit may overlap a later bounded visit to this file.
        val bounded = windows.indexOfFirst { it.audioHref == href && it.endMs != null && it.contains(savedFilePositionMs) }
        if (bounded >= 0) return bounded
        val open = windows.indexOfFirst { it.audioHref == href && it.contains(savedFilePositionMs) }
        if (open >= 0) return open
    }
    return hrefs.indexOf(href)
}

/** Media3 seeks within its clipped item. SMIL, device and synced positions use original file time. */
internal fun NarrationWindow?.positionInItem(filePositionMs: Long): Long =
    (filePositionMs - (this?.startMs ?: 0L)).coerceAtLeast(0L)

@OptIn(UnstableApi::class)
internal fun Player.currentNarrationWindow(): NarrationWindow? =
    currentMediaItem?.localConfiguration?.tag as? NarrationWindow

internal fun Player.narrationFilePositionMs(): Long = currentPosition + (currentNarrationWindow()?.startMs ?: 0L)

internal fun Player.narrationFileEndMs(): Long? =
    duration.takeIf { it != C.TIME_UNSET }?.plus(currentNarrationWindow()?.startMs ?: 0L)
