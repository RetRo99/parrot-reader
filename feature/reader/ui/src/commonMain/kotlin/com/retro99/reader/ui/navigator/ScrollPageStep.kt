package com.retro99.reader.ui.navigator

import kotlin.math.abs

/**
 * Scroll mode's page step, for an edge tap, a key or the < > buttons. Readium's goForward and
 * goBackward open the next (or previous) file there, 30 pages away, so the page is scrolled one
 * screen less a line instead, and only a page already at its end (or start) leaves the file.
 */
object ScrollPageStep {
    /** The page's scroll top, its height, its content's height and a line, in CSS pixels. */
    const val MEASURE = """(function() {
        const root = document.scrollingElement, style = getComputedStyle(document.body);
        const line = parseFloat(style.lineHeight) || parseFloat(style.fontSize) * 1.5 || 24;
        return [root.scrollTop, window.innerHeight, root.scrollHeight, line].join(',');
    })()"""

    /** Where [MEASURE]'s page scrolls to, or null when it cannot move that way: then the file changes. */
    fun target(measured: String?, forward: Boolean): Double? {
        val numbers = measured?.trim('"')?.split(',')?.mapNotNull { it.toDoubleOrNull() }
        if (numbers?.size != 4) return null
        val (top, viewport, content, line) = numbers
        val step = maxOf(viewport - line, viewport / 2) // the line read last stays on screen
        val to = (if (forward) top + step else top - step).coerceIn(0.0, maxOf(content - viewport, 0.0))
        return to.takeIf { abs(it - top) >= 1 }
    }

    fun scrollTo(top: Double): String = "(function() { document.scrollingElement.scrollTop = $top; return true; })()"
}
