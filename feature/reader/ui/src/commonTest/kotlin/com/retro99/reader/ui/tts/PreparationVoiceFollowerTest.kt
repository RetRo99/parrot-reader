package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PreparationVoiceFollowerTest {
    @Test fun `a change is followed once it has settled`() = runTest {
        var follows = 0
        val follower = PreparationVoiceFollower(CoroutineScope(coroutineContext + Job()), 700) { follows++ }

        follower.changed()
        advanceTimeBy(699)
        runCurrent()
        assertEquals(0, follows)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, follows)
    }

    @Test fun `a speed slider dragged through many steps is followed once`() = runTest {
        var follows = 0
        val follower = PreparationVoiceFollower(CoroutineScope(coroutineContext + Job()), 700) { follows++ }

        repeat(10) {
            follower.changed()
            advanceTimeBy(100)
        }
        advanceTimeBy(800)
        runCurrent()

        assertEquals(1, follows)
    }

    @Test fun `a change during a migration follows again after it finishes without overlap`() = runTest {
        var active = 0
        var mostActive = 0
        var started = 0
        var finished = 0
        val follower = PreparationVoiceFollower(CoroutineScope(coroutineContext + Job()), 700) {
            started++
            active++
            mostActive = maxOf(mostActive, active)
            delay(1000)
            active--
            finished++
        }

        follower.changed()
        advanceTimeBy(701)
        runCurrent()
        assertEquals(1, started)
        follower.changed()
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(2, started)
        assertEquals(2, finished, "the migration under way was not cut off")
        assertEquals(1, mostActive)
    }

    @Test fun `a run that throws with another change pending does not stop later changes being followed`() = runTest {
        var started = 0
        val follower = PreparationVoiceFollower(CoroutineScope(coroutineContext + Job()), 700) {
            started++
            if (started == 1) {
                delay(1000)
                error("queue read failed")
            }
        }

        follower.changed()
        advanceTimeBy(701)
        runCurrent()
        follower.changed() // pending while the first run is still going
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, started, "the pending change was followed after the failed run")

        follower.changed()
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(3, started, "a later change is still followed")
    }

    @Test fun `a run that never finishes is cut off at the timeout and later changes are followed`() = runTest {
        var started = 0
        val scope = CoroutineScope(coroutineContext + Job())
        val follower = PreparationVoiceFollower(scope, 700, timeoutMs = 5_000) {
            started++
            if (started == 1) awaitCancellation()
        }

        follower.changed()
        advanceTimeBy(701)
        runCurrent()
        assertEquals(1, started)
        advanceTimeBy(5_001)
        runCurrent()

        follower.changed()
        advanceTimeBy(701)
        runCurrent()
        assertEquals(2, started, "the stuck run did not keep the follower busy past the timeout")
        scope.cancel() // closing returns: nothing is left running
    }
}
