package com.retro99.reader.ui.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import com.google.common.util.concurrent.ListenableFuture
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.retro99.reader.ui.tts.PART_START_KEY
import com.retro99.reader.ui.tts.TtsChapterTimeline
import com.retro99.reader.ui.tts.TtsTrace
import com.retro99.reader.ui.tts.ttsItemSentenceIndex

internal data class TtsSessionTimeline(
    val chapterTimeline: TtsChapterTimeline,
    val sentenceIndex: Int,
)

@OptIn(UnstableApi::class)
internal class TtsSessionPlayer(
    player: Player,
    private val timelineProvider: () -> TtsSessionTimeline?,
    private val seekRequester: (Long) -> Unit,
    /** A Stop from the media session: true when read aloud took it (it ends its own session), false to stop the player. */
    private val stopRequester: () -> Boolean = { false },
    /** Read aloud holds a sentence: running, waiting for the next one, or paused on it. */
    holdsSentence: () -> Boolean = { false },
    /** True when pending narration will apply this transport intent once prepared. */
    private val playWhenReadyRequester: (Boolean) -> Boolean = { false },
    /** Car catalogue IDs open the same screenless book players as the phone. */
    private val setCarItem: (MediaItem) -> ListenableFuture<*>? = { null },
) : ForwardingPlayer(
    WaitStatePlayer(player, setCarItem, inReadAloud = { timelineProvider() != null }) { timelineProvider() != null && holdsSentence() },
) {

    private val waitState = wrappedPlayer as WaitStatePlayer

    /** The held flag changed: listeners hear the new state (onPlaybackStateChanged and onEvents). */
    fun onHoldsSentenceChanged() = waitState.refresh()

    private fun isInWait(): Boolean = waitState.isInWait()

    /**
     * In a read-aloud wait ExoPlayer has played its last clip and is ENDED. Reported as
     * ended, the notification shows a stopped session and Media3's Play seeks to the default
     * position, which here meant the chapter's first sentence (D2). While a sentence is held
     * the state says buffering instead: with play-when-ready that is "playing, waiting".
     * Media3's own state replacement, so every listener callback (and its onEvents) carries
     * it, with no reflection on Player.Listener method names that R8 may rename.
     */
    private class WaitStatePlayer(
        private val player: Player,
        private val setCarItem: (MediaItem) -> ListenableFuture<*>?,
        private val inReadAloud: () -> Boolean,
        private val holdsSentence: () -> Boolean,
    ) : ForwardingSimpleBasePlayer(player) {

        override fun handleSetMediaItems(items: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
            return items.singleOrNull()?.let(setCarItem) ?: super.handleSetMediaItems(items, startIndex, startPositionMs)
        }

        fun isInWait(): Boolean = player.playbackState == Player.STATE_ENDED && holdsSentence()

        fun refresh() = invalidateState()

        override fun getState(): State {
            var state = super.getState()
            // Read aloud's timeline is in heard time: the clip's player speed must not run the notification clock again (F20b).
            if (inReadAloud() && state.playbackParameters.speed != 1f) {
                state = state.buildUpon().setPlaybackParameters(PlaybackParameters(1f, state.playbackParameters.pitch)).build()
            }
            // A controller's speed would replace the engine's clip speed under a 1x clock (F20c): Media3 drops it when not offered.
            if (inReadAloud() && state.availableCommands.contains(Player.COMMAND_SET_SPEED_AND_PITCH)) {
                state = state.buildUpon()
                    .setAvailableCommands(state.availableCommands.buildUpon().remove(Player.COMMAND_SET_SPEED_AND_PITCH).build())
                    .build()
            }
            // BUFFERING needs a non-empty playlist; an empty one is never a held sentence.
            if (state.playbackState != Player.STATE_ENDED || state.timeline.isEmpty || !holdsSentence()) return state
            return state.buildUpon().setPlaybackState(Player.STATE_BUFFERING).build()
        }
    }

    override fun getDuration(): Long {
        return timelineProvider()?.chapterTimeline?.durationMs ?: super.getDuration()
    }

    override fun getContentDuration(): Long {
        return timelineProvider()?.chapterTimeline?.durationMs ?: super.getContentDuration()
    }

    override fun getCurrentPosition(): Long {
        return chapterPositionMs(
            sentencePositionMs = super.getCurrentPosition(),
            sentenceDurationMs = super.getDuration(),
        ) ?: super.getCurrentPosition()
    }

    override fun getContentPosition(): Long {
        return chapterPositionMs(
            sentencePositionMs = super.getContentPosition(),
            sentenceDurationMs = super.getContentDuration(),
        ) ?: super.getContentPosition()
    }

    override fun getBufferedPosition(): Long {
        return chapterPositionMs(
            sentencePositionMs = super.getBufferedPosition(),
            sentenceDurationMs = super.getDuration(),
        ) ?: super.getBufferedPosition()
    }

    override fun getContentBufferedPosition(): Long {
        return chapterPositionMs(
            sentencePositionMs = super.getContentBufferedPosition(),
            sentenceDurationMs = super.getContentDuration(),
        ) ?: super.getContentBufferedPosition()
    }

    override fun getBufferedPercentage(): Int {
        val durationMs = duration
        if (durationMs <= 0L || durationMs == C.TIME_UNSET) {
            return 0
        }
        return (bufferedPosition * 100 / durationMs).toInt().coerceIn(0, 100)
    }

    override fun getTotalBufferedDuration(): Long {
        if (timelineProvider() == null) return super.getTotalBufferedDuration()
        return (bufferedPosition - currentPosition).coerceAtLeast(0L)
    }

    /**
     * A headset, Bluetooth or media-key Stop. The player's own stop reaches the engine as a
     * pause, or not at all in the gap between chapters, so read aloud ends its session itself
     * (QA-BUG-1192).
     */
    override fun stop() {
        if (!stopRequester()) super.stop()
    }

    override fun play() {
        if (!playWhenReadyRequester(true)) super.play()
    }

    override fun pause() {
        if (!playWhenReadyRequester(false)) super.pause()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (!playWhenReadyRequester(playWhenReady)) super.setPlayWhenReady(playWhenReady)
    }

    override fun seekTo(positionMs: Long) {
        if (!requestChapterSeek(positionMs)) {
            super.seekTo(positionMs)
        }
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (!requestChapterSeek(positionMs)) {
            super.seekTo(mediaItemIndex, positionMs)
        }
    }

    override fun seekToDefaultPosition() {
        // In a wait the place is the held sentence, never the chapter start (D2).
        if (isInWait()) return
        if (!requestChapterSeek(0L)) {
            super.seekToDefaultPosition()
        }
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        if (isInWait()) return
        if (!requestChapterSeek(0L)) {
            super.seekToDefaultPosition(mediaItemIndex)
        }
    }

    override fun seekBack() {
        if (!requestChapterSeek(currentPosition - seekBackIncrement)) {
            super.seekBack()
        }
    }

    override fun seekForward() {
        if (!requestChapterSeek(currentPosition + seekForwardIncrement)) {
            super.seekForward()
        }
    }

    private var lastTraceMs = 0L
    private var lastTraceKey = ""

    private fun chapterPositionMs(
        sentencePositionMs: Long,
        sentenceDurationMs: Long,
    ): Long? {
        val timeline = timelineProvider() ?: return null
        val partStartMs = currentMediaItem?.mediaMetadata?.extras?.takeIf { it.containsKey(PART_START_KEY) }?.getLong(PART_START_KEY)
        val speed = playbackParameters.speed
        val published = timeline.chapterTimeline.chapterPositionMs(
            sentenceIndex = timeline.sentenceIndex,
            sentencePositionMs = sentencePositionMs,
            sentenceDurationMs = sentenceDurationMs,
            partStartMs = partStartMs,
            speed = speed,
            itemSentenceIndex = ttsItemSentenceIndex(currentMediaItem?.mediaId),
        )
        traceSessionPosition(timeline, partStartMs, sentencePositionMs, sentenceDurationMs, published, speed)
        return published
    }

    /** Debug trace of what the media session is given (QA-BUG-3030): one line per 200 ms, and at once when the sentence or part changes. */
    private fun traceSessionPosition(timeline: TtsSessionTimeline, partStartMs: Long?, playerPosMs: Long, playerDurMs: Long, published: Long, speed: Float) {
        if (!TtsTrace.enabled) return
        val now = TtsTrace.clock()
        val key = "${timeline.sentenceIndex}/$partStartMs/${timeline.chapterTimeline.durationMs}"
        if (key == lastTraceKey && now - lastTraceMs < TRACE_EVERY_MS) return
        lastTraceKey = key
        lastTraceMs = now
        TtsTrace.log(
            "session.position", "i" to timeline.sentenceIndex, "partStart" to partStartMs, "published" to published,
            "playerPos" to playerPosMs, "playerDur" to playerDurMs, "chapterDur" to timeline.chapterTimeline.durationMs,
            "playing" to isPlaying, "state" to playbackState, "speed" to speed,
        )
    }

    private fun requestChapterSeek(positionMs: Long): Boolean {
        val timeline = timelineProvider() ?: return false
        seekRequester(positionMs.coerceIn(0L, timeline.chapterTimeline.durationMs))
        return true
    }
}

private const val TRACE_EVERY_MS = 200L

/** Stop invalidates pending narration even when the session forwards the command to the raw player. */
internal fun mediaSessionStopRequester(isTts: () -> Boolean, controller: MediaPlaybackController): () -> Boolean = {
    controller.invalidateForMediaSessionStop()
    isTts().also { tts -> if (tts) controller.requestTtsStop() }
}
