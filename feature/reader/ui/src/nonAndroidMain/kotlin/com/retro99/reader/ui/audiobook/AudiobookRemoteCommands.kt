package com.retro99.reader.ui.audiobook

/** What the lock screen's buttons do. */
interface AudiobookRemoteCommands {
    fun play()
    fun pause()
    fun skipForward()
    fun skipBackward()
    fun nextTrack()
    fun previousTrack()
}
