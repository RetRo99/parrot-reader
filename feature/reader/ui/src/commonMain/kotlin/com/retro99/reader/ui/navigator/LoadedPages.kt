package com.retro99.reader.ui.navigator

import com.retro99.base.text.chapterHrefKey

/** A page the navigator has loaded in a web view: its URL, and whether it is the one on screen. */
internal class LoadedPage(val url: String?, val visible: Boolean)

/**
 * Which of [pages] shows the chapter [href], as an index; null when none does. [base] is the URL the publication is served
 * from (the part of a page's URL before the chapter's own path); without it the path after the host is used. The chapter's
 * whole path is compared, not its tail: `a/ch1.xhtml` and `b/ch1.xhtml` are two chapters. With two pages for one chapter
 * the visible one wins.
 */
internal fun pickLoadedPage(pages: List<LoadedPage>, base: String?, href: String): Int? {
    val wanted = chapterHrefKey(href)
    val base = base?.substringBefore('#')?.substringBefore('?')
    if (wanted.isEmpty()) return null
    fun chapterOf(url: String) = chapterHrefKey(
        if (base != null && url.startsWith(base)) url.removePrefix(base) else url.substringAfter("://").substringAfter('/', ""),
    )
    val matching = pages.indices.filter { index -> pages[index].url?.let(::chapterOf) == wanted }
    return matching.firstOrNull { pages[it].visible } ?: matching.firstOrNull()
}
