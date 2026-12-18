package com.retro99.reader.ui.audiobook

import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import com.retro99.reader.ui.playback.nowPlayingLabels
import com.retro99.server.api.audio.ChapterTimeline

/**
 * The chapters of the audiobook on the shared player, for what the screen does not drive: the title the lock
 * screen and the notification show, and Next and Previous from them (see [skipAudiobookTrack]). The player
 * screen hands them over when it starts the book; they stay until another book's or none are set.
 */
internal object AudiobookChapterNowPlaying {
    @Volatile
    private var timeline: ChapterTimeline? = null

    /** The files of the book the timeline belongs to: a timeline never applies to another book's playlist. */
    @Volatile
    private var playlist: List<String>? = null

    /** The chapters, only while [player] holds the playlist they were set for. */
    fun timelineFor(player: Player): ChapterTimeline? = timeline?.takeIf { playlist == playlistOf(player) }

    private fun playlistOf(player: Player): List<String> = List(player.mediaItemCount) { index ->
        player.getMediaItemAt(index).localConfiguration?.uri?.toString().orEmpty()
    }
    private var bookTitle = ""
    private var author: String? = null
    private var watch: Watch? = null
    private val handler = Handler(Looper.getMainLooper())

    /** [timeline] null clears them. Call on the main thread. */
    fun set(player: Player, timeline: ChapterTimeline?, bookTitle: String, author: String?) {
        this.timeline = timeline
        this.playlist = if (timeline == null) null else playlistOf(player)
        this.bookTitle = bookTitle
        this.author = author
        if (timeline == null) {
            clear()
            return
        }
        if (watch?.player !== player) {
            clear(keepTimeline = true)
            watch = Watch(player).also { player.addListener(it) }
        }
        watch?.refresh()
    }

    fun clear(keepTimeline: Boolean = false) {
        watch?.let { it.player.removeListener(it) }
        handler.removeCallbacksAndMessages(null)
        watch = null
        if (!keepTimeline) {
            timeline = null
            playlist = null
        }
    }

    /** Keeps the current track's title on the chapter being played, also with the screen closed. */
    private class Watch(val player: Player) : Player.Listener {
        private val tick = object : Runnable {
            override fun run() {
                refresh()
                if (player.isPlaying) handler.postDelayed(this, TICK_MS)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            handler.removeCallbacks(tick)
            if (isPlaying) tick.run() else refresh()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) = refresh()

        fun refresh() {
            val timeline = timelineFor(player) ?: return
            val index = player.currentMediaItemIndex
            val item = player.currentMediaItem ?: return
            if (item.localConfiguration?.tag !== AudiobookTrackTag) return
            val time = timeline.bookTimeMs(index, player.currentPosition.coerceAtLeast(0L)) ?: return
            val chapter = timeline.chapters.getOrNull(timeline.indexAt(time)) ?: return
            val labels = nowPlayingLabels(bookTitle, chapter.title, author)
            val metadata = item.mediaMetadata
            if (metadata.title == labels.title && metadata.artist == labels.artist && metadata.albumTitle == labels.album) return
            val changed = metadata.buildUpon()
                .setTitle(labels.title).setDisplayTitle(labels.title).setArtist(labels.artist).setAlbumTitle(labels.album)
                .build()
            player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(changed).build())
        }
    }

    private const val TICK_MS = 1_000L
}
