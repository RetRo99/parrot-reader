package com.retro99.reader.ui.audiobook

import platform.Foundation.NSData

/** The lock screen and Control Center for an audiobook; Swift implements it on NowPlayingInfo.swift. */
interface AudiobookNowPlaying {
    fun show(title: String, author: String?, commands: AudiobookRemoteCommands)

    /** The book cover as PNG, once loaded; shown as the artwork of what [show] put up. */
    fun showArtwork(png: NSData)
    /** Elapsed and duration are within the current track, [trackIndex] counts from 0. */
    fun update(durationSeconds: Double, elapsedSeconds: Double, rate: Double, trackIndex: Int, trackCount: Int)
    fun clear()
}

/** Swift registers its [AudiobookNowPlaying] here at launch (iOSApp.swift). */
object AudiobookNowPlayingRegistry {
    var bridge: AudiobookNowPlaying? = null
        private set

    fun register(bridge: AudiobookNowPlaying) {
        this.bridge = bridge
    }
}
