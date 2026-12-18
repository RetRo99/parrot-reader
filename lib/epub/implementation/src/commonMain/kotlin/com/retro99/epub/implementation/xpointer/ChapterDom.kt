package com.retro99.epub.implementation.xpointer

import com.retro99.epub.api.KoStep
import com.retro99.epub.api.KoText
import com.retro99.epub.api.KoXPointer
import com.retro99.epub.api.TextQuote
import com.retro99.epub.api.XPointerRung
import com.retro99.epub.implementation.resolvePath
import com.retro99.epub.implementation.text.MarkupToken
import com.retro99.epub.implementation.text.RawMarkup
import com.retro99.epub.implementation.text.scanMarkupRaw

/*
 * A chapter as CREngine (KOReader) holds it, built from the XHTML source: which text nodes exist, what text each holds
 * (whitespace collapsed), and where each element starts in the running count of Unicode code points. Rules read from
 * crengine's lvtinydom.cpp / lvxml.cpp, see docs/manual-qa-evidence/2026-11-12/kosync-r3-xpointer/NOTES.md.
 */

/** A text node. [text] is what KOReader counts; [plain] the markup text it came from ([toPlain] maps UTF-16 indexes of one to the other). */
internal class KText(
    val parent: KElement,
    val text: String,
    val toPlain: IntArray,
    /** The block element whose textContent the quote is taken from, and where this run's plain text starts in it. */
    val scope: KElement,
    val scopeOffset: Int,
) {
    /** First code point of this node in the chapter's text, and its length in code points. */
    var start = 0
    val length = cpLength(text)
}

internal class KElement(val name: String, val raw: RawElement, val parent: KElement?) {
    var children: MutableList<Any> = mutableListOf() // KElement or KText
    var startChar = 0

    /** The element's textContent: all text below it, entities decoded, blanks as written. */
    val plainText: String by lazy { raw.plain() }

    fun elements(): List<KElement> = children.filterIsInstance<KElement>()
    fun texts(): List<KText> = children.filterIsInstance<KText>()
}

internal class Located(
    val char: Int,
    val rung: XPointerRung,
    private val dom: ChapterDom,
    private val node: KText? = null,
    private val offset: Int = 0,
) {
    /** The next [codePoints] code points of the text node the pointer is in (of the node at [char] for an element pointer); null at its end. */
    fun textAhead(codePoints: Int): String? {
        val inNode = node ?: dom.nodeAt(char)
        val at = if (node != null) offset else char - (inNode?.start ?: 0)
        if (inNode == null || at >= inNode.length) return null
        val from = utf16Index(inNode.text, at)
        return inNode.text.substring(from, utf16Index(inNode.text, minOf(inNode.length, at + codePoints)))
    }
}

internal class ChapterDom(val body: KElement, val texts: List<KText>, val total: Int) {

    /** The text node holding code point [char]; null at or past the end. */
    fun nodeAt(char: Int): KText? {
        if (char < 0 || char >= total) return null
        var low = 0
        var high = texts.size - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (texts[middle].start <= char) low = middle else high = middle - 1
        }
        return texts[low]
    }

    /** Follows [pointer] as far as it goes; see [XPointerRung]. */
    fun locate(pointer: KoXPointer): Located {
        var current = body
        pointer.elements.forEach { step ->
            val next = current.elements().filter { it.name == step.name }.getOrNull((step.index ?: 1) - 1)
                ?: return Located(current.startChar, if (current === body) XPointerRung.ChapterStart else XPointerRung.ElementStart, this)
            current = next
        }
        val textStep = pointer.text ?: return Located(current.startChar, XPointerRung.Full, this)
        val node = current.texts().getOrNull((textStep.index ?: 1) - 1)
            ?: return Located(current.startChar, if (current === body) XPointerRung.ChapterStart else XPointerRung.ElementStart, this)
        val offset = pointer.offset ?: 0
        return if (offset in 0..node.length) {
            Located(node.start + offset, XPointerRung.Full, this, node, offset)
        } else {
            Located(node.start, XPointerRung.OffsetDropped, this, node, 0)
        }
    }

    /** The text at code point [char] in Readium's quote shape, taken from the raw text of the enclosing block; null at the end of the chapter. */
    fun quoteAt(char: Int): TextQuote? {
        val node = nodeAt(char) ?: return null
        val inNode = char - node.start
        val collapsed = utf16Index(node.text, inNode)
        val rawIndex = node.toPlain[collapsed]
        val scopeText = node.scope.plainText
        val at = (node.scopeOffset + rawIndex).coerceAtMost(scopeText.length)
        var end = at
        var taken = 0
        while (end < scopeText.length && taken < QUOTE_HIGHLIGHT) {
            end += if (isHigh(scopeText, end)) 2 else 1
            taken++
        }
        if (end == at) return null
        var beforeStart = maxOf(0, at - QUOTE_CONTEXT)
        if (beforeStart in 1 until scopeText.length && isLow(scopeText, beforeStart)) beforeStart++
        var afterEnd = minOf(scopeText.length, end + QUOTE_CONTEXT)
        if (afterEnd in 1 until scopeText.length && isLow(scopeText, afterEnd)) afterEnd--
        return TextQuote(scopeText.substring(beforeStart, at), scopeText.substring(at, end), scopeText.substring(end, afterEnd))
    }

    /** The pointer for code point [char] (clamped into the text); the chapter start pointer when there is no text. [fragment] null writes none. */
    fun pointerAt(char: Int, fragment: Int?): KoXPointer {
        if (texts.isEmpty()) return KoXPointer(fragment)
        val node = nodeAt(char) ?: texts.last()
        val offset = if (char >= total) node.length else char - node.start
        val steps = ArrayDeque<KoStep>()
        var element: KElement = node.parent
        while (element !== body) {
            val parent = element.parent ?: break
            val same = parent.elements().filter { it.name == element.name }
            steps.addFirst(KoStep(element.name, if (same.size == 1) null else same.indexOf(element) + 1))
            element = parent
        }
        val siblings = node.parent.texts()
        return KoXPointer(fragment, steps.toList(), KoText(if (siblings.size == 1) null else siblings.indexOf(node) + 1), offset)
    }

    private val stripped: Pair<IntArray, IntArray> by lazy {
        val codePoints = IntArray(total)
        val origin = IntArray(total)
        var count = 0
        texts.forEach { node ->
            var index = 0
            var char = node.start
            while (index < node.text.length) {
                val cp = codePointAt(node.text, index)
                index += if (cp > 0xFFFF) 2 else 1
                if (!isBlank(cp)) {
                    codePoints[count] = cp
                    origin[count] = char
                    count++
                }
                char++
            }
        }
        codePoints.copyOf(count) to origin.copyOf(count)
    }

    /** The chapter's code points by position, and whether a block of text begins at a position (a block break lies just before it). */
    private val flow: Pair<IntArray, BooleanArray> by lazy {
        val cps = IntArray(total)
        val blockStart = BooleanArray(total + 1)
        var previous: KText? = null
        texts.forEach { node ->
            if (previous != null && previous!!.scope !== node.scope) blockStart[node.start] = true
            previous = node
            var index = 0
            var char = node.start
            while (index < node.text.length) {
                val cp = codePointAt(node.text, index)
                index += if (cp > 0xFFFF) 2 else 1
                cps[char++] = cp
            }
        }
        cps to blockStart
    }

    /**
     * Whether [needle] (blank runs as one blank, no blank at either end) is the text from code point [from]: blanks must match, but
     * crengine keeps no blank between two blocks, so a blank of the needle may stand for a block break, and a blank of the text
     * at a block break may be left out of the needle.
     */
    private fun matchesAt(needle: IntArray, from: Int): Boolean {
        val (cps, blockStart) = flow
        var k = from
        var j = 0
        while (j < needle.size) {
            if (k >= total) return false
            if (isBlank(needle[j])) {
                if (isBlank(cps[k])) {
                    while (k < total && isBlank(cps[k])) k++
                } else if (!blockStart[k]) {
                    return false
                }
                j++
            } else if (isBlank(cps[k])) {
                if (!blockStart[k] && !blockStart[k + 1]) return false
                k++
            } else {
                if (cps[k] != needle[j]) return false
                j++
                k++
            }
        }
        return true
    }

    /** The index in [stripped] of the character at chapter position [char] (a non-blank one). */
    private fun strippedIndexOf(char: Int): Int {
        val origin = stripped.second
        var low = 0
        var high = origin.size - 1
        while (low < high) {
            val middle = (low + high) ushr 1
            if (origin[middle] < char) low = middle + 1 else high = middle
        }
        return low
    }

    /**
     * Where [quote] is in the chapter. Its blanks count first (see [matchesAt]); when the text has it only with blanks differing (a
     * `<br/>` that Readium's text shows as a line break, say) it is found ignoring every blank, which also takes a quote that
     * runs over a block break. The text before it tells repeats apart, then the closest to [hint] (a share of the chapter).
     * Null when its text is not here.
     */
    fun charOfQuote(quote: TextQuote, hint: Double?): Int? {
        val needle = codePoints(quote.highlight).filter { !isBlank(it) }
        if (needle.isEmpty()) return null
        val before = codePoints(quote.before).filter { !isBlank(it) }.takeLast(QUOTE_CONTEXT)
        val (text, origin) = stripped
        var best = -1
        var bestScore = -1
        var bestDistance = Double.MAX_VALUE
        val target = hint?.let { it * total }
        fun consider(i: Int) {
            var score = 0
            while (score < before.size && i - 1 - score >= 0 && text[i - 1 - score] == before[before.size - 1 - score]) score++
            val distance = if (target == null) 0.0 else kotlin.math.abs(origin[i] - target)
            if (score > bestScore || (score == bestScore && distance < bestDistance)) {
                best = i
                bestScore = score
                bestDistance = distance
            }
        }
        val spaced = ArrayList<Int>()
        codePoints(quote.highlight).dropWhile { isBlank(it) }.dropLastWhile { isBlank(it) }.forEach { cp ->
            if (!isBlank(cp)) spaced += cp else if (spaced.last() != ' '.code) spaced += ' '.code
        }
        val exact = spaced.toIntArray()
        val cps = flow.first
        for (char in 0 until total) if (cps[char] == exact[0] && matchesAt(exact, char)) consider(strippedIndexOf(char))
        if (best < 0) {
            var i = 0
            while (i + needle.size <= text.size) {
                var matches = true
                for (k in needle.indices) if (text[i + k] != needle[k]) { matches = false; break }
                if (matches) consider(i)
                i++
            }
        }
        if (best < 0) return null
        var char = origin[best]
        // A highlight that begins with blanks begins on the collapsed space(s) just before its first word (at most as many as it leads with).
        var leading = codePoints(quote.highlight).takeWhile { isBlank(it) }.size
        while (leading > 0 && char > 0 && nodeAt(char - 1)?.let { it.text[utf16Index(it.text, char - 1 - it.start)] == ' ' } == true) {
            char--
            leading--
        }
        return char
    }

    private fun codePoints(text: String): List<Int> {
        val out = ArrayList<Int>(text.length)
        var index = 0
        while (index < text.length) {
            val cp = codePointAt(text, index)
            out += cp
            index += if (cp > 0xFFFF) 2 else 1
        }
        return out
    }

    companion object {
        const val QUOTE_HIGHLIGHT = 16
        const val QUOTE_CONTEXT = 32
    }
}

/** An element of the chapter as written: children are [RawElement] or [RawText], in order. */
internal class RawElement(val name: String, val parent: RawElement?, val attributes: Map<String, String> = emptyMap()) {
    val children = mutableListOf<Any>()

    fun plain(): String = children.joinToString("") { if (it is RawElement) it.plain() else (it as RawText).runs.joinToString("") { run -> run.plain } }
}

/** One run of text as written; each run is one `OnText` call of crengine's parser. */
internal class RawText(val raw: String, val cdata: Boolean) {
    /** The run split the way crengine splits a long one, each part processed on its own. */
    var runs: List<CrRun> = emptyList()
}

private val voidElements = setOf("br", "img", "hr", "meta", "link", "input", "col", "area", "base", "param", "source", "track", "wbr", "embed")

private fun rawTree(xhtml: String): RawElement {
    val root = RawElement("", null)
    val open = mutableListOf(root)
    scanMarkupRaw(xhtml) { token ->
        when (token) {
            is RawMarkup.Text -> if (token.raw.isNotEmpty()) open.last().children += RawText(token.raw, token.cdata)
            is RawMarkup.Tag -> when (val tag = token.token) {
                is MarkupToken.StartTag -> {
                    val element = RawElement(tag.name, open.last(), tag.attributes)
                    open.last().children += element
                    if (!tag.selfClosing && tag.name !in voidElements) open += element
                }
                is MarkupToken.EndTag -> {
                    val at = open.indexOfLast { it.name == tag.name }
                    if (at > 0) while (open.size > at) open.removeAt(open.lastIndex)
                }
                is MarkupToken.Text -> Unit
            }
        }
    }
    return root
}

private fun RawElement.firstBody(): RawElement? {
    children.forEach { child ->
        if (child is RawElement) {
            if (child.name == "body") return child
            child.firstBody()?.let { return it }
        }
    }
    return null
}

/**
 * The style sheets the chapter names, as [DisplayRules]: `<link rel="stylesheet">` (read through [readSheet] from the path its href
 * names, relative to [chapterHref]) and `<style>`, in document order (QA-BUG-0132).
 */
internal suspend fun chapterDisplayRules(xhtml: String, chapterHref: String, readSheet: suspend (String) -> String?): DisplayRules {
    val sheets = mutableListOf<suspend () -> String?>()
    fun walk(element: RawElement) {
        element.children.forEach { child ->
            if (child !is RawElement) return@forEach
            val type = child.attributes["type"]?.lowercase()
            if (child.name == "link" && child.attributes["rel"]?.lowercase()?.split(' ')?.contains("stylesheet") == true && (type == null || type == "text/css")) {
                child.attributes["href"]?.takeIf { it.isNotBlank() }?.let { href -> sheets += { readSheet(resolvePath(chapterHref, href)) } }
            } else if (child.name == "style" && (type == null || type == "text/css")) {
                val css = child.children.filterIsInstance<RawText>().joinToString("") { it.raw }
                sheets += { css }
            }
            walk(child)
        }
    }
    walk(rawTree(xhtml))
    return DisplayRules.of(sheets.mapNotNull { it() })
}

/** The chapter's DOM as KOReader would build it from [xhtml]; [rules] is what the book's CSS says about display. */
internal fun buildChapterDom(xhtml: String, rules: DisplayRules = DisplayRules.None): ChapterDom {
    val root = rawTree(xhtml)
    val bodySource = root.firstBody() ?: root
    val body = DomBuilder(rules).element(bodySource, null, pre = false, scope = null, scopeRawStart = 0, insideSvg = false)
    val texts = mutableListOf<KText>()
    var cursor = 0
    fun layout(element: KElement) {
        element.startChar = cursor
        element.children.forEach { child ->
            if (child is KText) {
                child.start = cursor
                cursor += child.length
                texts += child
            } else {
                layout(child as KElement)
            }
        }
    }
    layout(body)
    return ChapterDom(body, texts, cursor)
}

/** crengine's `TEXT_SPLIT_SIZE`: a run of this many characters (code points) is cut after its last blank into several text nodes. */
private const val TEXT_SPLIT_SIZE = 8192

/** `LVXMLParser::ReadText`: while 8192 or more characters of the run are left, emit up to the last space (or line end) in the first 8192. */
internal fun splitLongRun(raw: String): List<String> {
    if (raw.length < TEXT_SPLIT_SIZE) return listOf(raw)
    val codePoints = ArrayList<Int>(raw.length)
    var index = 0
    while (index < raw.length) {
        val high = raw[index].code in 0xD800..0xDBFF && index + 1 < raw.length && raw[index + 1].code in 0xDC00..0xDFFF
        codePoints += if (high) 0x10000 + ((raw[index].code - 0xD800) shl 10) + (raw[index + 1].code - 0xDC00) else raw[index].code
        index += if (high) 2 else 1
    }
    if (codePoints.size < TEXT_SPLIT_SIZE) return listOf(raw)
    val parts = mutableListOf<String>()
    fun text(from: Int, to: Int) = StringBuilder().also { out ->
        for (i in from until to) out.append(codePointToString(codePoints[i]).ifEmpty { codePoints[i].toChar().toString() })
    }.toString()
    var start = 0
    while (codePoints.size - start >= TEXT_SPLIT_SIZE) {
        val end = start + TEXT_SPLIT_SIZE
        var length = TEXT_SPLIT_SIZE
        var at = end - 1
        while (at >= start) {
            val char = codePoints[at]
            if (char == ' '.code) { length = at - start + 1; break }
            if (char == '\r'.code || char == '\n'.code) {
                val next = if (at < end - 1) codePoints[at + 1] else 0
                if ((char == '\r'.code && next != '\n'.code) || (char == '\n'.code && next != '\r'.code)) { length = at - start + 1; break }
            }
            at--
        }
        parts += text(start, start + length)
        start += length
    }
    if (start < codePoints.size) parts += text(start, codePoints.size)
    return parts
}

private val svgTextElements = setOf("style", "text", "tspan", "textpath", "title", "desc", "metadata")

private class DomBuilder(private val rules: DisplayRules) {
    /** The book's CSS first, else crengine's default for the element name. */
    private fun isBlock(element: RawElement): Boolean = rules.blockOf(element) ?: (element.name in crBlockElements)

    /** Characters of plain text consumed so far in document order, so a run knows where it lies in its block's textContent. */
    private var plainCount = 0

    fun element(source: RawElement, parent: KElement?, pre: Boolean, scope: KElement?, scopeRawStart: Int, insideSvg: Boolean): KElement {
        val element = KElement(source.name, source, parent)
        val isBlock = parent == null || isBlock(source)
        val myScope = if (isBlock) element else scope!!
        val myScopeStart = if (isBlock) plainCount else scopeRawStart
        val inSvg = insideSvg || source.name == "svg"
        val allowsText = if (inSvg) source.name in svgTextElements else source.name !in crNoTextElements
        val inPre = pre || source.name in crPreElements || (inSvg && allowsText)
        var stripLeadingNewline = source.name == "pre" || source.name == "textarea"

        source.children.forEach { child ->
            if (child is RawText) {
                child.runs = splitLongRun(child.raw).map { part -> crText(part, inPre, child.cdata) }
                child.runs.forEach { run ->
                    val base = plainCount
                    plainCount += run.plain.length
                    if (!allowsText) return@forEach
                    var text = run.text
                    var map = run.toPlain
                    // crengine ignores the first child of a block when it is only blank (ldomElementWriter::onText).
                    if (isBlock && element.children.isEmpty() && isEmptySpace(text) && !inPre) return@forEach
                    if (stripLeadingNewline) {
                        if (text.startsWith("\n") && element.children.isEmpty()) {
                            text = text.substring(1)
                            map = map.copyOfRange(1, map.size)
                        }
                        stripLeadingNewline = false
                    }
                    element.children += KText(element, text, map, myScope, base - myScopeStart)
                }
            } else {
                element.children += element(child as RawElement, element, inPre, myScope, myScopeStart, inSvg)
            }
        }
        if (!inPre) tidy(element, isBlock)
        return element
    }

    /** crengine's autoBoxing and empty-text removal (ldomNode::autoboxChildren, cleanIfOnlyEmptyTextInline). */
    private fun tidy(element: KElement, isBlock: Boolean) {
        val kids = element.children
        if (kids.any { it is KElement && isBlock(it.raw) }) {
            val out = mutableListOf<Any>()
            var run = mutableListOf<Any>()
            fun endRun() {
                while (run.isNotEmpty() && run.first().isBlankText()) run.removeAt(0)
                while (run.isNotEmpty() && run.last().isBlankText()) run.removeAt(run.lastIndex)
                out.addAll(run)
                run = mutableListOf()
            }
            kids.forEach { kid ->
                if (kid is KElement && isBlock(kid.raw)) {
                    endRun()
                    out.add(kid)
                } else {
                    run += kid
                }
            }
            endRun()
            element.children = out
        } else if (isBlock && kids.isNotEmpty() && kids.all { it.isBlankText() }) {
            kids.clear()
        }
    }

    private fun Any.isBlankText() = this is KText && isEmptySpace(text)
}

private fun isEmptySpace(text: String) = text.all { it == ' ' || it == '\t' || it == '\n' || it == '\r' }

/** The blanks a quote may differ in (`\\s` of TextAnchor's word split); a no-break space is text. */
private fun isBlank(codePoint: Int) = codePoint == 32 || codePoint in 9..13

internal fun cpLength(text: String): Int {
    var count = 0
    var index = 0
    while (index < text.length) {
        index += if (isHigh(text, index)) 2 else 1
        count++
    }
    return count
}

/** The UTF-16 index of code point number [codePoint] in [text]. */
internal fun utf16Index(text: String, codePoint: Int): Int {
    var index = 0
    var count = 0
    while (count < codePoint && index < text.length) {
        index += if (isHigh(text, index)) 2 else 1
        count++
    }
    return index
}

private fun isHigh(text: String, index: Int) =
    text[index].code in 0xD800..0xDBFF && index + 1 < text.length && text[index + 1].code in 0xDC00..0xDFFF

private fun isLow(text: String, index: Int) =
    text[index].code in 0xDC00..0xDFFF && index > 0 && text[index - 1].code in 0xD800..0xDBFF

private fun codePointAt(text: String, index: Int): Int =
    if (isHigh(text, index)) 0x10000 + ((text[index].code - 0xD800) shl 10) + (text[index + 1].code - 0xDC00) else text[index].code
