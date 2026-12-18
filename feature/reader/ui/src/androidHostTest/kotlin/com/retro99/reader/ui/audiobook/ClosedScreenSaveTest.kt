package com.retro99.reader.ui.audiobook

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals

class ClosedScreenSaveTest {
    private var saves = 0
    private val rule = ClosedScreenSave(CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun savesOnEveryPauseWhileTheScreenIsClosed() {
        rule.set { saves++ }
        rule.onStopped(hasTracks = true)
        rule.onStopped(hasTracks = true)
        assertEquals(2, saves)
    }

    @Test
    fun savesNothingOnceAScreenHoldsThePlayerAgain() {
        rule.set { saves++ }
        rule.set(null)
        rule.onStopped(hasTracks = true)
        rule.onStopped(hasTracks = true, last = true)
        assertEquals(0, saves)
    }

    @Test
    fun savesOnceMoreAsThePlayerGoesThenStops() {
        rule.set { saves++ }
        rule.onStopped(hasTracks = true, last = true)
        rule.onStopped(hasTracks = true)
        assertEquals(1, saves)
    }

    @Test
    fun skipsAPlayerWhoseTracksWereClearedSinceItsPlaceReadsZero() {
        rule.set { saves++ }
        rule.onStopped(hasTracks = false, last = true)
        assertEquals(0, saves)
    }
}
