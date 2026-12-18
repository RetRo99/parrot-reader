package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** RA-3 round 1: "Switch to Supertonic" never shows without the reason above it. */
class SupertonicSwitchShowsTest {

    @Test
    fun `behind under a Preparing row shows no button`() {
        assertFalse(supertonicSwitchShows(true, PreparedChapterRowState.Preparing(done = 3, total = 40)), "Preparing")
    }

    @Test
    fun `behind under a Queued row shows no button`() {
        assertFalse(supertonicSwitchShows(true, PreparedChapterRowState.Queued(ahead = 1)), "Queued")
    }

    @Test
    fun `behind under a Ready row shows no button`() {
        assertFalse(supertonicSwitchShows(true, PreparedChapterRowState.Ready(bytes = 1_000)), "Ready")
    }

    @Test
    fun `behind with no row shows no button`() {
        assertFalse(supertonicSwitchShows(true, null), "no row")
    }

    @Test
    fun `the button shows with the falling-behind line`() {
        assertTrue(supertonicSwitchShows(true, PreparedChapterRowState.NotPrepared()))
        assertTrue(supertonicSwitchShows(true, PreparedChapterRowState.Partly(done = 30, total = 120)))
    }

    @Test
    fun `the button shows under the slow voice's pauses card`() {
        assertTrue(supertonicSwitchShows(true, PreparedChapterRowState.NotPrepared(isSlow = true)))
    }

    @Test
    fun `keeping up shows no button`() {
        assertFalse(supertonicSwitchShows(false, PreparedChapterRowState.NotPrepared()))
        assertFalse(supertonicSwitchShows(false, PreparedChapterRowState.NotPrepared(isSlow = true)))
        assertFalse(supertonicSwitchShows(false, PreparedChapterRowState.Partly(done = 30, total = 120)))
    }
}
