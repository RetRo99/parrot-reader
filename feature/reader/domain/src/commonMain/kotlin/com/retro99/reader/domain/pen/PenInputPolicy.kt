package com.retro99.reader.domain.pen

enum class PenTool { Pen, Eraser, Move }

enum class PointerKind { Finger, Stylus, StylusEraser, Mouse }

enum class PenAction { PassThrough, Draw, Erase }

/** What a touch that lands on a page in pen mode does. */
object PenInputPolicy {
    /**
     * [stylusSeen]: a stylus has touched the page before in this reading session. Fingers then stop
     * drawing (palm rejection) and scroll and zoom instead. The Move tool hands every touch to the
     * PDF view. The stylus's eraser end, or its barrel button, erases whatever the tool.
     */
    fun action(kind: PointerKind, tool: PenTool, stylusSeen: Boolean, stylusButton: Boolean): PenAction {
        if (tool == PenTool.Move) return PenAction.PassThrough
        if (kind == PointerKind.Finger && stylusSeen) return PenAction.PassThrough
        val erase = kind == PointerKind.StylusEraser || stylusButton || tool == PenTool.Eraser
        return if (erase) PenAction.Erase else PenAction.Draw
    }
}
