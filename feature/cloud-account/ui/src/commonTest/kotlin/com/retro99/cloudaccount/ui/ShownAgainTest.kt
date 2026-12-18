package com.retro99.cloudaccount.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class ShownAgainTest {
    @Test
    fun `shown again reads storage again but first showing does not`() {
        var reads = 0
        val gate = ShownAgain { reads++ }
        gate.onShown()
        assertEquals(0, reads)
        gate.onShown()
        assertEquals(1, reads)
        gate.onShown()
        assertEquals(2, reads)
    }
}
