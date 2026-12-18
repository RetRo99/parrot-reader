package com.retro99.mobi.implementation

import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode

private val WRAPPERS = setOf("div", "section", "article", "main")
private val DATA_IMAGE = Regex("^data:image/[a-z+.-]+;base64,", RegexOption.IGNORE_CASE)

/**
 * One HTML file as a book. Its own styles and scripts go (the reader's theme rules), pictures
 * inside the file (`data:` addresses) become the EPUB's pictures and any other picture is dropped, as
 * a single file has no folder beside it. A long file is cut into chapters at its h1 and h2 headings
 * and, failing those, at block ends once a chapter passes [MAX_CHAPTER_CHARS]. shortcut: a link to a
 * heading in another chapter goes nowhere, and a body wrapped in more than four divs is not cut.
 */
internal fun htmlBook(html: String, id: String, stem: String?, report: Report): Book {
    val doc = parseSection(html, report)
    val title = doc.title().trim().takeIf { it.isNotEmpty() } ?: doc.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
    val author = doc.selectFirst("meta[name=author]")?.attr("content")
    val language = doc.selectFirst("html")?.attr("lang")?.takeIf { it.length in 2..12 }
    val meta = plainMeta(id, title, stem, listOfNotNull(author), language, doc.selectFirst("meta[name=description]")?.attr("content"))
    doc.select("link, style").remove()
    doc.select("[style]").removeAttr("style")

    val resources = mutableListOf<Resource>()
    for (img in doc.select("img")) {
        val src = img.attr("src").trim()
        val bytes = DATA_IMAGE.find(src)?.let { decodeBase64(src.substring(it.range.last + 1)) }
        val type = bytes?.let(::imageType)
        if (bytes == null || type == null) continue // cleanDocument drops it, with its alt text kept
        report.budget.output(bytes.size.toLong())
        val path = "res/r" + resources.size.toString().padStart(5, '0') + "." + type.first
        resources += Resource(path, type.second, Slice(bytes, 0, bytes.size))
        img.attr("src", path)
    }

    var container: Element = doc.body()
    repeat(4) {
        val only = container.children().singleOrNull()
        if (only != null && only.tagName() in WRAPPERS && container.textNodes().all { it.isBlank() }) container = only
    }
    val groups = ArrayList<MutableList<Node>>()
    var current = ArrayList<Node>().also { groups += it }
    var size = 0
    var sinceHeading = 0
    for (node in container.childNodes()) {
        val length = if (node is TextNode) node.text().length else node.outerHtml().length
        val heading = node is Element && node.tagName() in setOf("h1", "h2")
        if (current.isNotEmpty() && ((heading && sinceHeading > 0) || size + length > MAX_CHAPTER_CHARS)) {
            current = ArrayList<Node>().also { groups += it }
            size = 0
            sinceHeading = 0
        }
        current += node
        size += length
        if (heading) sinceHeading = 0 else if (!(node is TextNode && node.isBlank())) sinceHeading += length
    }

    val sections = mutableListOf<Section>()
    val toc = mutableListOf<TocEntry>()
    if (groups.size <= 1) {
        val cleaned = cleanDocument(doc, meta.title, report) {}
        sections += Section(sectionFile(0), cleaned.xhtml, true, cleaned.svg)
        toc += TocEntry(meta.title, sections[0].file)
    } else {
        for ((n, group) in groups.withIndex()) {
            val markup = group.joinToString("") { it.outerHtml() }
            val part = parseSection("<html><head></head><body>$markup</body></html>", report)
            val label = part.selectFirst("h1, h2, h3")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (n == 0) meta.title else "${meta.title} (${n + 1})"
            val cleaned = cleanDocument(part, label, report) {}
            checkSectionSize(cleaned.xhtml.length.toLong())
            val file = sectionFile(sections.size)
            sections += Section(file, cleaned.xhtml, true, cleaned.svg)
            toc += TocEntry(label, file)
        }
    }
    if (report.outChars == 0L) corrupt("No text")
    return Book(meta, sections, resources, toc, cover = null)
}
