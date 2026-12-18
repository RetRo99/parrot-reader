package com.retro99.epub.implementation.narration

import com.retro99.epub.implementation.text.decodeEntities

/** One wrapped sentence piece: its span id and its text with entities decoded. */
/** One wrapped sentence piece: its span id, its text with entities decoded, and whether it is the only piece of its block (a heading or a paragraph of its own). */
class NarrationUnit(val id: String, val text: String, val ownBlock: Boolean = false)

class WrappedChapter(val xhtml: String, val units: List<NarrationUnit>)

private val skippedElements = setOf("script", "style", "svg", "math", "nav")

// Where one block of text ends and the next begins; a line break counts ("II.<br/>The Pool of Tears").
private val blockElements = setOf(
    "body", "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "br", "hr", "li", "ul", "ol", "dl", "dt", "dd", "table", "tr", "td", "th",
    "blockquote", "pre", "section", "article", "header", "footer", "aside", "figure", "figcaption", "center",
)

/**
 * Copies [xhtml] verbatim, except that text inside `<body>` (outside script, style, svg, math and
 * nav) is cut into sentence pieces and each piece with a letter or digit becomes
 * `<span id="pa-N">raw text</span>`, N counting up from [firstNumber].
 *
 * [split] gets the DECODED text of one text node and returns the sentence pieces as ranges
 * (`start..endInclusive`, ascending, over that decoded text); text between pieces stays in place.
 * Edge whitespace of a piece is left outside its span. A sentence running across inline tags
 * becomes one piece per text run.
 */
fun wrapSentences(xhtml: String, firstNumber: Int, split: (String) -> List<IntRange>): WrappedChapter {
    val out = StringBuilder(xhtml.length + xhtml.length / 4)
    val units = mutableListOf<NarrationUnit>()
    var number = firstNumber
    var inBody = false
    var skipDepth = 0
    var index = 0
    var blockFrom = 0 // units made before the block being read

    fun blockEdge() {
        if (units.size - blockFrom == 1) units[units.lastIndex] = units.last().let { NarrationUnit(it.id, it.text, ownBlock = true) }
        blockFrom = units.size
    }

    fun emitText(raw: String) {
        if (!inBody || skipDepth > 0 || raw.isEmpty()) {
            out.append(raw)
            return
        }
        val decoded = StringBuilder()
        val rawStart = IntArray(raw.length + 1) // decoded char -> raw offset; last = raw.length
        var i = 0
        while (i < raw.length) {
            var consumed = 1
            var piece: String = raw[i].toString()
            if (raw[i] == '&') {
                val end = raw.indexOf(';', i + 1)
                if (end > i && end - i <= 12) {
                    val candidate = raw.substring(i, end + 1)
                    val value = decodeEntities(candidate)
                    if (value != candidate) {
                        consumed = candidate.length
                        piece = value
                    }
                }
            }
            piece.forEach { c -> rawStart[decoded.length] = i; decoded.append(c) }
            i += consumed
        }
        rawStart[decoded.length] = raw.length
        val text = decoded.toString()
        var pos = 0 // decoded offset already copied
        for (range in split(text)) {
            var from = maxOf(range.first, pos)
            var to = minOf(range.last + 1, text.length)
            while (from < to && text[from].isWhitespace()) from++
            while (to > from && text[to - 1].isWhitespace()) to--
            if (from >= to || text.substring(from, to).none { it.isLetterOrDigit() }) continue
            out.append(raw, rawStart[pos], rawStart[from])
            val id = "pa-$number"
            number++
            out.append("<span id=\"").append(id).append("\">").append(raw, rawStart[from], rawStart[to]).append("</span>")
            units += NarrationUnit(id, text.substring(from, to))
            pos = to
        }
        out.append(raw, rawStart[pos], raw.length)
    }

    while (index < xhtml.length) {
        val lt = xhtml.indexOf('<', index)
        if (lt < 0) {
            emitText(xhtml.substring(index))
            break
        }
        emitText(xhtml.substring(index, lt))
        val end = when {
            xhtml.startsWith("<!--", lt) -> xhtml.indexOf("-->", lt + 4).let { if (it < 0) -1 else it + 2 }
            xhtml.startsWith("<![CDATA[", lt) -> xhtml.indexOf("]]>", lt + 9).let { if (it < 0) -1 else it + 2 }
            xhtml.startsWith("<?", lt) || xhtml.startsWith("<!", lt) -> xhtml.indexOf('>', lt + 2)
            else -> tagEnd(xhtml, lt + 1)
        }
        if (end < 0) { // unterminated markup: keep the rest as it is
            out.append(xhtml, lt, xhtml.length)
            break
        }
        val tag = xhtml.substring(lt, end + 1)
        out.append(tag)
        if (tag.startsWith("</")) {
            val name = tagName(tag, 2)
            if (name in blockElements) blockEdge()
            if (name == "body") inBody = false
            if (name in skippedElements && skipDepth > 0) skipDepth--
        } else if (!tag.startsWith("<!") && !tag.startsWith("<?")) {
            val name = tagName(tag, 1)
            if (name in blockElements) blockEdge()
            val selfClosing = tag.endsWith("/>")
            if (name == "body" && !selfClosing) inBody = true
            if (name in skippedElements && !selfClosing) skipDepth++
        }
        index = end + 1
    }
    blockEdge()
    return WrappedChapter(out.toString(), units)
}

private fun tagEnd(content: String, from: Int): Int {
    var quote = '\u0000'
    for (i in from until content.length) {
        val c = content[i]
        when {
            quote != '\u0000' -> if (c == quote) quote = '\u0000'
            c == '"' || c == '\'' -> quote = c
            c == '>' -> return i
        }
    }
    return -1
}

private fun tagName(tag: String, from: Int): String {
    var end = from
    while (end < tag.length && !tag[end].isWhitespace() && tag[end] != '/' && tag[end] != '>') end++
    return tag.substring(from, end).substringAfter(':').lowercase()
}
