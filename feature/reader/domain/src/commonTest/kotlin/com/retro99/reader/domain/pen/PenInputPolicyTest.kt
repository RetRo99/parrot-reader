package com.retro99.reader.domain.pen

import kotlin.test.Test
import kotlin.test.assertEquals

class PenInputPolicyTest {

    private fun action(
        kind: PointerKind,
        tool: PenTool = PenTool.Pen,
        stylusSeen: Boolean = false,
        button: Boolean = false,
    ) = PenInputPolicy.action(kind, tool, stylusSeen, button)

    @Test
    fun `a finger draws when no stylus has been seen`() {
        assertEquals(PenAction.Draw, action(PointerKind.Finger))
        assertEquals(PenAction.Erase, action(PointerKind.Finger, PenTool.Eraser))
    }

    @Test
    fun `a stylus always draws and fingers then scroll instead`() {
        assertEquals(PenAction.Draw, action(PointerKind.Stylus))
        assertEquals(PenAction.Draw, action(PointerKind.Stylus, stylusSeen = true))
        assertEquals(PenAction.PassThrough, action(PointerKind.Finger, stylusSeen = true))
        assertEquals(PenAction.PassThrough, action(PointerKind.Finger, PenTool.Eraser, stylusSeen = true))
    }

    @Test
    fun `the move tool hands every touch to the page`() {
        for (kind in PointerKind.entries) {
            assertEquals(PenAction.PassThrough, action(kind, PenTool.Move), "$kind")
            assertEquals(PenAction.PassThrough, action(kind, PenTool.Move, stylusSeen = true), "$kind seen")
        }
    }

    @Test
    fun `the eraser end and the barrel button erase whatever the tool`() {
        assertEquals(PenAction.Erase, action(PointerKind.StylusEraser))
        assertEquals(PenAction.Erase, action(PointerKind.Stylus, button = true))
        assertEquals(PenAction.Erase, action(PointerKind.Stylus, PenTool.Eraser))
    }

    @Test
    fun `a mouse draws like a stylus and is never held back by palm rejection`() {
        assertEquals(PenAction.Draw, action(PointerKind.Mouse, stylusSeen = true))
        assertEquals(PenAction.Erase, action(PointerKind.Mouse, PenTool.Eraser, stylusSeen = true))
    }
}
