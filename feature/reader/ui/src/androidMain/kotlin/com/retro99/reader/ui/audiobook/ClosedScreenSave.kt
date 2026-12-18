package com.retro99.reader.ui.audiobook

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * The save the closed player screen left ([AudiobookPlaybackHost.saveWhileClosed]), run each
 * time playback pauses or stops and once more just before the player goes.
 */
internal class ClosedScreenSave(private val scope: CoroutineScope) {
    private var save: (suspend () -> Unit)? = null

    fun set(save: (suspend () -> Unit)?) {
        this.save = save
    }

    /** [last]: the player is going, so the save is spent. */
    fun onStopped(hasTracks: Boolean, last: Boolean = false) {
        val s = save ?: return
        if (last) save = null
        // Tracks cleared (MediaPlaybackController.stop()): the place reads 0, and the stop before it already saved.
        if (!hasTracks) return
        // Undispatched: the place is read now, before the player moves on or is released.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { s() }
    }
}
