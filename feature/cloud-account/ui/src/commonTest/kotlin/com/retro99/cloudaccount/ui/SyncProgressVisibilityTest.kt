package com.retro99.cloudaccount.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncProgressVisibilityTest {
    @Test
    fun `fast sync results retain a visible progress interval`() {
        assertEquals(400L, minimumVisibleSyncDelayMillis(100L))
        assertEquals(0L, minimumVisibleSyncDelayMillis(500L))
        assertEquals(0L, minimumVisibleSyncDelayMillis(900L))
    }
}
