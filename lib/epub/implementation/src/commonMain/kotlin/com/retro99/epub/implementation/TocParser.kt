package com.retro99.epub.implementation

import com.retro99.epub.api.EpubTocEntry
import com.retro99.epub.implementation.text.MarkupElement
import com.retro99.epub.implementation.text.MarkupToken
import com.retro99.epub.implementation.text.markupTree
import com.retro99.epub.implementation.text.scanMarkup

/** A table of contents entry as the web reader's manifest holds it: [href] as [webLink] spells it; children null when it has none. */
internal class TocNode(val href: String, val title: String, val children: List<TocNode>?)

/** Tables of contents: the EPUB 3 nav `toc` and the EPUB 2 NCX `navMap`, nested entries flattened. */
internal object TocParser {

    /** Every linked entry of the `<nav epub:type="toc">` of the navigation document at [navPath]. */
    fun parseNav(nav: String, navPath: String): List<EpubTocEntry> {
        val entries = mutableListOf<EpubTocEntry>()
        var navDepth = 0
        var tocDepth = 0 // the nav depth of the toc while inside it, else 0
        var href: String? = null
        val label = StringBuilder()
        scanMarkup(nav) { token ->
            when (token) {
                is MarkupToken.StartTag -> when (token.name) {
                    "nav" -> if (!token.selfClosing) {
                        navDepth++
                        if (tocDepth == 0 && token.isToc()) tocDepth = navDepth
                    }
                    "a" -> if (tocDepth > 0 && !token.selfClosing) {
                        href = token.attributes["href"]
                        label.clear()
                    }
                }
                is MarkupToken.Text -> if (href != null) label.append(token.text)
                is MarkupToken.EndTag -> when (token.name) {
                    "nav" -> {
                        if (navDepth == tocDepth) tocDepth = 0
                        navDepth--
                    }
                    "a" -> href?.let { target ->
                        entry(navPath, target, label.toString())?.let(entries::add)
                        href = null
                    }
                }
            }
        }
        return entries
    }

    /** Every `<navPoint>` of the `<navMap>` of the NCX at [ncxPath], in book order. */
    fun parseNcx(ncx: String, ncxPath: String): List<EpubTocEntry> {
        val entries = mutableListOf<EpubTocEntry>()
        var inNavMap = false
        var inLabel = false
        var pendingLabel: String? = null // a navPoint's label, until its content names the file
        val label = StringBuilder()
        scanMarkup(ncx) { token ->
            when (token) {
                is MarkupToken.StartTag -> when (token.name) {
                    "navmap" -> inNavMap = !token.selfClosing
                    "navlabel" -> if (inNavMap) {
                        inLabel = true
                        label.clear()
                    }
                    "content" -> if (inNavMap) {
                        val src = token.attributes["src"]
                        val text = pendingLabel
                        if (src != null && text != null) entry(ncxPath, src, text)?.let(entries::add)
                        pendingLabel = null
                    }
                }
                is MarkupToken.Text -> if (inLabel) label.append(token.text)
                is MarkupToken.EndTag -> when (token.name) {
                    "navmap" -> inNavMap = false
                    "navlabel" -> if (inLabel) {
                        inLabel = false
                        pendingLabel = label.toString()
                    }
                }
            }
        }
        return entries
    }

    /**
     * The nested `toc` of a navigation document: each `li` of an `ol` with an `a` child is an
     * entry (its title the link's text, trimmed), with children when it holds an `ol`.
     */
    fun navTree(nav: String, navPath: String): List<TocNode> {
        fun items(ol: MarkupElement): List<TocNode> = ol.kids("li").mapNotNull { li ->
            val a = li.kids("a").firstOrNull() ?: return@mapNotNull null
            TocNode(webLink(navPath, a.attributes["href"].orEmpty()), a.text.trim(), li.kids("ol").firstOrNull()?.let(::items))
        }
        val toc = markupTree(nav).all("nav").firstOrNull { it.isToc() && it.kids("ol").isNotEmpty() }
        return toc?.let { items(it.kids("ol").first()) }.orEmpty()
    }

    /** The nested `navPoint`s of an NCX's `navMap`; every point is an entry, children when it has any. */
    fun ncxTree(ncx: String, ncxPath: String): List<TocNode> {
        fun points(parent: MarkupElement): List<TocNode> = parent.kids("navpoint").map { point ->
            TocNode(
                href = webLink(ncxPath, point.kids("content").firstOrNull()?.attributes?.get("src").orEmpty()),
                title = point.kids("navlabel").firstOrNull()?.text?.trim().orEmpty(),
                children = points(point).ifEmpty { null },
            )
        }
        return markupTree(ncx).all("navmap").firstOrNull()?.let(::points).orEmpty()
    }

    private fun MarkupElement.isToc(): Boolean = attributes.any { (name, value) ->
        name.substringAfter(':') == "type" && "toc" in value.split(' ', '\t', '\n', '\r')
    }

    /** `epub:type="toc"`, whatever prefix the book bound to the ops namespace. Tag names are already local. */
    private fun MarkupToken.StartTag.isToc(): Boolean = attributes.any { (name, value) ->
        name.substringAfter(':') == "type" && "toc" in value.split(' ')
    }

    private fun entry(basePath: String, href: String, rawLabel: String): EpubTocEntry? {
        val title = rawLabel.trim().replace(Regex("\\s+"), " ")
        if (title.isEmpty() || href.isBlank()) return null
        return EpubTocEntry(href = resolvePath(basePath, href), title = title)
    }
}
