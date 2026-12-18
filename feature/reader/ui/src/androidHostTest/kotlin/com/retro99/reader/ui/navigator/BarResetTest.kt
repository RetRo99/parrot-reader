package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

/** Round 3 (d): the bar reset after leaving the saved chapter belongs to the chapter change that left it. */
class BarResetTest {

    @Test
    fun `the preparation after leaving the saved chapter resets the bar once`() {
        val reset = BarReset()
        reset.savedChapterLeft()
        assertEquals(true, reset.prepared())
        assertEquals(false, reset.prepared())
    }

    @Test
    fun `a change that prepares nothing uses the reset up so a later unrelated change does not reset`() {
        val reset = BarReset()
        reset.savedChapterLeft()
        reset.dropped() // onChapterChanged returned early: isReconnecting
        assertEquals(false, reset.prepared())
    }

    @Test
    fun `a preparation replaced before it finished passes the reset to the chapter shown`() {
        val reset = BarReset()
        reset.savedChapterLeft() // ch2 -> ch3, ch3's preparation cancelled by ch3 -> ch4
        assertEquals(true, reset.prepared()) // ch4's preparation
    }

    @Test
    fun `nothing left nothing reset`() {
        assertEquals(false, BarReset().prepared())
    }
}
