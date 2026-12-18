package com.retro99.mobi.implementation

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** A web page cut down to what is read: its title, byline and main text as a small HTML file [html] for the HTML import. */
class Article(val title: String, val byline: String?, val html: String, val textLength: Int)

private val JUNK_TAGS = "script, style, noscript, template, iframe, svg, canvas, button, select, input, textarea, nav, aside, footer, " +
    "header, dialog, figure, video, audio, object, embed, link, meta"
private val JUNK_ROLES = "[role=navigation], [role=banner], [role=complementary], [role=contentinfo], [role=search], [role=dialog], [aria-hidden=true], [hidden]"
private val JUNK_WORDS = setOf(
    "comment", "comments", "sidebar", "footer", "menu", "nav", "navbar", "navigation", "share", "sharing", "social", "advert", "advertisement", "ads", "ad",
    "promo", "cookie", "cookies", "popup", "modal", "related", "subscribe", "newsletter", "breadcrumb", "breadcrumbs", "toolbar", "infobox", "navbox",
    "toc", "reference", "references", "mw-editsection", "banner", "sponsored", "paywall", "outbrain", "taboola", "byline-share",
)
private val WORDS = Regex("[^a-z0-9-]+")
private val SEPARATORS = Regex("\\s+[|\\-–—·:]\\s+")

private fun Element.hasJunkName(): Boolean =
    (className() + " " + id()).lowercase().split(WORDS).any { it in JUNK_WORDS }

private fun Element.linkDensity(): Double {
    val total = text().length
    return if (total == 0) 1.0 else select("a").sumOf { it.text().length }.toDouble() / total
}

/**
 * The main text of a web page, as Readability does it in small: scripts, menus, footers, sidebars, comment and ad blocks go,
 * then the element whose paragraphs hold the most running text (an `article` or `main` first) is the page. Null when the page has
 * under [MIN_ARTICLE_CHARS] characters of text, which is a login wall, an app shell or an error page. [url] becomes the source line.
 * shortcut: scoring looks at paragraphs only, a page that is all `div`s and `br`s falls back to its whole body, and the page's
 * pictures are dropped. Upgrade to a full port of Readability if pages in the wild lose text.
 */
fun extractArticle(html: String, url: String?): Article? = try {
    extract(html, url, TimeSource.Monotonic.markNow())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    // Hostile or very deep markup: a ksoup exception, a stack overflow or the time cap. The caller says "no readable text".
    null
}

private class ExtractionTimeout : RuntimeException()

private fun extract(html: String, url: String?, started: TimeSource.Monotonic.ValueTimeMark): Article? {
    fun tick() { if (started.elapsedNow() > EXTRACT_SECONDS.seconds) throw ExtractionTimeout() }
    val doc = Ksoup.parse(html)
    tick()
    val title = pageTitle(doc)
    val byline = doc.selectFirst("meta[name=author], meta[property=article:author]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 120 }
    val language = doc.selectFirst("html")?.attr("lang")?.takeIf { it.length in 2..12 }
    // The body of an article may sit in a `header`/`figure` only by accident; the real article tag is kept by checking it before the cleaning.
    doc.select(JUNK_TAGS).filter { it.tagName() != "figure" || it.select("p").isEmpty() }.forEach { it.remove() }
    // A page wrapped in one form (ASP.NET) keeps it: only a form with little running text is a search box or a login.
    doc.select("form").filter { form -> form.select("p").sumOf { it.text().length } < 600 }.forEach { it.remove() }
    tick()
    doc.select(JUNK_ROLES).forEach { it.remove() }
    doc.body().select("*").filter { it.parent() != null && it.tagName() != "body" && it.tagName() != "html" && it.hasJunkName() }
        .forEach { tick(); if (it.select("p").sumOf { p -> p.text().length } < 600) it.remove() }

    val body = doc.body()
    val candidate = chooseMain(body)
    // Blocks of mostly links inside the chosen element (a "more stories" list) are not the page.
    candidate.select("ul, ol, div, section, table").filter { tick(); it.linkDensity() > 0.6 && it.text().length > 0 }.forEach { it.remove() }
    candidate.select("img, picture, source, a[href^=javascript]").forEach { it.remove() }
    candidate.select("[style]").forEach { it.removeAttr("style") }
    // The page's own title heading is written once, by the page this builds.
    candidate.selectFirst("h1")?.takeIf { sameWords(it.text(), title) }?.remove()
    val text = candidate.text().trim()
    if (text.length < MIN_ARTICLE_CHARS) return null

    val head = buildString {
        append("<h1>").append(escape(title)).append("</h1>")
        if (byline != null) append("<p>").append(escape(byline)).append("</p>")
        if (!url.isNullOrBlank()) append("<p>Source: <a href=\"").append(escape(url)).append("\">").append(escape(url)).append("</a></p>")
    }
    val page = "<html${language?.let { " lang=\"${escape(it)}\"" }.orEmpty()}><head><title>${escape(title)}</title>" +
        (byline?.let { "<meta name=\"author\" content=\"${escape(it)}\">" }.orEmpty()) +
        (url?.takeIf { it.isNotBlank() }?.let { "<meta name=\"description\" content=\"${escape(it)}\">" }.orEmpty()) +
        "</head><body>$head${candidate.html()}</body></html>"
    return Article(title, byline, page, text.length)
}

/** The time cap for one page. */
private const val EXTRACT_SECONDS = 10

/** Under this many characters a page is not an article. */
const val MIN_ARTICLE_CHARS = 200

private fun pageTitle(doc: com.fleeksoft.ksoup.nodes.Document): String {
    val og = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim().orEmpty()
    val h1 = doc.selectFirst("article h1, main h1, h1")?.text()?.trim().orEmpty()
    val tag = doc.title().trim()
    // The <title> usually ends with " | Site name"; the page's own heading wins when the title is that heading plus the site.
    val raw = when {
        og.isNotEmpty() -> og
        h1.isNotEmpty() && (tag.isEmpty() || tag.startsWith(h1, ignoreCase = true) || h1.length >= 12) -> h1
        tag.isNotEmpty() -> tag.split(SEPARATORS).first().trim().ifEmpty { tag }
        else -> h1
    }
    return raw.replace(Regex("\\s+"), " ").take(160).ifEmpty { "Web page" }
}

private fun chooseMain(body: Element): Element {
    body.select("article, [role=main], main").maxByOrNull { it.text().length }?.takeIf { it.text().length >= MIN_ARTICLE_CHARS }?.let { return it }
    val scores = LinkedHashMap<Element, Double>()
    for (p in body.select("p, pre, blockquote")) {
        val text = p.text()
        if (text.length < 25) continue
        val score = 1.0 + text.length / 100.0 + text.count { it == ',' }
        val parent = p.parent() ?: continue
        scores[parent] = (scores[parent] ?: 0.0) + score
        parent.parent()?.let { scores[it] = (scores[it] ?: 0.0) + score / 2 }
    }
    return scores.maxByOrNull { (element, score) -> score * (1 - element.linkDensity().coerceAtMost(0.9)) }?.key ?: body
}

/** Equal as words: case, quotes and spacing do not count (the heading says Alice’s, the title Alice's). */
private fun sameWords(a: String, b: String) = a.filter { it.isLetterOrDigit() }.equals(b.filter { it.isLetterOrDigit() }, ignoreCase = true)

private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
