package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DoubleTapDetectorTest {

    @Test
    fun `tap detector checks the generated TTS sentence before nested IDs`() {
        // When
        val script = DoubleTapDetector.getTapDetectionScript()

        // Then
        val ttsSentenceLookup = script.indexOf("closest('.parrot-sentence')")
        val genericIdLookup = script.indexOf("while (element && element !== document.body)")
        assertTrue(ttsSentenceLookup >= 0)
        assertTrue(genericIdLookup > ttsSentenceLookup)
    }

    @Test
    fun `a tap between two lines is given by the rule that needs no caret from the page`() {
        // Firefox has no caretRangeFromPoint: the rule works from the sentences' own line boxes (GapTapRuleTest).
        val script = DoubleTapDetector.getTapDetectionScript()
        assertTrue("window.__parrotGapTap" in script)
        assertFalse("caretRangeFromPoint" in script)
    }
}
