package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class NarrationSentenceTest {

    private val clips = setOf("mo-7-1-1", "mo-7-4-2", "mo-7-4-3")

    @Test
    fun `a sentence narration has a clip for is played as it is`() {
        assertEquals("mo-7-4-2", NarrationSentence.pick("mo-7-4-2", listOf("p12", "chapter011"), clips))
    }

    @Test
    fun `an app voice span inside an overlay sentence plays that overlay sentence`() {
        // The 2026-12-10 user report: Listen on a selection sent parrot-sentence-3 and narration restarted at mo-7-1-1.
        assertEquals("mo-7-4-2", NarrationSentence.pick("parrot-sentence-3", listOf("mo-7-4-2", "p12", "chapter011"), clips))
    }

    @Test
    fun `the nearest enclosing overlay sentence wins`() {
        assertEquals("mo-7-4-3", NarrationSentence.pick("parrot-sentence-9", listOf("p12", "mo-7-4-3", "mo-7-4-2"), clips))
    }

    @Test
    fun `an id with no overlay sentence around it is passed on unchanged`() {
        assertEquals("chapter011", NarrationSentence.pick("chapter011", emptyList(), clips))
        assertEquals("parrot-sentence-1", NarrationSentence.pick("parrot-sentence-1", listOf("p1"), clips))
    }

    @Test
    fun `the page script answer is read as the list of enclosing ids`() {
        assertEquals(listOf("mo-7-4-2", "p12"), NarrationSentence.parseIds("\"[\\\"mo-7-4-2\\\",\\\"p12\\\"]\""))
        assertEquals(emptyList(), NarrationSentence.parseIds(null))
        assertEquals(emptyList(), NarrationSentence.parseIds("\"not json\""))
    }
}
