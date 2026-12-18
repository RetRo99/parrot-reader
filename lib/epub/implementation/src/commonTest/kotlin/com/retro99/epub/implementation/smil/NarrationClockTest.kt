package com.retro99.epub.implementation.smil

import com.retro99.epub.api.NarrationClock
import com.retro99.epub.api.SmilClip
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The same cases as web/tools/narration-clock-check.mjs runs on narration-clock.mjs.
class NarrationClockTest {
    // Chapter 1's clips in a file chapter 2 goes on in after 6 s.
    private val chapterOne = listOf(clip(0.0, 2.0), clip(2.0, 4.5), clip(5.0, 6.0))

    @Test
    fun `the clip at a time is the one whose span holds it`() {
        assertEquals(chapterOne[0], NarrationClock.clipAt(chapterOne, 0.0))
        assertEquals(chapterOne[1], NarrationClock.clipAt(chapterOne, 2.0))
        assertEquals(chapterOne[2], NarrationClock.clipAt(chapterOne, 5.99))
        assertNull(NarrationClock.clipAt(chapterOne, 4.7))
        assertNull(NarrationClock.clipAt(chapterOne, 6.0))
        assertNull(NarrationClock.clipAt(emptyList<SmilClip>(), 1.0))
    }

    @Test
    fun `a chapter ends just after its last clip even when the file goes on`() {
        assertFalse(NarrationClock.ended(chapterOne, 6.2))
        assertTrue(NarrationClock.ended(chapterOne, 6.21))
        assertFalse(NarrationClock.ended(emptyList(), 100.0))
    }

    @Test
    fun `a page share picks the clip at that share of the chapter`() {
        assertNull(NarrationClock.clipIndexForProgression(null, 3))
        assertNull(NarrationClock.clipIndexForProgression(0.0, 3))
        assertNull(NarrationClock.clipIndexForProgression(0.5, 0))
        assertEquals(1, NarrationClock.clipIndexForProgression(0.5, 3))
        assertEquals(2, NarrationClock.clipIndexForProgression(1.0, 3))
    }

    @Test
    fun `a sentence split over two audio files counts once for a page share`() {
        // s2 spans two files, so it has two clips: 4 sentences in 5 clips. Half of the chapter is the start of s3, clip 3.
        val sentences = listOf("s1", "s2", "s2", "s3", "s4")
        assertEquals(3, NarrationClock.clipIndexForProgression(0.5, sentences))
        assertEquals(1, NarrationClock.clipIndexForProgression(0.25, sentences)) // the first clip of s2, not its tail
        assertEquals(4, NarrationClock.clipIndexForProgression(1.0, sentences))
        assertNull(NarrationClock.clipIndexForProgression(null, sentences))
        assertNull(NarrationClock.clipIndexForProgression(0.5, emptyList<String>()))
    }

    // QA-BUG-0481: the in-app service (href and fragment kept apart; Ktor gives "" for no fragment) and the headless/save path
    // (the text source as written) count sentences by the one rule.
    private val clipTexts = listOf(
        "ch.xhtml" to null, // no fragment
        "ch.xhtml" to "", // empty fragment (what a URL parser gives for none)
        "ch.xhtml" to "", // the same again
        "ch.xhtml" to "s1",
        "ch.xhtml" to "s1", // second clip of s1, in the next audio file
        "ch.xhtml" to "s2",
    )

    private fun serviceKeys() = clipTexts.map { (href, fragment) -> NarrationClock.sentenceKey(href, fragment) }
    private fun headlessKeys() = clipTexts.map { (href, fragment) -> NarrationClock.sentenceKey(if (fragment == null) href else "$href#$fragment") }

    @Test
    fun `fragmentless and empty fragment clips are each their own sentence on both paths`() {
        assertEquals(listOf(null, null, null, "ch.xhtml#s1", "ch.xhtml#s1", "ch.xhtml#s2"), serviceKeys())
        assertEquals(serviceKeys(), headlessKeys())
    }

    @Test
    fun `a page share counts repeated empty fragments one sentence each and a split sentence once`() {
        // 6 clips, 5 sentences: half of the chapter is the second sentence of five... (0.5 * 5 = 2.5 -> the third, clip 2).
        assertEquals(2, NarrationClock.clipIndexForProgression(0.5, serviceKeys()))
        assertEquals(NarrationClock.clipIndexForProgression(0.5, serviceKeys()), NarrationClock.clipIndexForProgression(0.5, headlessKeys()))
        assertEquals(3, NarrationClock.clipIndexForProgression(0.75, serviceKeys())) // the first clip of s1, not its tail
        assertEquals(5, NarrationClock.clipIndexForProgression(1.0, serviceKeys()))
        // All-empty fragments: every clip its own sentence, so the share is the clip share.
        val empties = List(4) { NarrationClock.sentenceKey("ch.xhtml", "") }
        assertEquals(2, NarrationClock.clipIndexForProgression(0.5, empties))
    }

    private fun clip(begin: Double, end: Double) = SmilClip("ch1.xhtml#s$begin", "book.mp3", begin, end)
}
