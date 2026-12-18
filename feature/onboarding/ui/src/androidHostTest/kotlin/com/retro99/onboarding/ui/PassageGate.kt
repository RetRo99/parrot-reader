package com.retro99.onboarding.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Constraints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlin.math.ceil

/**
 * The gate for the passage of a book card (fix round 3, M1). The expectation comes from a measurement of the WHOLE [passage] made here, with the
 * font, size and width the card's text was laid out with, never from the card's own cut layout: [shown] is only read for what the card drew.
 *
 * The card must: show a whole number of lines that fills its [viewportPx] to within a pixel; show at least [minLines]; end with no ellipsis when
 * the passage fits; and, when it does not, end the last line with an ellipsis exactly when that line stops inside a sentence.
 */
internal fun assertPassageGate(label: String, shown: TextLayoutResult, viewportPx: Int, passage: String, minLines: Int = 5) {
    val input = shown.layoutInput
    val full = TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection)
        .measure(AnnotatedString(passage), input.style, constraints = Constraints(maxWidth = input.constraints.maxWidth))
    val whole = (0 until full.lineCount).count { ceil(full.getLineBottom(it)).toInt() <= viewportPx }
    assertTrue("$label: the viewport of $viewportPx px holds no whole line of ${full.lineCount}", whole >= 1)
    assertTrue("$label: $whole whole lines fit, at least $minLines are needed (passage of ${full.lineCount} lines)", whole >= minLines)
    val end = ceil(full.getLineBottom(whole - 1)).toInt()
    assertTrue("$label: the viewport is $viewportPx px, whole lines end at $end px: the last line is cut or there is a strip under it", viewportPx - end in 0..1)
    assertEquals("$label: lines drawn", whole, shown.lineCount)
    assertEquals("$label: the text drawn", passage, shown.layoutInput.text.text)
    val ellipsized = (0 until shown.lineCount).filter { shown.isLineEllipsized(it) }
    if (whole == full.lineCount) {
        assertTrue("$label: the passage fits in $whole lines and line(s) $ellipsized got an ellipsis", ellipsized.isEmpty())
        assertFalse("$label: the passage fits but is reported cut", shown.didOverflowHeight)
    } else {
        val tail = passage.substring(0, full.getLineEnd(whole - 1, visibleEnd = true)).trimEnd()
        val midSentence = !Regex("""[.!?…]["'”’)]*$""").containsMatchIn(tail)
        assertEquals("$label: stops after \"…${tail.takeLast(24)}\", mid-sentence=$midSentence, ellipsis on line(s) $ellipsized", if (midSentence) listOf(whole - 1) else emptyList<Int>(), ellipsized)
    }
}
