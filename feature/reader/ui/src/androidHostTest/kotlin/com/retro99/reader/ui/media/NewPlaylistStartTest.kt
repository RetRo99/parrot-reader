package com.retro99.reader.ui.media

import kotlin.test.Test
import kotlin.test.assertEquals

class NewPlaylistStartTest {
    @Test
    fun `nothing known starts at the chapter's start in its file`() {
        assertEquals(38_019L, newPlaylistStart(null, null, null, null, 38_019L))
    }

    @Test
    fun `the first known position wins in order`() {
        assertEquals(5L, newPlaylistStart(5L, 6L, 7L, 8L, 38_019L))
        assertEquals(6L, newPlaylistStart(null, 6L, 7L, 8L, 38_019L))
        assertEquals(7L, newPlaylistStart(null, null, 7L, 8L, 38_019L))
        assertEquals(8L, newPlaylistStart(null, null, null, 8L, 38_019L))
    }

    @Test
    fun `a skip on a loaded playlist with nothing known seeks the chapter's start in the shared file`() {
        // Notification Next from ch1 to ch2 of one shared file: no position, no sentence (item a).
        assertEquals(38_019L, loadedPlaylistSeek(null, 38_019L))
    }

    @Test
    fun `a skip back to a file's first chapter on a loaded playlist seeks 0`() {
        assertEquals(0L, loadedPlaylistSeek(null, 0L))
    }

    @Test
    fun `a known place on a loaded playlist wins`() {
        // Also a track switch: a chapter's later file starts at the known place, else at the chapter's start there
        // (replaces trackSwitchStart, whose branch this one now is).
        assertEquals(41_034L, loadedPlaylistSeek(41_034L, 38_019L))
    }
}
