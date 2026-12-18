package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class WebControlsIdleTest {
    @Test
    fun the_web_reader_keeps_its_controls_up_for_5_seconds() {
        assertEquals(5_000L, controlsIdleMsFor(web = true))
    }

    @Test
    fun the_apps_keep_their_controls_up_for_5_seconds() {
        assertEquals(5_000L, controlsIdleMsFor(web = false))
    }
}
