package com.retro99.onboarding.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** own-book-r1 fix round 2 (L4): a card too short for the whole opening ends its last line with an ellipsis only when that line stops inside a sentence. */
class CutEllipsisTest {
    private val text = "She was tired of sitting. Once or twice she had peeped into the book. \"Why?\" thought Alice (to herself)."

    @Test
    fun `a cut inside a sentence is mid sentence`() {
        assertTrue(endsMidSentence(text, text.indexOf("she had") + 7))
        assertTrue(endsMidSentence(text, text.indexOf("Alice") + 5))
    }

    @Test
    fun `a cut on a sentence end is not mid sentence even with closing quotes or a trailing space`() {
        assertFalse(endsMidSentence(text, text.indexOf("sitting.") + 8))
        assertFalse(endsMidSentence(text, text.indexOf("sitting.") + 9))
        assertFalse(endsMidSentence(text, text.indexOf("Why?\"") + 5))
        assertFalse(endsMidSentence(text, text.length))
    }
}
