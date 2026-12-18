package com.retro99.reader.ui.reader

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The pill shows only once the reader has been away from the voice for the settle time, and hides at once. */
class BackToListeningSettleTest {
    @Test
    fun `away shows the pill only after the settle time`() = runTest {
        var shown: Boolean? = null
        val job = launch { shown = settledAway(true, BACK_TO_LISTENING_SETTLE_MS) }
        runCurrent()
        advanceTimeBy(BACK_TO_LISTENING_SETTLE_MS - 1)
        assertEquals(null, shown, "not yet: the follower may bring the voice's page next")
        advanceTimeBy(1)
        runCurrent()
        assertEquals(true, shown)
        job.join()
    }

    @Test
    fun `following again hides the pill at once`() = runTest {
        assertEquals(false, settledAway(false, BACK_TO_LISTENING_SETTLE_MS))
        assertEquals(0L, testScheduler.currentTime, "no wait to hide")
    }

    @Test
    fun `a flash shorter than the settle time never shows`() = runTest {
        var shown: Boolean? = null
        val away = launch { shown = settledAway(true, BACK_TO_LISTENING_SETTLE_MS) }
        runCurrent()
        advanceTimeBy(BACK_TO_LISTENING_SETTLE_MS / 2)
        away.cancel() // the page came back to the voice: the effect restarts with away false
        runCurrent()
        advanceTimeBy(BACK_TO_LISTENING_SETTLE_MS * 2)
        assertEquals(null, shown)
    }
}
