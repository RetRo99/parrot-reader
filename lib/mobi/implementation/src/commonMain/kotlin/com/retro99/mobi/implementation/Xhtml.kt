package com.retro99.mobi.implementation

import com.fleeksoft.ksoup.Ksoup
import com.retro99.mobi.api.MobiLimits
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Entities
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import com.fleeksoft.ksoup.parser.HtmlTreeBuilder
import com.fleeksoft.ksoup.parser.Parser
import com.fleeksoft.ksoup.select.NodeVisitor

private val HTML_TAGS = """a abbr address article aside b bdi bdo blockquote body br caption cite code col colgroup dd del
    details dfn div dl dt em figcaption figure footer h1 h2 h3 h4 h5 h6 head header hr html i img ins kbd li link main mark
    nav ol p pre q rp rt ruby s samp section small span strong style sub summary sup table tbody td tfoot th thead time
    title tr u ul var wbr svg""".split(Regex("\\s+")).toHashSet()

private val REMOVE = "script iframe object embed applet audio video source guide reference metadata meta base frameset frame noscript input select textarea button".split(' ').toHashSet()
private val GLOBAL_ATTRS = setOf("id", "class", "style", "lang", "dir", "title", "href", "src", "alt", "colspan", "rowspan", "start", "type", "span")
private val COLOURS = Regex("#?[0-9a-zA-Z]+")

private fun isAsciiLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

private const val MAX_ID_CHARS = 1024 // ids stand in every link to them; real ones are short

/**
 * An id as XML allows it. Links go through the same function, so both ends agree. ASCII only:
 * Unicode tables differ between platforms, and the output must not.
 */
internal fun fixId(id: String): String {
    val s = buildString {
        for (c in id.take(MAX_ID_CHARS)) if (isAsciiLetter(c) || c in '0'..'9' || c == '_' || c == '-' || c == '.') append(c) else append('_').append(c.code.toString(16))
    }
    return if (s.isEmpty() || !(isAsciiLetter(s[0]) || s[0] == '_')) "x$s" else s
}

internal fun parseSection(html: String, report: Report = Report()): Document = parseHtml(stripBadChars(html), report)

/**
 * Every parse of text from the file, sections, metadata and labels alike, in two steps. The count
 * before it refuses most of a hostile file while it is cheap. The listener then charges what the
 * parser really builds, as it builds it, which no reading of the markup can know: the parser
 * rebuilds up to twelve open formatting elements in every block that follows them.
 */
internal fun parseHtml(html: String, report: Report = Report()): Document {
    val budget = report.budget
    val scanned = markupCount(html, report)
    if (scanned > MobiLimits.MAX_SECTION_MARKUP) tooLarge("Over ${MobiLimits.MAX_SECTION_MARKUP} pieces of markup in one section: $scanned")
    report.scanned += scanned
    // Each section's DOM goes, its XHTML stays until the ZIP: this bounds what stays.
    if (report.scanned > MobiLimits.MAX_BOOK_MARKUP) tooLarge("Over ${MobiLimits.MAX_BOOK_MARKUP} pieces of markup in one book")
    val parser = Parser.htmlParser()
    val builder = parser.getTreeBuilder() as HtmlTreeBuilder
    var nodes = 0L
    var mostFormatting = 0
    builder.nodeListener(object : NodeVisitor {
        override fun head(node: Node, depth: Int) {
            val cost = 1L + node.attributesSize()
            nodes += cost
            report.markup += cost
            if (nodes > MobiLimits.MAX_SECTION_MARKUP) tooLarge("Over ${MobiLimits.MAX_SECTION_MARKUP} pieces of markup in one section")
            if (report.markup > MobiLimits.MAX_BOOK_MARKUP) tooLarge("Over ${MobiLimits.MAX_BOOK_MARKUP} pieces of markup in one book")
            // Foster parenting puts the node before the table: all the row of children is numbered again.
            val parent = node.parentNode()
            budget.work(if (parent != null && parent.lastChild() !== node) parent.childNodeSize().toLong() else 1L)
            mostFormatting = maxOf(mostFormatting, builder.formattingElements.size)
            if (mostFormatting > MobiLimits.MAX_OPEN_FORMATTING) tooLarge("Over ${MobiLimits.MAX_OPEN_FORMATTING} open formatting tags")
        }
    })
    val doc = Ksoup.parse(html, parser)
    report.mostFormatting = maxOf(report.mostFormatting, mostFormatting)
    // Most end tags build nothing, so the listener never saw them search the list of formatting tags.
    budget.work(mostFormatting * scanned)
    // Attributes of a repeated html or body tag join the first, each searching those it has.
    val attributes = doc.body().attributesSize().toLong() + (doc.firstElementChild()?.attributesSize() ?: 0)
    budget.work(attributes * attributes)
    return doc
}

/** The parser keeps a name in chunks of this many characters and lower-cases all of it after each. */
private const val NAME_CHUNK_CHARS = 32_768L

/**
 * What a piece of HTML will cost, read without building anything: one for every `<`, wherever it
 * stands, and one for every place an attribute could start, quoted values included. After a `<`
 * inside a quote the text up to the next tag counts too, as there this reading and the parser's may
 * differ. It can still run low on a file made to part the two (see the listener in [parseHtml]);
 * this is the cheap refusal, not the only one. Long names go to the work budget, by their square.
 */
internal fun markupCount(html: String, report: Report = Report()): Long {
    var n = 0L
    var rootTags = 0
    var unsure = false
    var i = 0
    fun separator(c: Char) = c <= ' ' || c == '/'
    fun bracket() {
        n++
        if (html.startsWith("html", i, ignoreCase = true) || html.startsWith("body", i, ignoreCase = true)) rootTags++
        var e = if (i < html.length && html[i] == '/') i + 1 else i
        val start = e
        while (e < html.length && !separator(html[e]) && html[e] != '>' && html[e] != '<') e++
        val name = (e - start).toLong()
        report.budget.work(name * name / NAME_CHUNK_CHARS)
    }
    while (i < html.length) {
        val c = html[i++]
        if (c != '<') { if (unsure && separator(c)) n++; continue }
        bracket()
        if (i == html.length) break
        val next = html[i]
        if (!isAsciiLetter(next) && next != '/' && next != '!' && next != '?') continue
        unsure = false
        var quote = ' '
        while (i < html.length) {
            val t = html[i++]
            if (quote != ' ') {
                if (t == quote) { quote = ' '; n++ } else if (t == '<') { bracket(); unsure = true } else if (separator(t)) n++
            } else if (t == '>') {
                break
            } else if (t == '<') {
                bracket()
            } else if (t == '=') {
                while (i < html.length && html[i] <= ' ') i++
                if (i < html.length && (html[i] == '"' || html[i] == '\'')) quote = html[i++]
            } else if (separator(t)) {
                n++
            }
        }
    }
    report.mostRootTags = maxOf(report.mostRootTags, rootTags)
    if (rootTags > MobiLimits.MAX_ROOT_TAGS) tooLarge("Over ${MobiLimits.MAX_ROOT_TAGS} html or body tags in one section")
    return n
}

// XML 1.0 forbids these; the HTML parser keeps them.
private fun stripBadChars(s: String): String {
    if (s.none { it < ' ' && it != '\n' && it != '\r' && it != '\t' || it == '￾' || it == '￿' }) return s
    return s.filterNot { it < ' ' && it != '\n' && it != '\r' && it != '\t' || it == '￾' || it == '￿' }
}

private fun addStyle(el: Element, css: String) {
    val old = el.attr("style").trim().trimEnd(';')
    el.attr("style", if (old.isEmpty()) css else "$old;$css")
}

private fun cssLength(v: String): String? {
    val t = v.trim()
    return when {
        t.matches(Regex("\\d+(\\.\\d+)?%")) -> t
        t.matches(Regex("\\d+(\\.\\d+)?")) -> t + "px"
        t.matches(Regex("\\d+(\\.\\d+)?(px|em|pt|ex)")) -> t
        else -> null
    }
}

private val FONT_SIZES = mapOf("1" to "x-small", "2" to "small", "3" to "medium", "4" to "large", "5" to "x-large", "6" to "xx-large", "7" to "xx-large")

private fun legacy(el: Element) {
    when (el.tagName()) {
        "center" -> { el.tagName("div"); addStyle(el, "text-align:center") }
        "font" -> {
            el.tagName("span")
            val size = el.attr("size").trim()
            val css = when {
                size.startsWith("+") -> "font-size:larger"
                size.startsWith("-") -> "font-size:smaller"
                else -> FONT_SIZES[size]?.let { "font-size:$it" }
            }
            if (css != null) addStyle(el, css)
            val colour = el.attr("color").trim()
            if (colour.matches(COLOURS)) addStyle(el, "color:$colour")
        }
        "big" -> { el.tagName("span"); addStyle(el, "font-size:larger") }
        "tt" -> el.tagName("code")
        "time" -> el.tagName("span") // datetime is dropped below; without it time may hold no child tags
        "strike" -> el.tagName("s")
        "acronym" -> el.tagName("abbr")
        "dir", "menu" -> el.tagName("ul")
    }
}

private fun attributes(el: Element, report: Report) {
    val tag = el.tagName()
    when (el.attr("align").trim().lowercase()) { "left", "right", "center", "justify" -> addStyle(el, "text-align:" + el.attr("align").trim().lowercase()) }
    if (el.hasAttr("valign")) addStyle(el, "vertical-align:" + el.attr("valign").trim().lowercase())
    if (el.attr("bgcolor").trim().matches(COLOURS)) addStyle(el, "background-color:" + el.attr("bgcolor").trim())
    if (tag == "img") {
        for (a in listOf("width", "height")) {
            val v = el.attr(a).trim()
            if (v.isNotEmpty() && !v.all { it.isDigit() }) { cssLength(v)?.let { addStyle(el, "$a:$it") }; el.removeAttr(a) }
        }
        if (!el.hasAttr("alt")) el.attr("alt", "")
    } else if (tag in setOf("td", "th", "table", "col", "div", "hr")) {
        for (a in listOf("width", "height")) cssLength(el.attr(a))?.let { addStyle(el, "$a:$it") }
    }
    val keep = if (tag == "img") GLOBAL_ATTRS + "width" + "height" else GLOBAL_ATTRS
    val name = el.attr("name")
    val aid = el.attr("aid")
    for (a in el.attributes().toList()) {
        val key = a.key
        if (key.lowercase() !in keep && !key.startsWith("data-")) el.removeAttr(key)
    }
    for (a in el.attributes().toList()) if (a.key.startsWith("data-") && !a.key.matches(Regex("data-[a-z0-9-]+"))) el.removeAttr(a.key)
    if (!el.hasAttr("id")) {
        if (name.isNotEmpty() && tag == "a") el.attr("id", name) else if (aid.isNotEmpty()) el.attr("id", "aid-$aid")
    }
}

private fun href(el: Element) {
    val h = el.attr("href").trim()
    if (h.isEmpty()) { el.removeAttr("href"); return }
    if (' ' in h) el.attr("href", h.replace(" ", "%20"))
    val keep = h.startsWith("http://") || h.startsWith("https://") || h.startsWith("mailto:") || h.matches(Regex("s\\d{4,}\\.xhtml.*")) ||
        (el.tagName() == "link" && h.startsWith("res/"))
    when {
        keep -> {}
        h.startsWith("#") -> el.attr("href", "#" + fixId(h.drop(1)))
        else -> el.removeAttr("href")
    }
}

private val DEFINITION_ITEMS = setOf("dt", "dd")

/**
 * The SVG of a book is shapes, text, gradients and pictures. Script, foreignObject (a whole HTML
 * page), animate and set (which can aim at an address), and the rest are dropped with what they hold:
 * the reader shows this in a WebView with a script bridge, and the file is not trusted.
 */
private val SVG_TAGS = setOf(
    "svg", "g", "defs", "symbol", "use", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon", "text", "tspan", "textpath",
    "lineargradient", "radialgradient", "stop", "clippath", "mask", "pattern", "marker", "image", "a", "title", "desc",
)

/** No handler attribute stays, and an address stays only if it points into the book (a picture may also hold its data). */
private fun svgAttributes(el: Element) {
    val image = el.tagName().lowercase() == "image"
    val root = el.tagName().lowercase() == "svg"
    for (a in el.attributes().toList()) {
        val key = a.key.lowercase()
        // The local name decides, whatever the prefix: x:href becomes xlink:href in an XHTML (namespace-aware) parse.
        val local = key.substringAfterLast(':')
        val v = a.value.trim()
        val ok = when {
            local.startsWith("on") -> false
            // A namespace may be declared only on the svg root (which keeps the plain SVG one), never to rename an address.
            key == "xmlns" || key.startsWith("xmlns:") -> root && (key == "xmlns" || key == "xmlns:xlink") && !v.contains("javascript", ignoreCase = true)
            // A style may only point inside the document (fill:url(#gradient)); no address, no expression().
            local == "style" -> !v.contains("expression", ignoreCase = true) &&
                Regex("url\\(\\s*['\"]?\\s*([^)'\"\\s]*)", RegexOption.IGNORE_CASE).findAll(v).all { it.groupValues[1].startsWith("#") }
            local != "href" -> true
            v.startsWith("#") || v.startsWith("res/") || v.matches(Regex("s\\d{4,}\\.xhtml.*")) -> true
            // A picture may hold its data, but not an SVG of its own (that would be a second, unchecked document).
            else -> image && v.startsWith("data:image/", ignoreCase = true) && !v.startsWith("data:image/svg", ignoreCase = true)
        }
        if (!ok) el.removeAttr(a.key)
    }
}

/** What a list may hold directly, and what wraps anything else. */
private class ListShape(val items: Set<String>, val wrapper: String)
private val LIST = ListShape(setOf("li"), "li")
private val DEFINITION_LIST = ListShape(DEFINITION_ITEMS, "dd")

// An empty anchor is a link target, so it moves into an item, adding no bullet.
private fun fixListChild(child: Element, shape: ListShape, report: Report) {
    report.moved(child)
    if (child.tagName() != "a" || child.text().isNotEmpty() || child.childrenSize() > 0) {
        child.wrap("<${shape.wrapper}></${shape.wrapper}>")
        return
    }
    val next = child.nextElementSibling()?.takeIf { it.tagName() in shape.items }
    val previous = child.previousElementSibling()?.takeIf { it.tagName() in shape.items }
    when {
        !child.hasAttr("id") -> child.remove()
        next != null -> next.prependChild(child)
        previous != null -> previous.appendChild(child)
        else -> child.wrap("<${shape.wrapper}></${shape.wrapper}>")
    }
}

private fun fixListWords(list: Element, shape: ListShape, report: Report) {
    for (node in list.childNodes().toList()) {
        if (node is TextNode && !node.isBlank()) { report.moved(node); node.wrap("<${shape.wrapper}></${shape.wrapper}>") }
    }
}

// epubcheck: a dl is groups of dt then dd, so each dd needs a dt before it and each dt a dd after.
private fun fixDefinitionOrder(list: Element, report: Report) {
    var previous: String? = null
    for (child in list.children().toList()) {
        val name = child.tagName()
        if (name == "dd" && previous == null) { report.moved(child); child.before("<dt></dt>") }
        if (name == "dt" && previous == "dt") { report.moved(child); child.before("<dd></dd>") }
        previous = name
    }
    if (previous == "dt") list.append("<dd></dd>")
}

/** Items with no list round them get one, each run of neighbours sharing it. */
private fun fixStrayItems(doc: Document, names: Set<String>, parentTag: String, listTag: String, report: Report) {
    for (item in doc.select(names.joinToString(", ")).toList()) {
        val parent = item.parent() ?: continue
        if (parent.tagName() == parentTag || (parentTag == "ul" && parent.tagName() == "ol")) continue
        val run = ArrayList<Element>()
        var at: Element? = item
        while (at != null && at.tagName() in names) { run.add(at); at = at.nextElementSibling() }
        val list = Element(listTag)
        item.before(list)
        for (e in run) { report.moved(e); list.appendChild(e) }
    }
}

// Inline tags that may hold only phrasing content, with what each does for its text if it must become a div.
private val INLINE_WRAPPERS = mapOf(
    "span" to "", "abbr" to "", "bdi" to "", "bdo" to "", "mark" to "", "q" to "",
    "i" to "font-style:italic", "em" to "font-style:italic", "cite" to "font-style:italic", "dfn" to "font-style:italic", "var" to "font-style:italic",
    "b" to "font-weight:bold", "strong" to "font-weight:bold", "u" to "text-decoration:underline", "s" to "text-decoration:line-through",
    "small" to "font-size:smaller", "sub" to "font-size:smaller", "sup" to "font-size:smaller",
    "code" to "font-family:monospace", "kbd" to "font-family:monospace", "samp" to "font-family:monospace",
)
private val PHRASING_ONLY_BLOCKS = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "pre")
private val TRANSPARENT = setOf("a", "ins", "del")
private val SOFT_BLOCKS = setOf("div", "p", "blockquote", "h1", "h2", "h3", "h4", "h5", "h6", "section", "article", "aside", "header", "footer", "main", "nav", "address", "figcaption")
private val SOLID_BLOCKS = setOf("table", "ul", "ol", "dl", "hr", "pre", "figure", "details")

/**
 * What the content model forbids and old books do, `<font><p>` above all. Wrappers become blocks,
 * so a paragraph stays a paragraph. A heading or p stays too, and blocks inside it become
 * display:block spans, unless they cannot (a table): then it becomes the div. Elements are walked
 * as a list, children first, as the markup can be as deep as the input is long.
 */
private fun fixNesting(doc: Document, inSvg: Set<Element>) {
    val all = doc.getAllElements().filter { it !== doc && it !in inSvg }
    val inLink = HashSet<Element>()
    for (el in all) {
        val parent = el.parent()
        val linked = parent != null && parent in inLink
        if (el.tagName() == "a") {
            if (linked) { el.tagName("span"); el.removeAttr("href") }
            inLink.add(el)
        } else if (linked) inLink.add(el)
    }
    val holdsBlock = HashSet<Element>()
    val holdsSolid = HashSet<Element>()
    for (el in all.asReversed()) {
        val tag = el.tagName()
        val solid = el in holdsSolid
        if (solid && tag in PHRASING_ONLY_BLOCKS) {
            if (tag == "pre") addStyle(el, "white-space:pre-wrap")
            el.tagName("div")
        } else if (el in holdsBlock && tag in INLINE_WRAPPERS) {
            INLINE_WRAPPERS.getValue(tag).takeIf { it.isNotEmpty() }?.let { addStyle(el, it) }
            el.tagName("div")
        }
        val now = el.tagName()
        val parent = el.parent() ?: continue
        if (solid || now in SOLID_BLOCKS) holdsSolid.add(parent)
        if (now in SOFT_BLOCKS || now in SOLID_BLOCKS || (now in TRANSPARENT && el in holdsBlock)) holdsBlock.add(parent)
    }
    val phrasing = HashSet<Element>()
    for (el in all) {
        val parent = el.parent()
        val inside = parent != null && parent in phrasing
        if (inside && el.tagName() in SOFT_BLOCKS) { el.tagName("span"); addStyle(el, "display:block") }
        if (inside || el.tagName() in PHRASING_ONLY_BLOCKS) phrasing.add(el)
    }
}

// A page-tall picture does not fit under a top margin: it moves on and leaves the chapter's first page empty.
private fun dropMarginAboveOpeningPicture(body: Element) {
    val image = body.selectFirst("img") ?: return
    val blocks = ArrayList<Element>()
    var at: Element = image
    while (at !== body) {
        val parent = at.parent() ?: return
        for (node in parent.childNodes()) {
            if (node === at) break
            if (node is TextNode && !node.isBlank()) return
            if (node is Element && (node.text().isNotBlank() || node.selectFirst("img, svg") != null)) return
        }
        if (parent !== body) blocks.add(parent)
        at = parent
    }
    for (block in blocks) addStyle(block, "margin-top:0;padding-top:0")
}

/** Holds [cleanDocument]'s XHTML as it is written, each character charged before it is held. */
private class ChargedText(private val budget: Budget) : Appendable {
    val text = StringBuilder()
    private fun charge(n: Int) {
        budget.output(2L * n)
        checkSectionSize(text.length.toLong() + n)
    }
    override fun append(value: Char): Appendable { charge(1); text.append(value); return this }
    override fun append(value: CharSequence?): Appendable {
        if (value != null) { charge(value.length); text.append(value) }
        return this
    }
    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): Appendable {
        charge(endIndex - startIndex)
        text.append(value, startIndex, endIndex)
        return this
    }
}

// Taking a child out or putting one in numbers its parent's whole row again, so a wide parent pays
// for every child that moves. shortcut: lists and removals only, the ways a file reaches this.
private fun Report.moved(node: Node) { budget.work((node.parentNode()?.childNodeSize() ?: 0) + 1L) }

internal class Cleaned(val xhtml: String, val svg: Boolean)

/** Turns a parsed section into a well-formed XHTML5 file. [rewrite] sees each element first. */
internal fun cleanDocument(doc: Document, title: String, report: Report, rewrite: (Element) -> Unit): Cleaned {
    val seen = HashSet<String>()
    val inSvg = HashSet<Element>()
    var hasSvg = false
    doc.outputSettings().syntax(Document.OutputSettings.Syntax.xml).escapeMode(Entities.EscapeMode.xhtml).prettyPrint(false)

    for (el in doc.getAllElements().toList()) {
        if (el === doc) continue
        val parent = el.parent()
        if (parent != null && parent in inSvg) {
            inSvg.add(el)
            if (el.tagName().lowercase() !in SVG_TAGS) { report.removedElements++; report.moved(el); el.remove() } else svgAttributes(el)
            continue
        }
        val tag = el.tagName().lowercase()
        if (tag == "svg") {
            inSvg.add(el)
            hasSvg = true
            svgAttributes(el)
            el.attr("xmlns", "http://www.w3.org/2000/svg")
            el.attr("xmlns:xlink", "http://www.w3.org/1999/xlink")
            if (el.hasAttr("viewbox")) { val v = el.attr("viewbox"); el.removeAttr("viewbox"); el.attr("viewBox", v) }
            if (el.hasAttr("preserveaspectratio")) { val v = el.attr("preserveaspectratio"); el.removeAttr("preserveaspectratio"); el.attr("preserveAspectRatio", v) }
            continue
        }
        if (tag == "html" || tag == "head" || tag == "body") continue
        if (tag in REMOVE || (tag == "link" && !el.attr("rel").lowercase().contains("stylesheet"))) { report.removedElements++; report.moved(el); el.remove(); continue }
        rewrite(el)
        legacy(el)
        if (el.tagName() !in HTML_TAGS) { report.moved(el); report.budget.work(el.childNodeSize().toLong()); el.unwrap(); continue }
        if (el.tagName() == "img" && !el.attr("src").startsWith("res/")) {
            // The text names a path; MOBI has no paths, so no record can be meant by it.
            if (el.hasAttr("src")) report.imagesMissing++
            report.moved(el)
            el.attr("alt").takeIf { it.isNotBlank() }?.let { el.before(TextNode(it)) }
            el.remove()
            continue
        }
        attributes(el, report)
        href(el)
        if (el.tagName() == "link") { el.attr("rel", "stylesheet"); el.removeAttr("type") }
        if (el.hasAttr("id")) {
            val id = fixId(el.attr("id"))
            if (seen.add(id)) el.attr("id", id) else el.removeAttr("id")
        }
    }

    for (image in inSvg.filter { it.tagName().lowercase() == "image" }) {
        val target = image.attr("xlink:href").ifEmpty { image.attr("href") }
        if (target.startsWith("res/") || target.startsWith("data:")) continue
        report.imagesMissing++
        report.moved(image)
        image.remove()
    }

    fixStrayItems(doc, setOf("li"), "ul", "ul", report)
    fixStrayItems(doc, DEFINITION_ITEMS, "dl", "dl", report)
    for (list in doc.select("ul, ol")) {
        fixListWords(list, LIST, report)
        for (child in list.children().toList()) if (child.tagName() != "li") fixListChild(child, LIST, report)
    }
    for (list in doc.select("dl")) {
        fixListWords(list, DEFINITION_LIST, report)
        for (child in list.children().toList()) if (child.tagName() !in DEFINITION_ITEMS) fixListChild(child, DEFINITION_LIST, report)
        fixDefinitionOrder(list, report)
    }
    fixNesting(doc, inSvg)

    val html = doc.selectFirst("html") ?: corrupt("No html element")
    for (a in html.attributes().toList()) html.removeAttr(a.key)
    html.attr("xmlns", "http://www.w3.org/1999/xhtml")
    val head = doc.head()
    val titles = head.select("title")
    report.budget.work(titles.size.toLong() * head.childNodeSize())
    titles.remove()
    for (stray in doc.body().select("style, title")) {
        if (stray in inSvg) continue
        report.moved(stray)
        if (stray.tagName() == "style") head.appendChild(stray) else stray.remove()
    }
    val t = Element("title")
    t.text(title)
    head.prependChild(t)
    val body = doc.body()
    for (a in body.attributes().toList()) if (a.key !in setOf("class", "id", "style", "dir", "lang")) body.removeAttr(a.key)
    dropMarginAboveOpeningPicture(body)
    report.outChars += collapsedLength(body.text())
    val out = ChargedText(report.budget)
    out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n")
    html.outerHtml(out)
    return Cleaned(out.text.toString(), hasSvg)
}

internal fun collapsedLength(s: String): Long {
    var n = 0L
    var space = true
    for (c in s) {
        val ws = c.isWhitespace() || c == ' '
        if (!ws) n++ else if (!space) n++
        space = ws
    }
    if (space && n > 0) n--
    return n
}

/**
 * Length of the words of raw markup, without any HTML parser, so it can check the parser:
 * skips tags, head, style and script; an entity counts as one character.
 */
internal fun visibleChars(html: String): Long {
    val text = StringBuilder(html.length / 2)
    var i = 0
    var last = ' '
    fun put(c: Char) {
        val ws = c.isWhitespace() || c == ' '
        if (ws && (last == ' ')) return
        text.append(if (ws) ' ' else c)
        last = if (ws) ' ' else c
    }
    fun skipPast(end: String, from: Int): Int {
        val e = html.indexOf(end, from, ignoreCase = true)
        return if (e < 0) html.length else e + end.length
    }
    while (i < html.length) {
        val c = html[i]
        if (c == '<') {
            when {
                html.startsWith("<head", i, ignoreCase = true) && !html.getOrElse(i + 5) { ' ' }.isLetter() -> i = skipPast("</head>", i)
                html.startsWith("<style", i, ignoreCase = true) -> i = skipPast("</style>", i)
                html.startsWith("<script", i, ignoreCase = true) -> i = skipPast("</script>", i)
                html.startsWith("<!--", i) -> i = skipPast("-->", i)
                i + 1 < html.length && (html[i + 1].isLetter() || html[i + 1] == '/' || html[i + 1] == '!' || html[i + 1] == '?') -> i = skipPast(">", i)
                else -> { put(c); i++ }
            }
        } else if (c == '&') {
            // Bounded: a search to the end of the text at every `&` is quadratic.
            var semi = i + 1
            while (semi < html.length && semi <= i + 10 && html[semi] != ';') semi++
            if (semi in (i + 2)..(i + 10) && semi < html.length) { put('x'); i = semi + 1 } else { put(c); i++ }
        } else {
            put(c)
            i++
        }
    }
    return collapsedLength(text.toString())
}
