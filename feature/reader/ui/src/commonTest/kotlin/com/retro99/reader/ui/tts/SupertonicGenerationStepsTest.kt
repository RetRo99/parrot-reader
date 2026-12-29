package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

class SupertonicGenerationStepsTest {

    @Test
    fun `Supertonic generates with five steps on every platform`() {
        // Given / When / Then
        assertEquals(5, SUPERTONIC_GENERATION_STEPS)
    }
}
