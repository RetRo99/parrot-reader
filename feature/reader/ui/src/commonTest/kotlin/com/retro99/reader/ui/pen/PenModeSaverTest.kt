package com.retro99.reader.ui.pen

import androidx.compose.runtime.saveable.SaverScope
import com.retro99.reader.domain.pen.PenTool
import com.retro99.reader.domain.pen.PenWidth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PenModeSaverTest {
    private val scope = SaverScope { true }

    @Test
    fun `pen mode comes back after a recreation with its tool ink width and stylus flag`() {
        val before = PenMode().apply {
            active = true
            tool = PenTool.Eraser
            colorIndex = 3
            width = PenWidth.Thick
            stylusSeen = true
        }
        val saved = with(PenMode.Saver) { scope.save(before) }!!
        val after = PenMode.Saver.restore(saved)!!
        assertTrue(after.active)
        assertEquals(PenTool.Eraser, after.tool)
        assertEquals(3, after.colorIndex)
        assertEquals(PenWidth.Thick, after.width)
        assertTrue(after.stylusSeen)
    }

    @Test
    fun `an unknown saved ink index falls back to the default ink`() {
        val after = PenMode.Saver.restore(listOf(1, 0, 99, 1, 0))!!
        assertEquals(com.retro99.reader.domain.pen.PenPalette.DEFAULT_INDEX, after.colorIndex)
    }
}
