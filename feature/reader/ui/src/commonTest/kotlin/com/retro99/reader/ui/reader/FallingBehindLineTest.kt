package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** RA-3 (c): the Listen sheet's "cannot keep up" line sits by the row's Prepare action, and only there. */
class FallingBehindLineTest {

    @Test
    fun `falling behind on a chapter that can still be prepared shows the line`() {
        assertTrue(fallingBehindLineShows(true, PreparedChapterRowState.NotPrepared()))
        assertTrue(fallingBehindLineShows(true, PreparedChapterRowState.Partly(done = 30, total = 120)))
    }

    @Test
    fun `keeping up shows nothing`() {
        assertFalse(fallingBehindLineShows(false, PreparedChapterRowState.NotPrepared(isSlow = true)))
    }

    @Test
    fun `a prepared or preparing chapter shows nothing`() {
        assertFalse(fallingBehindLineShows(true, PreparedChapterRowState.Ready(bytes = 1_000)))
        assertFalse(fallingBehindLineShows(true, null))
    }

    @Test
    fun `a slow voice already warned about pauses shows no second line`() {
        assertFalse(fallingBehindLineShows(true, PreparedChapterRowState.NotPrepared(isSlow = true)))
    }
}
