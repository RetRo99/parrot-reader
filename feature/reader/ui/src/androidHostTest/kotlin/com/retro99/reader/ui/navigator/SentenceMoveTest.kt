package com.retro99.reader.ui.navigator

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sentence already on the page is highlighted at once, not after the page-settle timeout (QA-BUG-NEW-highlight-lag-1). */
class SentenceMoveTest {

    // A page that does not move never reports a new place: the wait runs its whole 1 s timeout.
    private val settleTimeout: suspend () -> Unit = { delay(1_000) }

    @Test
    fun `a sentence already on the page does not wait for the page to settle`() = runTest {
        var went = 0
        goToSentenceAndSettle(showsOnPage = true, go = { went++ }, settle = settleTimeout)
        assertEquals(0L, currentTime)
        assertEquals(1, went)
    }

    @Test
    fun `a sentence on another page waits for the page to settle`() = runTest {
        goToSentenceAndSettle(showsOnPage = false, go = {}, settle = settleTimeout)
        assertEquals(1_000L, currentTime)
    }
}
