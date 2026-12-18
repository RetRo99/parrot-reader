package com.retro99.reader.domain.position

/**
 * Where the reader is inside one chapter, as the page reports it: the chapter's [progression] (0..1, which follows the
 * layout, so images and spacing make it differ from the share of characters) and, when the reader can say it, the
 * selected or first visible words themselves: [quote] and the text [before] it.
 */
data class ReadingLocator(
    val progression: Double? = null,
    val quote: String = "",
    val before: String = "",
)

private const val LOCATOR_TAIL = 24

/**
 * The character offset in [text] before which everything has been read, for a reader at [locator] in the chapter
 * that spans [chapterStart] until [chapterEnd] (end exclusive). Text before the offset is safe to use without
 * spoiling; nothing from the offset on is.
 *
 * The words ([ReadingLocator.quote] and [ReadingLocator.before]) are found in the chapter, after entities, no-break
 * spaces and curly quotes are made plain on both sides, and the offset is where they start. When they occur more than
 * once the EARLIEST is taken: a progression follows the layout and not the characters (an image-heavy chapter puts it
 * far too late), so it is never trusted to pick the later one. When the words cannot be found (no text before them, a
 * selection across elements) the offset is [chapterStart], so only earlier chapters count: a progression cannot say
 * how much text has been read, and an offset too early costs a few mentions, too late costs a spoiler.
 */
fun textBeforePosition(text: CharSequence, chapterStart: Int, chapterEnd: Int, locator: ReadingLocator): Int =
    locate(text, chapterStart, chapterEnd, locator.quote, locator.before) ?: chapterStart

private fun locate(text: CharSequence, start: Int, end: Int, quote: String, before: String): Int? {
    val words = plain(quote)
    val tail = plain(before).takeLast(LOCATOR_TAIL)
    val token = words.takeWhile { it.isLetterOrDigit() }
    if (words.isEmpty() || tail.isEmpty() || token.isEmpty()) return null
    val head = words.take(LOCATOR_TAIL)
    var from = start
    while (true) {
        val at = text.indexOf(token, from)
        if (at < 0 || at + token.length > end) return null
        val ahead = plain(text.subSequence(maxOf(start, at - 4 * LOCATOR_TAIL), at))
        val here = plain(text.subSequence(at, minOf(end, at + 2 * head.length + 8)))
        if (ahead.endsWith(tail) && here.startsWith(head)) return at
        from = at + 1
    }
}

private val numericEntity = Regex("&#(x?)([0-9a-fA-F]+);")

/** [text] as plain words: entities decoded, curly quotes straight, every run of whitespace (no-break included) one space, none at the ends. */
internal fun plain(text: CharSequence): String {
    var s = text.toString()
    if ('&' in s) {
        s = numericEntity.replace(s) { m -> m.groupValues[2].toIntOrNull(if (m.groupValues[1].isEmpty()) 10 else 16)?.takeIf { it in 1..0xFFFF }?.toChar()?.toString() ?: m.value }
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    }
    val out = StringBuilder()
    var gap = false
    for (c in s) {
        if (c.isWhitespace()) gap = true
        else {
            if (gap && out.isNotEmpty()) out.append(' ')
            gap = false
            out.append(when (c) { '\u2018', '\u2019', '\u02bc' -> '\''; '\u201c', '\u201d', '\u201e' -> '"'; else -> c })
        }
    }
    return out.toString()
}
