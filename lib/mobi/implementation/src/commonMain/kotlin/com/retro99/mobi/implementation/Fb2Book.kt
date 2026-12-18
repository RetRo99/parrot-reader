package com.retro99.mobi.implementation

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import com.fleeksoft.ksoup.parser.Parser
import com.retro99.mobi.api.MobiLimits

private val NOTE_BODIES = setOf("notes", "comments")
private val HREF_IN_TEXT = Regex(" href=\"#([^\"]*)\"")
private val ID_IN_TEXT = Regex(" id=\"([^\"]*)\"")

private fun Element.hrefValue(): String = attributes().firstOrNull { it.key == "href" || it.key.endsWith(":href") }?.value.orEmpty()

private fun Element.kids(name: String) = children().filter { it.tagName() == name }

private fun Element.titleText(): String? = kids("title").firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }

/** FictionBook 2 as an EPUB: each top-level section a chapter, a section past [MAX_CHAPTER_CHARS] split by its own sections. */
internal fun fb2Book(xml: String, id: String, stem: String?, report: Report): Book {
    if (markupCount(xml, report) > MobiLimits.MAX_BOOK_MARKUP) tooLarge("Over ${MobiLimits.MAX_BOOK_MARKUP} pieces of markup")
    val fb = Ksoup.parse(xml, parser = Parser.xmlParser()).getElementsByTag("FictionBook").firstOrNull() ?: corrupt("No FictionBook element")
    val info = fb.getElementsByTag("title-info").firstOrNull()
    val authors = info?.kids("author").orEmpty().mapNotNull { a ->
        listOf("first-name", "middle-name", "last-name").mapNotNull { a.kids(it).firstOrNull()?.text()?.trim()?.takeIf(String::isNotEmpty) }
            .joinToString(" ").ifEmpty { a.kids("nickname").firstOrNull()?.text()?.trim() }?.takeIf { it.isNotEmpty() }
    }
    val meta = plainMeta(
        id = id,
        title = info?.kids("book-title")?.firstOrNull()?.text(),
        stem = stem,
        creators = authors,
        language = info?.kids("lang")?.firstOrNull()?.text(),
        description = info?.kids("annotation")?.firstOrNull()?.text(),
    ).let { m ->
        val date = info?.kids("date")?.firstOrNull()?.let { it.attr("value").ifBlank { it.text() } }
        val publisher = fb.getElementsByTag("publish-info").firstOrNull()?.kids("publisher")?.firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }
        Meta(m.identifier, m.title, m.creators, m.language, publisher, m.description, m.subjects, date, m.rights)
    }

    val resources = mutableListOf<Resource>()
    val images = HashMap<String, String>()
    for (binary in fb.kids("binary")) {
        val bytes = decodeBase64(binary.text()) ?: continue
        val type = imageType(bytes) ?: continue
        report.budget.output(bytes.size.toLong())
        val path = "res/r" + resources.size.toString().padStart(5, '0') + "." + type.first
        resources += Resource(path, type.second, Slice(bytes, 0, bytes.size))
        images[binary.attr("id")] = path
    }
    val cover = info?.kids("coverpage")?.firstOrNull()?.children()?.firstOrNull { it.tagName() == "image" }?.hrefValue()?.removePrefix("#")?.let { images[it] }

    val writer = Fb2Writer(report, images, meta.title)
    val bodies = fb.kids("body")
    val main = bodies.firstOrNull { it.attr("name") !in NOTE_BODIES } ?: bodies.firstOrNull() ?: corrupt("No body")
    val toc = mutableListOf<TocEntry>()
    val front = main.children().filter { it.tagName() != "section" }.map { writer.render(it, 1) }
    if (front.any { it.isNotEmpty() }) toc += TocEntry(main.titleText() ?: meta.title, writer.emit(front, meta.title).first())
    for (section in main.kids("section")) toc += writer.chapter(section, 1)
    for (body in bodies) {
        if (body === main) continue
        val label = body.titleText() ?: body.attr("name").ifEmpty { "Notes" }.replaceFirstChar { it.uppercase() }
        val items = body.children().map { if (it.tagName() == "section") writer.inlineSection(it, 2, 0) else writer.render(it, 1) }
        toc += TocEntry(label, writer.emit(items, label).first())
    }
    if (writer.chars == 0L) corrupt("No text")
    return writer.finish(Book(meta, writer.sections, resources, toc, cover))
}

private class Fb2Writer(val report: Report, val images: Map<String, String>, val bookTitle: String) {
    val sections = ArrayList<Section>()
    var chars = 0L
    private val seenIds = HashSet<String>()

    private fun idAttr(el: Element): String {
        val raw = el.attr("id")
        if (raw.isEmpty()) return ""
        val fixed = fixId(raw)
        return if (seenIds.add(fixed)) " id=\"$fixed\"" else ""
    }

    private fun wrap(tag: String, el: Element, depth: Int) = StringBuilder().also { out ->
        out.append('<').append(tag).append('>')
        el.childNodes().forEach { inline(it, out, depth + 1) }
        out.append("</").append(tag).append('>')
    }

    private fun inline(node: Node, out: StringBuilder, depth: Int) {
        if (depth > MobiLimits.MAX_NESTING) corrupt("Nested too deep")
        when (node) {
            is TextNode -> {
                val t = node.text()
                chars += t.length
                out.append(esc(t))
            }
            is Element -> when (val tag = node.tagName()) {
                "emphasis" -> out.append(wrap("em", node, depth))
                "strong", "sub", "sup", "code" -> out.append(wrap(tag, node, depth))
                "strikethrough" -> out.append(wrap("s", node, depth))
                "image" -> images[node.hrefValue().removePrefix("#")]?.let { out.append("<img src=\"").append(it).append("\" alt=\"\"/>") }
                "a" -> {
                    val href = node.hrefValue()
                    val open = when {
                        href.startsWith("#") -> " href=\"#${fixId(href.drop(1))}\""
                        href.startsWith("http://") || href.startsWith("https://") || href.startsWith("mailto:") -> " href=\"${esc(href)}\""
                        else -> ""
                    }
                    out.append("<a").append(open).append('>')
                    node.childNodes().forEach { inline(it, out, depth + 1) }
                    out.append("</a>")
                }
                else -> node.childNodes().forEach { inline(it, out, depth + 1) }
            }
            else -> {}
        }
    }

    private fun inlineOf(el: Element, tag: String, attrs: String = ""): String {
        val out = StringBuilder().append('<').append(tag).append(attrs).append('>')
        el.childNodes().forEach { inline(it, out, 1) }
        return out.append("</").append(tag).append('>').toString()
    }

    private fun heading(el: Element, level: Int): String {
        val parts = el.children().map { p -> StringBuilder().also { out -> p.childNodes().forEach { inline(it, out, 1) } }.toString() }.filter { it.isNotBlank() }
        return if (parts.isEmpty()) "" else "<h${minOf(level, 6)}>${parts.joinToString("<br/>")}</h${minOf(level, 6)}>"
    }

    /** The markup of one piece of a section: a paragraph, a poem, a table, a title as a heading of [level]. */
    fun render(el: Element, level: Int, depth: Int = 0): String {
        report.budget.work(1)
        if (depth > MobiLimits.MAX_NESTING) corrupt("Nested too deep")
        fun blocks(tag: String, cls: String? = null): String {
            val out = StringBuilder("<$tag${cls?.let { " class=\"$it\"" }.orEmpty()}${idAttr(el)}>")
            el.children().forEach { out.append(render(it, level + 1, depth + 1)) }
            return out.append("</$tag>").toString()
        }
        return when (val tag = el.tagName()) {
            "title" -> heading(el, level)
            "p" -> inlineOf(el, "p", idAttr(el))
            "v" -> inlineOf(el, "p", " class=\"v\"" + idAttr(el))
            "subtitle" -> inlineOf(el, "h4", idAttr(el))
            "text-author" -> inlineOf(el, "p", " class=\"author\"")
            "empty-line" -> "<p><br/></p>"
            "image" -> images[el.hrefValue().removePrefix("#")]?.let { "<p><img src=\"$it\" alt=\"\"/></p>" }.orEmpty()
            "epigraph", "cite", "annotation" -> blocks("blockquote", tag)
            "poem", "stanza" -> blocks("div", tag)
            "table" -> blocks("table")
            "tr" -> blocks("tr")
            "th", "td" -> {
                val span = listOf("colspan", "rowspan").filter { el.attr(it).toIntOrNull() != null }.joinToString("") { " $it=\"${el.attr(it).toInt()}\"" }
                inlineOf(el, tag, span)
            }
            "section" -> inlineSection(el, level, depth)
            else -> el.children().joinToString("") { render(it, level, depth + 1) }
        }
    }

    /** A whole section as one piece, its title a heading of [level]; its own sections follow at the next level. */
    fun inlineSection(sec: Element, level: Int, depth: Int): String {
        if (depth > MobiLimits.MAX_NESTING) corrupt("Nested too deep")
        val out = StringBuilder("<div${idAttr(sec)}>")
        sec.children().forEach { out.append(if (it.tagName() == "title") heading(it, level) else render(it, level + 1, depth + 1)) }
        return out.append("</div>").toString()
    }

    /** The files for [items], cut where a file would pass [MAX_CHAPTER_CHARS]; at least one. */
    fun emit(items: List<String>, title: String): List<String> {
        val files = ArrayList<String>()
        var body = StringBuilder()
        fun close() {
            val file = sectionFile(sections.size)
            checkSectionSize(body.length.toLong())
            sections += Section(file, xhtmlPage(title, body.toString(), report), linear = true, svg = false)
            files += file
            body = StringBuilder()
        }
        for (item in items) {
            if (body.isNotEmpty() && body.length + item.length > MAX_CHAPTER_CHARS) close()
            body.append(item)
        }
        if (body.isNotEmpty() || files.isEmpty()) close()
        return files
    }

    /** [sec] as a chapter; one too long for a file goes by its own sections, which become the entry's children. */
    fun chapter(sec: Element, level: Int, depth: Int = 0): TocEntry {
        if (depth > MobiLimits.MAX_NESTING) corrupt("Nested too deep")
        val label = sec.titleText() ?: ""
        val nested = sec.kids("section")
        if (nested.isEmpty() || sec.text().length <= MAX_CHAPTER_CHARS) {
            val items = listOf(anchor(sec)) + sec.children().map { if (it.tagName() == "title") heading(it, level) else render(it, level + 1, depth + 1) }
            return TocEntry(label, emit(items, label.ifEmpty { bookTitle }).first())
        }
        var entry: TocEntry? = null
        val kids = mutableListOf<TocEntry>()
        val own = arrayListOf(anchor(sec))
        fun flush() {
            if (own.all { it.isEmpty() }) return
            val files = emit(own, label.ifEmpty { bookTitle })
            own.clear()
            if (entry == null) entry = TocEntry(label, files.first())
        }
        for (child in sec.children()) {
            if (child.tagName() == "section") { flush(); kids += chapter(child, level + 1, depth + 1) } else own += if (child.tagName() == "title") heading(child, level) else render(child, level + 1, depth + 1)
        }
        flush()
        return (entry ?: TocEntry(label, kids.first().href)).also { it.children += kids }
    }

    /** A link to a chapter lands on a mark at the top of its file. */
    private fun anchor(sec: Element) = idAttr(sec).let { if (it.isEmpty()) "" else "<span$it></span>" }

    /** Links to a place in another file get that file in front; a link to nowhere loses its address. */
    fun finish(book: Book): Book {
        val where = HashMap<String, String>()
        for (s in sections) for (m in ID_IN_TEXT.findAll(s.xhtml)) if (m.groupValues[1] !in where) where[m.groupValues[1]] = s.file
        for (s in sections) {
            s.xhtml = HREF_IN_TEXT.replace(s.xhtml) { m ->
                val target = m.groupValues[1]
                val file = where[target]
                when {
                    file == null -> ""
                    file == s.file -> m.value
                    else -> " href=\"$file#$target\""
                }
            }
        }
        return book
    }
}
