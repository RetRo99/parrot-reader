package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class ControlsLiftTest {
    @Test
    fun `the dock reaching into the page lifts the pills by its height`() {
        assertEquals(300f, controlsLiftPx(pageBottomPx = 2000f, controlsTopPx = 1700f))
    }

    @Test
    fun `controls below the page lift nothing`() {
        assertEquals(0f, controlsLiftPx(pageBottomPx = 2000f, controlsTopPx = 2100f))
    }

    @Test
    fun `an unmeasured dock lifts nothing`() {
        assertEquals(0f, controlsLiftPx(pageBottomPx = 2000f, controlsTopPx = null))
        assertEquals(0f, controlsLiftPx(pageBottomPx = null, controlsTopPx = 1700f))
    }
}
