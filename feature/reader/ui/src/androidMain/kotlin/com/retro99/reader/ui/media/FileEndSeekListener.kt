package com.retro99.reader.ui.media

import androidx.media3.common.Player

/**
 * Hands the player's SEEK position discontinuities to [hold] (round 6, 7): a seek from the notification, a headset, Android
 * Auto or the service ends a hold still waiting for the file's length; the reader's own seek to the held start does not.
 * [holdEnded] runs when such a seek ended the hold on position updates.
 */
internal class FileEndSeekListener(
    private val hold: FileEndHold,
    /** The current file's length, null while unknown. */
    private val fileLengthMs: () -> Long?,
    private val holdEnded: () -> Unit,
) : Player.Listener {
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason != Player.DISCONTINUITY_REASON_SEEK) return
        val wasHolding = hold.holding
        hold.seekSeen(newPosition.mediaItemIndex, newPosition.positionMs, fileLengthMs())
        if (wasHolding && !hold.holding) holdEnded()
    }
}

/** The reader's own seek to a held start: marked first, so its later (maybe clamped) report is not taken for the person's. */
internal fun seekToHeldStart(player: Player, hold: FileEndHold, track: Int, startMs: Long) {
    hold.ownSeek(track, startMs)
    player.seekTo(track, startMs)
}
