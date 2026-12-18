package com.retro99.base

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StartupSignalsTest {
    @AfterTest fun reset() = StartupSignals.resetForTest()

    @Test fun `the first activity arms the signal and it fires once`() {
        var fired = 0
        assertTrue(StartupSignals.armForColdStart { fired++ })
        StartupSignals.libraryShown()
        StartupSignals.libraryShown()
        assertEquals(1, fired)
    }

    @Test fun `a recreate or warm start is not armed`() {
        var fired = 0
        StartupSignals.armForColdStart { fired++ }
        StartupSignals.libraryShown()
        assertFalse(StartupSignals.armForColdStart { fired += 10 })
        StartupSignals.libraryShown()
        assertEquals(1, fired)
    }

    @Test fun `a second activity before the shelf shows does not replace the first listener`() {
        var which = ""
        StartupSignals.armForColdStart { which = "first" }
        StartupSignals.armForColdStart { which = "second" }
        StartupSignals.libraryShown()
        assertEquals("first", which)
    }

    @Test fun `auto-prepare holds until the shelf is drawn or the hold ends`() {
        assertEquals(15_000L, autoPrepareHoldMs(shelfDrawn = false, processAgeMs = 0))
        assertEquals(10_000L, autoPrepareHoldMs(shelfDrawn = false, processAgeMs = 5_000))
        assertEquals(0L, autoPrepareHoldMs(shelfDrawn = false, processAgeMs = 15_000))
        assertEquals(0L, autoPrepareHoldMs(shelfDrawn = false, processAgeMs = 90_000))
        assertEquals(0L, autoPrepareHoldMs(shelfDrawn = true, processAgeMs = 0))
        assertEquals(15_000L, autoPrepareHoldMs(shelfDrawn = false, processAgeMs = -3))
    }

    @Test fun `the shelf flag is set when the library shows even without a listener`() {
        assertFalse(StartupSignals.shelfDrawn)
        StartupSignals.libraryShown()
        assertTrue(StartupSignals.shelfDrawn)
    }
}
