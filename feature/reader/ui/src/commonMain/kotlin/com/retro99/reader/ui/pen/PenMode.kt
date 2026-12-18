package com.retro99.reader.ui.pen

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.retro99.reader.domain.pen.PenPalette
import com.retro99.reader.domain.pen.PenTool
import com.retro99.reader.domain.pen.PenWidth

/**
 * What the reader chrome and a platform's PDF view share about pen mode. The PDF view of a platform
 * that can draw sets [available]; chrome shows the pen button only then, so a platform without ink
 * (iPhone and the web for now) shows nothing.
 */
@Stable
internal class PenMode {
    var available by mutableStateOf(false)
    var active by mutableStateOf(false)
    var tool by mutableStateOf(PenTool.Pen)
    var colorIndex by mutableIntStateOf(PenPalette.DEFAULT_INDEX)
    var width by mutableStateOf(PenWidth.Medium)
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)
    var loadFailed by mutableStateOf(false)

    /** A stylus touched the page this session: fingers stop drawing and scroll and zoom instead. */
    var stylusSeen by mutableStateOf(false)

    var undo: () -> Unit = {}
    var redo: () -> Unit = {}

    val color: Long get() = PenPalette.inks[colorIndex]

    companion object {
        /** Pen mode survives a rotation or any other activity recreation (QA-BUG-0491). */
        val Saver: androidx.compose.runtime.saveable.Saver<PenMode, List<Int>> = androidx.compose.runtime.saveable.Saver(
            save = { m -> listOf(if (m.active) 1 else 0, m.tool.ordinal, m.colorIndex, m.width.ordinal, if (m.stylusSeen) 1 else 0) },
            restore = { v ->
                PenMode().apply {
                    active = v[0] == 1
                    tool = PenTool.entries.getOrElse(v[1]) { PenTool.Pen }
                    colorIndex = v[2].takeIf { it in PenPalette.inks.indices } ?: PenPalette.DEFAULT_INDEX
                    width = PenWidth.entries.getOrElse(v[3]) { PenWidth.Medium }
                    stylusSeen = v[4] == 1
                }
            },
        )
    }
}

/** Null where the screen has no pen (not a PDF, or nothing provided it). */
internal val LocalPenMode = compositionLocalOf<PenMode?> { null }
