package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.PositionUiModel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** R3 round 3, item 3 (QA-BUG-0821): the "Back to where I was" pill gives way to the return chip, never both. */
class BackToOriginShownTest {
    private fun at(position: Int) = PositionUiModel(
        createdAt = null, href = "ch.xhtml", type = "application/xhtml+xml", title = null, progression = 0.0,
        position = position, totalProgression = null, chapterIndex = null, totalChapters = null,
    )

    private val jumped = ReturnHistory().jumped(at(10), JumpKind.CONTENTS)

    @Test
    fun `the pill hides while the chip shows`() {
        assertFalse(backToOriginShown(origin = at(10), history = jumped, chipsVisible = true))
    }

    @Test
    fun `the pill shows when the controls are down and the chip is not on screen`() {
        assertTrue(backToOriginShown(origin = at(10), history = jumped, chipsVisible = false))
    }

    @Test
    fun `the pill shows with the controls up when the chip has no way back to offer`() {
        assertTrue(backToOriginShown(origin = at(10), history = ReturnHistory(), chipsVisible = true))
    }

    @Test
    fun `no origin means no pill`() {
        assertFalse(backToOriginShown(origin = null, history = jumped, chipsVisible = false))
    }
}
