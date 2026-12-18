package com.retro99.reader.ui.service

/**
 * [html] with every fixed-length min-width in its style elements and style attributes capped at the
 * page: `min-width:32em` becomes `min-width:min(32em, 100%)`. A min-width wider than the screen
 * makes the chapter wider than the screen, so lines run off the right edge and, paginated, every
 * column is that wide (Wikisource exports, `.prp-pages-output .chapter{min-width:32em}`, QA-BUG-0725).
 * A min-width that fits is unchanged. Linked stylesheets go through [capFixedMinWidthsInCss].
 */
fun capFixedMinWidths(html: String): String =
    STYLE_ELEMENT.replace(html) { it.groupValues[1] + capFixedMinWidthsInCss(it.groupValues[2]) + it.groupValues[3] }
        .let { STYLE_ATTRIBUTE.replace(it) { m ->
            val double = m.groups[3] != null
            val q = if (double) "\"" else "'"
            m.groupValues[1] + m.groupValues[2] + q + capFixedMinWidthsInCss(if (double) m.groupValues[3] else m.groupValues[4]) + q
        } }

/**
 * [css] with each `min-width: <fixed length>` declaration capped as in [capFixedMinWidths]. Comments,
 * quoted strings and anything inside parentheses (`@media (min-width:30em)`) are skipped.
 */
fun capFixedMinWidthsInCss(css: String): String {
    if (!css.contains("min-width", ignoreCase = true)) return css
    val out = StringBuilder()
    var i = 0
    var depth = 0
    while (i < css.length) {
        val c = css[i]
        val skipTo = when {
            css.startsWith("/*", i) -> css.indexOf("*/", i + 2).let { if (it < 0) css.length else it + 2 }
            c == '"' || c == '\'' -> stringEnd(css, i)
            else -> -1
        }
        if (skipTo >= 0) { out.append(css, i, skipTo); i = skipTo; continue }
        if (c == '(') depth++ else if (c == ')' && depth > 0) depth--
        val m = if (depth == 0 && (c == 'm' || c == 'M') && (i == 0 || !css[i - 1].isNameChar())) FIXED_MIN_WIDTH.matchAt(css, i) else null
        if (m == null) { out.append(c); i++; continue }
        val length = m.groupValues[1]
        out.append(m.value.removeSuffix(length)).append("min(").append(length).append(", 100%)")
        i += m.value.length
    }
    return out.toString()
}

/** A css file's bytes with [capFixedMinWidthsInCss] applied; the same bytes when they are not UTF-8 or nothing changes. */
fun capCssBytes(bytes: ByteArray): ByteArray = try {
    val text = bytes.decodeToString(throwOnInvalidSequence = true)
    val capped = capFixedMinWidthsInCss(text)
    if (capped == text) bytes else capped.encodeToByteArray()
} catch (e: Exception) {
    bytes
}

private fun Char.isNameChar() = isLetterOrDigit() || this == '_' || this == '-'

// The end of the string that starts at [start]: after its closing quote, or at a newline (an unterminated string ends there).
private fun stringEnd(css: String, start: Int): Int {
    var j = start + 1
    while (j < css.length) {
        when (css[j]) {
            '\\' -> j++
            css[start] -> return j + 1
            '\n' -> return j
        }
        j++
    }
    return css.length
}

private val STYLE_ELEMENT = Regex("(<style\\b[^>]*>)(.*?)(</style\\s*>)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val STYLE_ATTRIBUTE = Regex("(\\s)(style\\s*=\\s*)(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE)
private val FIXED_MIN_WIDTH = Regex(
    "min-width\\s*:\\s*(\\d*\\.?\\d+(?:em|rem|px|pt|pc|cm|mm|in|ch|ex))(?=\\s*(?:;|\\}|!|\$))",
    RegexOption.IGNORE_CASE,
)
