package com.retro99.reader.ui.audiobook

import androidx.media3.common.Player

/**
 * Next or Previous from the notification, the lock screen or a media key, while an audiobook plays
 * (QA-BUG-0182): the same move as the player's Next track and Previous track buttons (Next chapter and Previous chapter with chapters). False when
 * the shared player is not playing an audiobook (read aloud and narration route it themselves).
 */
internal fun skipAudiobookTrack(player: Player, forward: Boolean): Boolean {
    if (player.currentMediaItem?.localConfiguration?.tag !== AudiobookTrackTag) return false
    val index = player.currentMediaItemIndex
    // With chapters, a chapter is the step; the last chapter's Next stays put as the last track's does.
    AudiobookChapterNowPlaying.timelineFor(player)?.let { timeline ->
        val position = player.currentPosition.coerceAtLeast(0L)
        val target = if (forward) timeline.next(index, position) else timeline.previous(index, position)
        target?.let { (track, offset) -> player.seekTo(track, offset) }
        return true
    }
    when {
        forward -> if (index < player.mediaItemCount - 1) player.seekTo(index + 1, 0L)
        index > 0 -> player.seekTo(index - 1, 0L)
        else -> player.seekTo(0L)
    }
    return true
}
