package com.retro99.home.ui.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** QA-BUG-0237: the bubble covered the end of Readwise's "Check and connect"; every settings-style page hides it. */
class ContinueBubbleHiddenTest {
    @Test
    fun readwiseHidesTheContinueBubble() {
        assertTrue(HomeDestination.Readwise.hidesContinueBubble)
    }

    @Test
    fun cloudPreparedAudioHidesTheContinueBubble() {
        assertTrue(HomeDestination.CloudPreparedAudio.hidesContinueBubble)
    }

    @Test
    fun hardcoverHidesTheContinueBubble() {
        assertTrue(HomeDestination.Hardcover.hidesContinueBubble)
    }

    @Test
    fun kosyncSyncHidesTheContinueBubble() {
        // QA-BUG-0303: it covered the KOReader sync error box and Remove account
        assertTrue(HomeDestination.KosyncSync.hidesContinueBubble)
    }

    @Test
    fun addBooksPageHidesTheContinueBubbleAndTheTabBar() {
        assertTrue(HomeDestination.AddBooks.hidesContinueBubble)
        assertEquals(false, HomeDestination.AddBooks.showBottomBar)
    }
}
