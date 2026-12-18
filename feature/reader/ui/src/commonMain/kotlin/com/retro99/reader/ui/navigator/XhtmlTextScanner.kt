package com.retro99.reader.ui.navigator

/**
 * The text nodes of a chapter's XHTML, as the reader's own `TreeWalker` would visit them.
 *
 * This is deliberately not a DOM parser. What the reader's script needs from the document
 * is exactly three things — the text nodes under `<body>` in document order, the nearest
 * block ancestor of each, and whether the chapter already carries sentence elements — and a
 * scanner that produces those is something this run can hold to the script's behaviour
 * character for character. A general parser would bring its own whitespace and entity
 * rules, which would then have to be bent back into the WebView's; and no new library is
 * allowed in this run in any case.
 */

/** One text node: its value exactly as it appears, and which block element it sits in. */
internal data class XhtmlTextRun(val text: String, val block: Int)

/** One element that already marks a sentence, as `collect()` would read it. */
internal data class XhtmlSentenceElement(
    val id: String?,
    /** The element's `textContent`: every descendant text node, whitespace and all. */
    val text: String,
    /** `el.querySelector(sentenceSelector)`: a sentence inside a sentence is skipped. */
    val hasNestedSentence: Boolean,
)

internal data class XhtmlChapterDom(
    val runs: List<XhtmlTextRun>,
    val sentenceElements: List<XhtmlSentenceElement>,
)

/**
 * The blocks the reader's `findTextBlock` looks for:
 * `p,h1,h2,h3,h4,h5,h6,li,blockquote,figcaption,td,th,dt,dd,div,section,article`.
 */
private val BLOCK_TAGS = setOf(
    "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "figcaption",
    "td", "th", "dt", "dd", "div", "section", "article",
)

/** Elements with no closing tag and no children, so never on the ancestor stack. */
private val VOID_TAGS = setOf(
    "area", "base", "br", "col", "embed", "hr", "img", "input", "link",
    "meta", "param", "source", "track", "wbr",
)

/** The reader rejects a text node whose parent is one of these, whatever it contains. */
private val NON_TEXT_TAGS = setOf("script", "style", "noscript")

/** `document.body` itself, the block every text node outside a real block belongs to. */
private const val BODY_BLOCK = 0

@Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")
internal fun scanXhtml(xhtml: String): XhtmlChapterDom {
    val runs = mutableListOf<XhtmlTextRun>()
    val sentences = mutableListOf<XhtmlSentenceElement>()
    val open = ArrayDeque<OpenElement>()
    var nextBlock = BODY_BLOCK + 1
    var inBody = false
    var index = 0

    fun block(): Int = open.lastOrNull { element -> element.blockId != null }?.blockId ?: BODY_BLOCK

    fun addText(raw: String) {
        if (raw.isEmpty()) return
        val text = decodeEntities(raw)
        // Every open sentence element collects it, because textContent is every descendant.
        open.forEach { element -> if (element.sentence != null) element.sentence.append(text) }
        if (open.none { element -> element.tag in NON_TEXT_TAGS }) {
            runs += XhtmlTextRun(text, block())
        }
    }

    while (index < xhtml.length) {
        val next = xhtml.indexOf('<', index)
        if (next < 0) {
            if (inBody) addText(xhtml.substring(index))
            break
        }
        if (next > index && inBody) addText(xhtml.substring(index, next))

        // Comments, CDATA, doctypes and processing instructions carry no text.
        if (xhtml.startsWith("<!--", next)) {
            val close = xhtml.indexOf("-->", next + 4)
            index = if (close < 0) xhtml.length else close + 3
            continue
        }
        if (xhtml.startsWith("<![CDATA[", next)) {
            val close = xhtml.indexOf("]]>", next + 9)
            // CDATA *is* text, and the WebView treats it as such.
            val end = if (close < 0) xhtml.length else close
            if (inBody) {
                val raw = xhtml.substring(next + 9, end)
                if (raw.isNotEmpty()) {
                    open.forEach { element -> if (element.sentence != null) element.sentence.append(raw) }
                    if (open.none { element -> element.tag in NON_TEXT_TAGS }) {
                        runs += XhtmlTextRun(raw, block())
                    }
                }
            }
            index = if (close < 0) xhtml.length else close + 3
            continue
        }
        if (xhtml.startsWith("<!", next) || xhtml.startsWith("<?", next)) {
            val close = xhtml.indexOf('>', next)
            index = if (close < 0) xhtml.length else close + 1
            continue
        }

        val close = xhtml.indexOf('>', next)
        if (close < 0) break
        val tag = xhtml.substring(next + 1, close)
        index = close + 1

        if (tag.startsWith("/")) {
            val name = tag.drop(1).trim().lowercase()
            if (name == "body") {
                inBody = false
                continue
            }
            // Close back to the matching element; an unmatched end tag is ignored, which is
            // what an HTML parser does with one.
            val at = open.indexOfLast { element -> element.tag == name }
            if (at >= 0) {
                while (open.size > at) {
                    val closed = open.removeLast()
                    closed.sentence?.let { text ->
                        sentences += XhtmlSentenceElement(
                            id = closed.id,
                            text = text.toString(),
                            hasNestedSentence = closed.hasNestedSentence,
                        )
                    }
                }
            }
            continue
        }

        val name = tag.takeWhile { character -> !character.isWhitespace() && character != '/' }.lowercase()
        if (name.isEmpty()) continue
        if (name == "body") {
            inBody = true
            continue
        }
        if (!inBody) continue

        val selfClosing = tag.trimEnd().endsWith("/")
        val attributes = parseAttributes(tag.removePrefix(name))
        val id = attributes["id"]
        val classes = attributes["class"]?.split(' ', '\t', '\n')?.filter { it.isNotEmpty() }.orEmpty()
        // `.parrot-sentence, [id*=".xhtml-sentence"]`, exactly as the script selects.
        val isSentence = "parrot-sentence" in classes || id?.contains(".xhtml-sentence") == true

        if (selfClosing || name in VOID_TAGS) {
            if (isSentence) {
                // A sentence element with no content has no text, and collect() skips it.
                sentences += XhtmlSentenceElement(id = id, text = "", hasNestedSentence = false)
            }
            continue
        }
        if (isSentence) open.forEach { element -> element.hasNestedSentence = true }
        open.addLast(
            OpenElement(
                tag = name,
                id = id,
                blockId = if (name in BLOCK_TAGS) nextBlock++ else null,
                sentence = if (isSentence) StringBuilder() else null,
            ),
        )
    }

    // An unclosed sentence element at the end of the document still has its text.
    while (open.isNotEmpty()) {
        val closed = open.removeLast()
        closed.sentence?.let { text ->
            sentences += XhtmlSentenceElement(closed.id, text.toString(), closed.hasNestedSentence)
        }
    }
    // Sentence elements are recorded as they close, so siblings — which is every case that
    // reaches collect(), since a sentence inside a sentence is skipped — come out in the
    // document order `querySelectorAll` returns them in.
    return XhtmlChapterDom(runs = runs, sentenceElements = sentences)
}

private class OpenElement(
    val tag: String,
    val id: String?,
    val blockId: Int?,
    val sentence: StringBuilder?,
) {
    var hasNestedSentence: Boolean = false
}

private fun parseAttributes(rest: String): Map<String, String> {
    val attributes = mutableMapOf<String, String>()
    var index = 0
    while (index < rest.length) {
        while (index < rest.length && (rest[index].isWhitespace() || rest[index] == '/')) index++
        val nameStart = index
        while (index < rest.length && !rest[index].isWhitespace() && rest[index] != '=' && rest[index] != '/') index++
        if (index == nameStart) break
        val name = rest.substring(nameStart, index).lowercase()
        while (index < rest.length && rest[index].isWhitespace()) index++
        if (index >= rest.length || rest[index] != '=') {
            attributes.getOrPut(name) { "" }
            continue
        }
        index++
        while (index < rest.length && rest[index].isWhitespace()) index++
        if (index >= rest.length) break
        val quote = rest[index]
        val value: String
        if (quote == '"' || quote == '\'') {
            index++
            val end = rest.indexOf(quote, index).takeIf { it >= 0 } ?: rest.length
            value = rest.substring(index, end)
            index = (end + 1).coerceAtMost(rest.length)
        } else {
            val start = index
            while (index < rest.length && !rest[index].isWhitespace() && rest[index] != '/') index++
            value = rest.substring(start, index)
        }
        attributes.getOrPut(name) { decodeEntities(value) }
    }
    return attributes
}
