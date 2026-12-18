package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KokoroLookaheadTest {

    @Test
    fun `sentences with prepared audio are never made`() {
        val prepared = setOf(3, 4)
        assertEquals(5, nextKokoroSentence(from = 3, ahead = 2, lastIndex = 10, made = emptySet(), prepared = { it in prepared }))
    }

    @Test
    fun `nothing is made when every sentence ahead is prepared or made`() {
        assertNull(nextKokoroSentence(from = 3, ahead = 2, lastIndex = 10, made = setOf(4), prepared = { it != 4 }))
    }

    @Test
    fun `the lookahead stops at the chapter end`() {
        assertEquals(2, nextKokoroSentence(from = 1, ahead = 2, lastIndex = 2, made = setOf(1), prepared = { false }))
        assertNull(nextKokoroSentence(from = 3, ahead = 2, lastIndex = 2, made = emptySet(), prepared = { false }))
    }

    @Test
    fun `only sentences more than a few behind are let go`() {
        assertEquals(listOf(1, 2), kokoroSentencesToDrop(at = 6, behind = 3, made = setOf(1, 2, 3, 6, 7)))
        assertEquals(emptyList(), kokoroSentencesToDrop(at = 2, behind = 3, made = setOf(0, 1, 2)))
    }
}
