package com.retro99.base

import kotlin.time.measureTime
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosNetworkPathStateTest {

    @Test
    fun `before the first update a read is unknown and returns at once`() {
        val state = IosNetworkPathState()
        var metered = false
        var unmetered = true

        val took = measureTime {
            metered = state.metered
            unmetered = state.unmetered
        }

        assertTrue(metered, "unknown counts as metered, so the person is asked")
        assertFalse(unmetered, "unknown is not unmetered, so a backup waits")
        assertNull(state.snapshot.value)
        assertTrue(took.inWholeMilliseconds < 200, "a read must not wait for the monitor, took $took")
    }

    @Test
    fun `an update sets both flags together`() {
        val state = IosNetworkPathState()
        state.update(satisfied = true, costly = true)
        assertTrue(state.metered && !state.unmetered)

        state.update(satisfied = true, costly = false)
        assertTrue(!state.metered && state.unmetered)

        state.update(satisfied = false, costly = false)
        assertTrue(!state.metered && !state.unmetered)
    }
}
