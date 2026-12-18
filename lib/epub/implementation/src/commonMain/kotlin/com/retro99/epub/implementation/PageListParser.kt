package com.retro99.epub.implementation

import com.retro99.base.text.percentDecode
import com.retro99.epub.api.EpubPageTarget
import com.retro99.epub.implementation.text.MarkupToken
import com.retro99.epub.implementation.text.scanMarkup

/** Print page lists: the EPUB 3 nav `page-list` and the EPUB 2 NCX `pageList`. */
internal object PageListParser {

    /** The start of the story named by the EPUB 3 landmarks nav. */
    fun bodyStartHref(nav: String, navPath: String): String? {
        var navDepth = 0
        var landmarksDepth = 0
        var result: String? = null
        scanMarkup(nav) { token ->
            when (token) {
                is MarkupToken.StartTag -> when (token.name) {
                    "nav" -> if (!token.selfClosing) {
                        navDepth++
                        if ("landmarks" in token.attributes["epub:type"].orEmpty().split(Regex("\\s+"))) landmarksDepth = navDepth
                    }
                    "a" -> if (result == null && landmarksDepth > 0 &&
                        "bodymatter" in token.attributes["epub:type"].orEmpty().split(Regex("\\s+"))) {
                        result = token.attributes["href"]?.takeIf { it.isNotBlank() }?.let { href ->
                            resolvePath(navPath, href) + href.substringAfter('#', "").takeIf { it.isNotEmpty() }?.let { "#$it" }.orEmpty()
                        }
                    }
                    else -> Unit
                }
                is MarkupToken.EndTag -> if (token.name == "nav") {
                    if (navDepth == landmarksDepth) landmarksDepth = 0
                    navDepth--
                }
                else -> Unit
            }
        }
        return result
    }

    /** The `<nav epub:type="page-list">` of the navigation document at [navPath]. */
    fun parseNav(nav: String, navPath: String): List<EpubPageTarget> {
        val pages = mutableListOf<EpubPageTarget>()
        var navDepth = 0
        var pageListDepth = 0 // the nav depth of the page list while inside it, else 0
        var href: String? = null
        val label = StringBuilder()
        scanMarkup(nav) { token ->
            when (token) {
                is MarkupToken.StartTag -> when (token.name) {
                    "nav" -> if (!token.selfClosing) {
                        navDepth++
                        val types = token.attributes["epub:type"].orEmpty().split(' ')
                        if (pageListDepth == 0 && "page-list" in types) pageListDepth = navDepth
                    }
                    "a" -> if (pageListDepth > 0 && !token.selfClosing) {
                        href = token.attributes["href"]
                        label.clear()
                    }
                }
                is MarkupToken.Text -> if (href != null) label.append(token.text)
                is MarkupToken.EndTag -> when (token.name) {
                    "nav" -> {
                        if (navDepth == pageListDepth) pageListDepth = 0
                        navDepth--
                    }
                    "a" -> href?.let { target ->
                        target(navPath, target, label.toString())?.let(pages::add)
                        href = null
                    }
                }
            }
        }
        return pages
    }

    /** The `<pageList>` of the NCX at [ncxPath]. */
    fun parseNcx(ncx: String, ncxPath: String): List<EpubPageTarget> {
        val pages = mutableListOf<EpubPageTarget>()
        var inTarget = false
        var inText = false
        var src: String? = null
        val label = StringBuilder()
        scanMarkup(ncx) { token ->
            when (token) {
                is MarkupToken.StartTag -> when (token.name) {
                    "pagetarget" -> {
                        inTarget = true
                        src = null
                        label.clear()
                    }
                    "text" -> inText = inTarget && !token.selfClosing
                    "content" -> if (inTarget) src = token.attributes["src"]
                }
                is MarkupToken.Text -> if (inText) label.append(token.text)
                is MarkupToken.EndTag -> when (token.name) {
                    "text" -> inText = false
                    "pagetarget" -> {
                        src?.let { target(ncxPath, it, label.toString()) }?.let(pages::add)
                        inTarget = false
                    }
                }
            }
        }
        return pages
    }

    private fun target(basePath: String, href: String, rawLabel: String): EpubPageTarget? {
        // Project Gutenberg books label pages "{xii}" or "[12]": show the page number alone.
        val label = rawLabel.trim().replace(Regex("\\s+"), " ").let {
            val wrapped = it.length > 1 && ((it.first() == '{' && it.last() == '}') || (it.first() == '[' && it.last() == ']'))
            if (wrapped) it.substring(1, it.length - 1).trim() else it
        }
        if (label.isEmpty() || href.isBlank()) return null
        return EpubPageTarget(
            label = label,
            href = resolvePath(basePath, href),
            fragment = href.substringAfter('#', "").takeIf { it.isNotEmpty() }?.let(::percentDecode),
        )
    }
}
