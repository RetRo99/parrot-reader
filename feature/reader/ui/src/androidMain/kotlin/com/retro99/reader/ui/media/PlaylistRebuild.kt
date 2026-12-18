package com.retro99.reader.ui.media

/**
 * Whether ExoPlayer's playlist has to be built again for a chapter's audio files,
 * decided without touching Media3 or Android so it can be tested on the host.
 * [MediaOverlayPlayer] caches the hrefs and track indexes of the playlist it last
 * built; `preparePlaylist` is what builds one.
 *
 * The cache describes one particular player. `MediaPlaybackService` owns the player
 * and creates a new one every time it is created, so a cache that outlives the
 * service describes a player that no longer exists.
 */
internal fun <T> playlistNeedsRebuild(
    cachedAudioHrefs: List<T>,
    chapterAudioHrefs: List<T>,
    cachedTrackIndexes: Map<T, Int>,
    playlistBelongsToCurrentPlayer: Boolean,
): Boolean = !playlistBelongsToCurrentPlayer ||
    cachedAudioHrefs != chapterAudioHrefs ||
    cachedTrackIndexes.isEmpty()

/** The playlist items (index and a copy) whose metadata is not [metadata] yet; a kept playlist's items keep the first chapter's title. */
internal fun itemsNeedingMetadata(
    items: List<androidx.media3.common.MediaItem>,
    metadata: androidx.media3.common.MediaMetadata,
): List<Pair<Int, androidx.media3.common.MediaItem>> = items.withIndex()
    .filter { (_, item) -> item.mediaMetadata != metadata }
    .map { (index, item) -> index to item.buildUpon().setMediaMetadata(metadata).build() }
