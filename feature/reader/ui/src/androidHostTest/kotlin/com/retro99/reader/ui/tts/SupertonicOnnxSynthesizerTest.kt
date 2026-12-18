package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

class SupertonicOnnxSynthesizerTest {

    @Test
    fun `Supertonic speaker IDs match packed voice order`() {
        // Given
        val expectedVoices = listOf(
            "supertonic:0" to "Ivy (female)",
            "supertonic:1" to "Maya (female)",
            "supertonic:2" to "Clara (female)",
            "supertonic:3" to "Ruby (female)",
            "supertonic:4" to "Willa (female)",
            "supertonic:5" to "Owen (male)",
            "supertonic:6" to "Hugo (male)",
            "supertonic:7" to "Felix (male)",
            "supertonic:8" to "Jasper (male)",
            "supertonic:9" to "Elliot (male)",
        )

        // When
        val actualVoices = SUPERTONIC_VOICES.map { voice -> voice.id to voice.name }

        // Then
        assertEquals(expectedVoices, actualVoices)
    }
}
