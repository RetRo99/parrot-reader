package com.retro99.onboarding.ui

import androidx.compose.runtime.Composable
import com.retro99.onboarding.domain.ListenStatus
import com.retro99.onboarding.domain.SentenceSpan
import com.retro99.onboarding.domain.currentSentence
import com.retro99.onboarding.domain.listenStatus
import com.retro99.onboarding.domain.seekTarget

/**
 * Plays one bundled clip for the Try-listening step. Separate from the reader's players: it touches no reading
 * position, library, media session or notification.
 */
interface ListenPlayer {
    /** [bytes] is the clip, [uri] where the app bundle serves it (the web player uses the uri). Throws on a bad clip. */
    fun load(uri: String, bytes: ByteArray)
    fun play()
    fun pause()
    fun seekTo(seconds: Double)
    /** Playback rate with pitch kept. */
    fun setRate(rate: Float)
    val positionSec: Double
    val durationSec: Double
    val isPlaying: Boolean
    val isEnded: Boolean
    /** True once the clip turned out missing or undecodable after [load] returned (the browser reports it a moment later). */
    val hasFailed: Boolean get() = false
    fun release()
}

/** A player per composition, released when the step leaves the screen. */
@Composable
expect fun rememberListenPlayer(): ListenPlayer

/** What the screen shows: which sentence is current and the words for the status line. */
data class ListenView(val index: Int, val status: ListenStatus) {
    /** The playhead this view was made from (for the log); not part of equality. */
    var positionSec: Double = 0.0
        internal set

    /** How far into the clip the playhead is, 0 to 1 (a mini player's progress bar); not part of equality. */
    var fraction: Float = 0f
        internal set

    /** The sentence to mark: none before the sample has been played and none once it has ended; while paused part-way, the one stopped on. */
    val highlighted: Int? get() = when (status) {
        is ListenStatus.Playing -> index
        ListenStatus.Paused -> index.takeIf { positionSec > 0.0 }
        ListenStatus.Finished -> null
    }
}

/** Player and sentence spans together; the screen only reads [view] and calls the three actions. */
class ListenSession(private val player: ListenPlayer, private val spans: List<SentenceSpan>) {
    fun view(): ListenView {
        val position = player.positionSec
        val index = currentSentence(spans, position)
        val end = durationSec
        return ListenView(index, listenStatus(player.isPlaying, player.isEnded, index, spans.size)).also {
            it.positionSec = position
            it.fraction = if (end > 0.0) (position / end).coerceIn(0.0, 1.0).toFloat() else 0f
        }
    }

    /** The clip's real length once the player knows it; before that, where its last sentence ends. [ListenView.fraction] uses the same. */
    val durationSec: Double get() = player.durationSec.takeIf { it > 0.0 } ?: (spans.lastOrNull()?.end ?: 0.0)

    fun togglePlay() {
        if (player.isPlaying) player.pause() else player.play()
    }

    fun tapSentence(index: Int) {
        player.seekTo(seekTarget(spans, index) ?: return)
        player.play()
    }

    fun failed(): Boolean = player.hasFailed

    /** After a voice change: the same sentence as [before] in this clip, playing only if it was playing. */
    fun carryOver(before: ListenView) {
        val finished = before.status == ListenStatus.Finished
        if (finished) return
        seekTarget(spans, before.index)?.let(player::seekTo)
        if (before.status is ListenStatus.Playing) player.play()
    }

    fun stop() = player.pause()
    fun release() = player.release()
}

/** Dev-build fallback for a missing clip: a wall clock over timer spans, no sound. [now] is seconds. */
class TimerPlayer(spans: List<SentenceSpan>, private val now: () -> Double) : ListenPlayer {
    override val durationSec = spans.lastOrNull()?.end ?: 0.0
    private var base = 0.0
    private var startedAt: Double? = null
    private var ended = false

    override fun load(uri: String, bytes: ByteArray) {}

    private fun clock(): Double = (base + (startedAt?.let { now() - it } ?: 0.0)).coerceIn(0.0, durationSec)

    private fun settle() {
        if (startedAt != null && clock() >= durationSec) { base = durationSec; startedAt = null; ended = true }
    }

    override val positionSec get() = settle().let { clock() }
    override val isPlaying get() = settle().let { startedAt != null }
    override val isEnded get() = settle().let { ended }

    override fun play() {
        settle()
        if (ended) { base = 0.0; ended = false }
        if (startedAt == null) startedAt = now()
    }

    override fun pause() {
        settle()
        if (startedAt != null) { base = clock(); startedAt = null }
    }

    override fun seekTo(seconds: Double) {
        val playing = startedAt != null
        base = seconds.coerceIn(0.0, durationSec); ended = false
        startedAt = if (playing) now() else null
    }

    override fun setRate(rate: Float) {}
    override fun release() { startedAt = null }
}
