package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.speedText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeedStepTest {
    @Test
    fun `faster and slower move a quarter step`() {
        assertEquals(1.25f, stepSpeed(1.0f, +1))
        assertEquals(0.75f, stepSpeed(1.0f, -1))
    }

    @Test
    fun `the speed stays between half and triple`() {
        assertEquals(0.5f, stepSpeed(0.5f, -1))
        assertEquals(3.0f, stepSpeed(3.0f, +1))
        assertFalse(canStepSpeed(0.5f, -1))
        assertFalse(canStepSpeed(3.0f, +1))
        assertTrue(canStepSpeed(0.5f, +1))
        assertTrue(canStepSpeed(3.0f, -1))
    }

    @Test
    fun `speed text drops a pointless decimal`() {
        assertEquals("1", speedText(1.0f))
        assertEquals("1.25", speedText(1.25f))
        assertEquals("0.5", speedText(0.5f))
        assertEquals("3", speedText(3.0f))
    }
}
