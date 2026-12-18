package com.retro99.reader.ui.media

/** Retains recorded narration's selected speed across read-aloud use of the shared player. */
internal class MediaOverlayPlaybackSpeed(private val applySpeed: (Float) -> Unit) {
    private var selectedSpeed = 1f

    fun select(speed: Float, applyNow: Boolean = true) {
        selectedSpeed = speed
        if (applyNow) applySpeed(speed)
    }

    fun restoreForPlayback() = applySpeed(selectedSpeed)
}
