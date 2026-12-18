package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsSentenceChunker

/**
 * A chapter's sentence texts from its XHTML, with no reader on screen.
 *
 * The three steps the reader takes, in the same order and with the same answers:
 *
 * 1. The text nodes under `<body>`, grouped by their nearest block ancestor — and, where
 *    the chapter already carries sentence elements, those elements instead, exactly as
 *    `hasSentenceElements()` decides.
 * 2. Each group's own characters split by the reader's splitter ([splitSentences]), each
 *    span's text whitespace-collapsed and trimmed, empty ones dropped. The collapsing uses
 *    **JavaScript's** whitespace class, because the reader does it in JavaScript: a
 *    non-breaking space is whitespace there and is not whitespace to Java's `\s`, and one
 *    character of difference makes every prepared sentence of the chapter unfindable.
 * 3. [TtsSentenceChunker.chunk], which both paths run in Kotlin on the same string.
 *
 * Why this is worth the care: [com.retro99.reader.ui.tts.TtsPreparedStore] keys a sentence
 * by voice, model version, rate, pitch and its **text**. A chapter prepared from text that
 * differs from the reader's by one character is never found when the reader plays it, and
 * every sentence is generated again, in silence.
 */
internal fun headlessChapterSentenceTexts(xhtml: String): List<String> {
    val dom = scanXhtml(xhtml)
    val sentenceTexts = if (dom.sentenceElements.isNotEmpty()) {
        preTaggedSentenceTexts(dom)
    } else {
        builtSentenceTexts(dom)
    }
    return sentenceTexts.flatMap { text -> TtsSentenceChunker.chunk(text) }
}

/**
 * The version of the extractor this run ships. A queued job records it, so a job written by
 * an older one is re-extracted rather than resumed against changed splitting rules.
 * 2: the chunker stopped re-splitting after "e.g.", "i.e.", "a.m.", "p.m." (one sentence rule).
 */
internal const val HEADLESS_EXTRACTION_VERSION = 2

/**
 * As [headlessChapterSentenceTexts], with the id each piece has on the reader's page: the
 * chapter's own sentence element's id, or `parrot-sentence-N` for the N-th span the reader
 * builds. The pieces of a long sentence share its id, as they do on the page (RA-31).
 */
internal fun headlessChapterSentences(xhtml: String): List<TtsSentence> {
    val dom = scanXhtml(xhtml)
    val sentences = if (dom.sentenceElements.isNotEmpty()) {
        preTaggedSentences(dom)
    } else {
        builtSentences(dom)
    }
    return sentences
        .flatMap { (id, text) -> TtsSentenceChunker.chunk(text).map { piece -> id to piece } }
        .mapIndexed { index, (id, text) -> TtsSentence(index = index, elementId = id, text = text) }
}

/** `collect()` over elements the chapter already had: skip the unnamed, the nested, the empty. */
private fun preTaggedSentenceTexts(dom: XhtmlChapterDom): List<String> =
    preTaggedSentences(dom).map { (_, text) -> text }

private fun preTaggedSentences(dom: XhtmlChapterDom): List<Pair<String, String>> =
    dom.sentenceElements
        .filter { element -> !element.id.isNullOrEmpty() && !element.hasNestedSentence }
        .map { element -> element.id.orEmpty() to collapseJsWhitespace(element.text) }
        .filter { (_, text) -> text.isNotEmpty() }

/**
 * `buildSentenceSpans()` then `collect()`: the whole chapter, block by block.
 *
 * The two halves work on different text, and that is the subtle part. The **offsets** come
 * from the group's kept nodes only — the reader's walker rejects a whitespace-only text
 * node before grouping, so a lone space between two inline elements is not in the string
 * the splitter sees. The **sentence text** comes from a DOM Range over those offsets, and
 * `range.extractContents()` takes everything lying between its two boundaries, rejected
 * whitespace nodes included. So the span of `<p>a <em>b</em> <em>c</em></p>` is found in
 * `"a bc"` and then reads `"a b c"`.
 */
private fun builtSentenceTexts(dom: XhtmlChapterDom): List<String> = builtSentences(dom).map { (_, text) -> text }

/** As [builtSentenceTexts], with the page's ids: the page numbers every non-blank span, wrapped or not. */
private fun builtSentences(dom: XhtmlChapterDom): List<Pair<String, String>> = buildList {
    var counter = 0
    val runs = dom.runs
    val kept = runs.indices.filter { index -> runs[index].text.isNotBlank() }
    var at = 0
    while (at < kept.size) {
        val block = runs[kept[at]].block
        val group = mutableListOf<Int>()
        while (at < kept.size && runs[kept[at]].block == block) {
            group += kept[at]
            at++
        }
        val offsets = group.joinToString(separator = "") { index -> runs[index].text }
        splitSentences(offsets).forEach { span ->
            if (offsets.substring(span.start, span.end).isBlank()) return@forEach
            val id = "parrot-sentence-${counter++}"
            val start = locateBoundary(runs, group, span.start, isEnd = false)
            val end = locateBoundary(runs, group, span.end, isEnd = true)
            if (start == null || end == null) return@forEach
            val sentence = collapseJsWhitespace(extractRange(runs, start, end))
            if (sentence.isNotEmpty()) add(id to sentence)
        }
    }
}

/** A Range boundary: which text node, and how far into it. */
private data class RunOffset(val run: Int, val offset: Int)

/**
 * The reader's `locateBoundary`, including its two edges: a start boundary that falls
 * exactly on a node's end moves to the next node, and a target past the group's last node
 * is clamped into it.
 */
private fun locateBoundary(
    runs: List<XhtmlTextRun>,
    group: List<Int>,
    target: Int,
    isEnd: Boolean,
): RunOffset? {
    var consumed = 0
    group.forEachIndexed { position, index ->
        val length = runs[index].text.length
        val nodeEnd = consumed + length
        if (target < nodeEnd || (isEnd && target == nodeEnd) || position == group.lastIndex) {
            return RunOffset(index, (target - consumed).coerceIn(0, length))
        }
        consumed = nodeEnd
    }
    return null
}

/**
 * What `range.extractContents()` yields as text: every character between the two
 * boundaries, in document order, whether or not the walker kept the node it came from.
 */
private fun extractRange(runs: List<XhtmlTextRun>, start: RunOffset, end: RunOffset): String {
    if (start.run == end.run) {
        val text = runs[start.run].text
        if (end.offset <= start.offset) return ""
        return text.substring(start.offset, end.offset)
    }
    val out = StringBuilder()
    out.append(runs[start.run].text.substring(start.offset))
    for (index in (start.run + 1) until end.run) out.append(runs[index].text)
    out.append(runs[end.run].text.take(end.offset))
    return out.toString()
}

/**
 * `text.replace(/\s+/g, ' ').trim()` as JavaScript does it. Its whitespace class is wider
 * than Java's: the non-breaking space and the typographic spaces are in it.
 */
internal fun collapseJsWhitespace(text: String): String {
    val collapsed = StringBuilder(text.length)
    var inWhitespace = false
    text.forEach { character ->
        if (character.isJsSpace()) {
            inWhitespace = true
        } else {
            if (inWhitespace && collapsed.isNotEmpty()) collapsed.append(' ')
            inWhitespace = false
            collapsed.append(character)
        }
    }
    return collapsed.toString()
}

/**
 * ECMAScript's `\s`: the Unicode space separators plus the ASCII control whitespace, the
 * line and paragraph separators and the byte-order mark.
 */
private fun Char.isJsSpace(): Boolean = when (this) {
    '\u0009', '\u000A', '\u000B', '\u000C', '\u000D', '\u0020',
    '\u00A0', '\u1680', '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF',
    -> true
    // U+2000 to U+200A, the typographic spaces.
    else -> this in '\u2000'..'\u200A'
}

/**
 * The entity references an EPUB's XHTML really carries. The five XML ones are the only
 * predefined ones, but books lean on the HTML names the WebView accepts, so those are
 * decoded too; anything unrecognised is left exactly as written, which is what a browser
 * shows for it.
 */
internal fun decodeEntities(text: String): String {
    if ('&' !in text) return text
    val out = StringBuilder(text.length)
    var index = 0
    while (index < text.length) {
        val character = text[index]
        if (character != '&') {
            out.append(character)
            index++
            continue
        }
        val semicolon = text.indexOf(';', index + 1)
        if (semicolon < 0 || semicolon - index > MAX_ENTITY_LENGTH) {
            out.append(character)
            index++
            continue
        }
        val body = text.substring(index + 1, semicolon)
        val decoded = when {
            body.startsWith("#x") || body.startsWith("#X") ->
                body.drop(2).toIntOrNull(16)?.codePointOrNull()
            body.startsWith("#") -> body.drop(1).toIntOrNull()?.codePointOrNull()
            else -> NAMED_ENTITIES[body]
        }
        if (decoded == null) {
            out.append(character)
            index++
        } else {
            out.append(decoded)
            index = semicolon + 1
        }
    }
    return out.toString()
}

private const val MAX_ENTITY_LENGTH = 32

/**
 * The HTML names [decodeEntities] knows, written as numeric references where the document
 * does not declare them. EPUB XHTML is parsed as XML, where an undeclared `&nbsp;` stops the
 * whole page; `&#160;` is the same character and always well-formed. The reader is served
 * this, and the headless path reads the same bytes, so both still decode the same text.
 * A name neither HTML nor declared is left as written (see [headlessChapterTrust]).
 */
internal fun numericHtmlEntities(xhtml: String): String {
    if ('&' !in xhtml) return xhtml
    val declared = declaredEntities(xhtml)
    return HTML_ENTITY_REFERENCE.replace(xhtml) { match ->
        val name = match.groupValues[1]
        val value = NAMED_ENTITIES[name]
        if (value == null || name in XML_ENTITIES || name in declared) match.value
        else value.map { character -> "&#${character.code};" }.joinToString("")
    }
}

private val HTML_ENTITY_REFERENCE = Regex("""&([A-Za-z][A-Za-z0-9]*);""")

private fun Int.codePointOrNull(): String? {
    if (this <= 0 || this > 0x10FFFF) return null
    // A lone surrogate is not a character; a browser shows the reference instead.
    if (this in 0xD800..0xDFFF) return null
    return if (this <= 0xFFFF) toChar().toString() else buildString {
        val value = this@codePointOrNull - 0x10000
        append(('\uD800' + (value shr 10)))
        append(('\uDC00' + (value and 0x3FF)))
    }
}

private val NAMED_ENTITIES: Map<String, String> = mapOf(
    // The five XML entities, which are the only ones XHTML predefines.
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
    // The HTML names an EPUB's body text actually uses.
    "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
    "shy" to "­", "ndash" to "–", "mdash" to "—", "horbar" to "―",
    "lsquo" to "‘", "rsquo" to "’", "sbquo" to "‚", "ldquo" to "“", "rdquo" to "”",
    "bdquo" to "„", "lsaquo" to "‹", "rsaquo" to "›", "laquo" to "«", "raquo" to "»",
    "hellip" to "…", "prime" to "′", "Prime" to "″", "bull" to "•", "middot" to "·",
    "dagger" to "†", "Dagger" to "‡", "sect" to "§", "para" to "¶", "copy" to "©",
    "reg" to "®", "trade" to "™", "deg" to "°", "plusmn" to "±", "times" to "×",
    "divide" to "÷", "frac12" to "½", "frac14" to "¼", "frac34" to "¾",
    "pound" to "£", "euro" to "€", "yen" to "¥", "cent" to "¢", "curren" to "¤",
    "iexcl" to "¡", "iquest" to "¿", "aacute" to "á", "agrave" to "à", "acirc" to "â",
    "atilde" to "ã", "auml" to "ä", "aring" to "å", "aelig" to "æ", "ccedil" to "ç",
    "eacute" to "é", "egrave" to "è", "ecirc" to "ê", "euml" to "ë", "iacute" to "í",
    "igrave" to "ì", "icirc" to "î", "iuml" to "ï", "ntilde" to "ñ", "oacute" to "ó",
    "ograve" to "ò", "ocirc" to "ô", "otilde" to "õ", "ouml" to "ö", "oslash" to "ø",
    "oelig" to "œ", "uacute" to "ú", "ugrave" to "ù", "ucirc" to "û", "uuml" to "ü",
    "yacute" to "ý", "yuml" to "ÿ", "szlig" to "ß", "thorn" to "þ", "eth" to "ð",
    "Aacute" to "Á", "Agrave" to "À", "Acirc" to "Â", "Atilde" to "Ã", "Auml" to "Ä",
    "Aring" to "Å", "AElig" to "Æ", "Ccedil" to "Ç", "Eacute" to "É", "Egrave" to "È",
    "Ecirc" to "Ê", "Euml" to "Ë", "Iacute" to "Í", "Igrave" to "Ì", "Icirc" to "Î",
    "Iuml" to "Ï", "Ntilde" to "Ñ", "Oacute" to "Ó", "Ograve" to "Ò", "Ocirc" to "Ô",
    "Otilde" to "Õ", "Ouml" to "Ö", "Oslash" to "Ø", "OElig" to "Œ", "Uacute" to "Ú",
    "Ugrave" to "Ù", "Ucirc" to "Û", "Uuml" to "Ü", "Yacute" to "Ý", "Szlig" to "ẞ",
    "Thorn" to "Þ", "ETH" to "Ð",
)
