package com.retro99.saved.ui.dictionary

private val LINE_NUMBER = Regex("^\\s*\\d{1,3}\\s+")

/**
 * The dictionary's licence files as plain paragraphs (QA-BUG-2342): no "=====" rules, no line numbers,
 * hard-wrapped lines joined, a blank line ends a paragraph.
 */
internal fun licenceParagraphs(raw: String): List<String> {
    val paragraphs = mutableListOf<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotEmpty()) paragraphs += current.toString()
        current.clear()
    }
    for (line in raw.lines()) {
        val text = line.replace(LINE_NUMBER, "").trim()
        val rule = text.isNotEmpty() && text.all { it in "=-*_~#" }
        when {
            text.isEmpty() || rule -> flush()
            else -> { if (current.isNotEmpty()) current.append(' '); current.append(text) }
        }
    }
    flush()
    return paragraphs
}
