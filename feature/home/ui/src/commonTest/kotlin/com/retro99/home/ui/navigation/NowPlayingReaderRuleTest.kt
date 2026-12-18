package com.retro99.home.ui.navigation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Round 9, QA-BUG-1077: a Home made again while a Listen voice plays stays on Home. */
class NowPlayingReaderRuleTest {
    @Test
    fun `a Home made again while a book plays does not open its reader`() {
        val recreatedHome = NowPlayingReaderRule()
        assertFalse(recreatedHome.startedPlaying("b1"), "the book played before this Home existed")
        assertFalse(recreatedHome.startedPlaying("b1"))
    }

    @Test
    fun `a book that starts after Home is up opens its reader`() {
        val home = NowPlayingReaderRule()
        assertFalse(home.startedPlaying(null))
        assertTrue(home.startedPlaying("b1"), "a book picked from Android Auto")
        assertFalse(home.startedPlaying("b1"))
    }

    @Test
    fun `another book that starts while one plays opens its reader`() {
        val home = NowPlayingReaderRule()
        assertFalse(home.startedPlaying("b1"))
        assertTrue(home.startedPlaying("b2"))
    }

    @Test
    fun `a book that stops and starts again opens its reader again`() {
        val home = NowPlayingReaderRule()
        assertFalse(home.startedPlaying("b1"))
        assertFalse(home.startedPlaying(null))
        assertTrue(home.startedPlaying("b1"))
    }
}
