package com.retro99.parrot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.retro99.parrot.navigation.HomeExposureGate
import com.retro99.parrot.navigation.RootHomeEntry

class ComposeAppCommonTest {

    @Test
    fun example() {
        assertEquals(3, 1 + 2)
    }

    @Test
    fun setupReaderReportsHomeOnlyWhenTheTabBecomesVisible() {
        val entry = RootHomeEntry(1, "onboarding", "start_reading", openBookOnArrival = "frankenstein")
        assertFalse(entry.isHomeRouteVisible(homeTabVisible = false))
        val consumed = entry.copy(openBookOnArrival = null)
        assertFalse(consumed.isHomeRouteVisible(homeTabVisible = false))
        assertTrue(consumed.isHomeRouteVisible(homeTabVisible = true))
        assertTrue(entry.copy(entryPoint = "go_to_library").isHomeRouteVisible(homeTabVisible = false))
    }

    @Test
    fun homeExposureGateRejectsStaleAndDuplicateVisibilityCallbacks() {
        val gate = HomeExposureGate()

        assertFalse(gate.shouldReport(entryId = 1, visibleEntryId = 2))
        assertTrue(gate.shouldReport(entryId = 1, visibleEntryId = 1))
        assertFalse(gate.shouldReport(entryId = 1, visibleEntryId = 1))
        assertTrue(gate.shouldReport(entryId = 2, visibleEntryId = 2))
    }
}
