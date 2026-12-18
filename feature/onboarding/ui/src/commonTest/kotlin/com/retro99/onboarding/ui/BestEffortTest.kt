package com.retro99.onboarding.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BestEffortTest {
    @Test
    fun `a failing step is swallowed so setup can still end`() = runTest {
        var ran = false
        bestEffort { ran = true; error("settings unreadable") }
        assertEquals(true, ran)
    }

    @Test
    fun `an empty flow is swallowed`() = runTest {
        bestEffort { throw NoSuchElementException("empty flow") }
    }

    @Test
    fun `a fatal Error is not swallowed`() = runTest {
        class Fatal : Error("fatal")
        assertFailsWith<Fatal> { bestEffort { throw Fatal() } }
    }

    @Test
    fun `cancellation is not swallowed`() = runTest {
        assertFailsWith<CancellationException> { bestEffort { throw CancellationException("gone") } }
    }
}
