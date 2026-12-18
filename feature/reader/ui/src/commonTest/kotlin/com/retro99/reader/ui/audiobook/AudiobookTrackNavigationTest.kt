package com.retro99.reader.ui.audiobook

import kotlin.test.Test
import kotlin.test.assertEquals

/** The 10 s skips and track steps the iPhone and web players share (AudiobookTrackPlayer's defaults). */
class AudiobookTrackNavigationTest {
    private class Player(var track: Int, var positionMs: Long, val lengthMs: Long = 60_000L, override val trackCount: Int = 3) : AudiobookTrackPlayer {
        override val isPlaying = false
        override val isBuffering = false
        override val currentTrackIndex get() = track
        override val currentPositionMs get() = positionMs
        override val currentTrackDurationMs get() = lengthMs
        override val speed = 1f
        override fun trackDurationsMs(): List<Long?> = emptyList()
        override fun setTracks(files: List<String>) = Unit
        override fun prepare() = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) { this.positionMs = positionMs }
        override fun seekTo(trackIndex: Int, positionMs: Long) { track = trackIndex; this.positionMs = positionMs }
        override fun setSpeed(speed: Float) = Unit
        override fun setListener(listener: AudiobookTrackPlayer.Listener?) = Unit
        fun at() = track to positionMs
    }

    @Test
    fun `a skip forward goes 10 s on in the track`() {
        assertEquals(1 to 15_000L, Player(1, 5_000L).apply { seekForward() }.at())
    }

    @Test
    fun `a skip forward past the track end starts the next track`() {
        assertEquals(2 to 0L, Player(1, 55_000L).apply { seekForward() }.at())
    }

    @Test
    fun `a skip back stops at the track start`() {
        assertEquals(1 to 0L, Player(1, 4_000L).apply { seekBack() }.at())
        assertEquals(1 to 20_000L, Player(1, 30_000L).apply { seekBack() }.at())
    }

    @Test
    fun `next on the last track stays`() {
        assertEquals(2 to 7_000L, Player(2, 7_000L).apply { seekToNextTrack() }.at())
        assertEquals(1 to 0L, Player(0, 7_000L).apply { seekToNextTrack() }.at())
    }

    @Test
    fun `previous on the first track restarts it`() {
        assertEquals(0 to 0L, Player(0, 7_000L).apply { seekToPreviousTrack() }.at())
        assertEquals(1 to 0L, Player(2, 7_000L).apply { seekToPreviousTrack() }.at())
    }

    @Test
    fun `a track of unknown length is skipped within`() {
        assertEquals(0 to 70_000L, Player(0, 60_000L, lengthMs = 0L).apply { seekForward() }.at())
    }
}
