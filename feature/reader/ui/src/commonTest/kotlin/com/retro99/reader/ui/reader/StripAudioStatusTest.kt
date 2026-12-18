package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-2320: the strip does not repeat the voice the mini player names. */
class StripAudioStatusTest {
    @Test fun withNoSentencePositionTheStripSaysNothingAboutTheVoice() {
        assertEquals("", listenStripLabel(isNarration = false, narrationText = "1:00 / 2:00", sentenceLabel = null))
    }

    @Test fun aSentencePositionStaysOnTheStrip() {
        assertEquals("Sentence 3 of 9", listenStripLabel(false, "1:00 / 2:00", "Sentence 3 of 9"))
    }

    @Test fun narrationKeepsItsTimes() {
        assertEquals("1:00 / 2:00", listenStripLabel(true, "1:00 / 2:00", null))
    }

    @Test fun anEmptyStripLabelMeansNoAudioTextOnTheStrip() {
        assertNull(stripAudioStatus(listenStripLabel(false, "", null)))
        assertNull(stripAudioStatus("  "))
    }
}
