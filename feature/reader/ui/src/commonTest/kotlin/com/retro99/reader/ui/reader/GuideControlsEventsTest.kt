package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-2671: what the guide hears when the reader's controls show. */
class GuideControlsEventsTest {
    @Test
    fun `controls already up when the reader opens are heard but not as the person showing them`() {
        assertEquals(listOf("controls"), guideControlsEvents(previous = null, now = true))
    }

    @Test
    fun `controls shown after the reader was on screen are also the person using the middle zone`() {
        assertEquals(listOf("controls:toggled", "controls"), guideControlsEvents(previous = false, now = true))
    }

    @Test
    fun `hiding the controls says nothing`() {
        assertEquals(emptyList(), guideControlsEvents(previous = true, now = false))
        assertEquals(emptyList(), guideControlsEvents(previous = null, now = false))
    }

    @Test
    fun `controls staying up say nothing again`() {
        assertEquals(emptyList(), guideControlsEvents(previous = true, now = true))
    }
}
