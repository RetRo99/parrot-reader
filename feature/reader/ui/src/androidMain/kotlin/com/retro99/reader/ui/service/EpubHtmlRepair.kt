package com.retro99.reader.ui.service

import java.io.ByteArrayInputStream
import java.io.StringReader
import java.nio.charset.Charset
import javax.xml.parsers.SAXParserFactory
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Entities
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/**
 * Returns [text] unchanged when Readium can inject into it and WebView can parse it as XHTML;
 * otherwise a lenient rebuild as XHTML; otherwise a small page showing [unreadableMessage].
 */
internal fun makeEpubHtmlRenderable(text: String, charset: Charset, unreadableMessage: String): String {
    val normalized = normalizeEpubHead(text)
    if (isRenderableXhtml(normalized, charset)) return normalized
    val rebuilt = runCatching { rebuildAsXhtml(normalized, charset) }.getOrNull()
    if (rebuilt != null && isRenderableXhtml(rebuilt, charset)) return rebuilt
    return unreadablePage(unreadableMessage, charset)
}

/** Shown in place of a chapter that cannot be made renderable, instead of WebView's error page. */
internal fun unreadablePage(message: String, charset: Charset) =
    xhtml(charset, "<html xmlns=\"$XHTML_NS\"><head><title></title></head><body><p>${Entities.escape(message)}</p></body></html>")

private const val XHTML_NS = "http://www.w3.org/1999/xhtml"

private fun xhtml(charset: Charset, html: String) = "<?xml version=\"1.0\" encoding=\"${charset.name()}\"?>\n<!DOCTYPE html>\n$html"

/** Parses leniently as HTML (jsoup closes and nests tags like a browser) and writes it back as XML. */
private fun rebuildAsXhtml(text: String, charset: Charset): String {
    val document = Jsoup.parse(text)
    document.outputSettings()
        .syntax(Document.OutputSettings.Syntax.xml)
        .escapeMode(Entities.EscapeMode.xhtml)
        .charset(charset)
        .prettyPrint(false)
    val html = document.selectFirst("html")!!
    html.attr("xmlns", XHTML_NS)
    if (!html.hasAttr("xmlns:epub")) html.attr("xmlns:epub", "http://www.idpf.org/2007/ops")
    if (!html.hasAttr("xmlns:xlink")) html.attr("xmlns:xlink", "http://www.w3.org/1999/xlink")
    // An attribute with an undeclared prefix is an XML error; it never matters for display.
    val elements = html.select("*")
    val declared = elements.flatMap { it.attributes().map { a -> a.key } }.filter { it.startsWith("xmlns:") }.map { it.removePrefix("xmlns:") }.toSet() + setOf("xml", "xmlns")
    for (element in elements) element.attributes().removeAll { a -> ':' in a.key && a.key.substringBefore(':') !in declared }
    return xhtml(charset, html.outerHtml())
}

private val namedEntity = Regex("&([A-Za-z][A-Za-z0-9]*);")
private val xmlEntities = setOf("amp", "lt", "gt", "quot", "apos")

/** What Readium's HtmlInjector needs (head, </head>, html, body) and what WebView's strict XHTML parser accepts. */
internal fun isRenderableXhtml(text: String, charset: Charset): Boolean {
    if (!Regex("<head.*?>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).containsMatchIn(text)) return false
    if (listOf("</head>", "<html", "<body").any { !text.contains(it, ignoreCase = true) }) return false
    // WebView resolves HTML named entities only in documents with an XHTML public doctype.
    val doctype = text.substringAfter("<!DOCTYPE", "").substringBefore('>')
    val checked = if (doctype.contains("XHTML", ignoreCase = true)) {
        namedEntity.replace(text) { if (it.groupValues[1] in xmlEntities) it.value else "&#160;" }
    } else text
    return runCatching {
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
        reader.setEntityResolver { _, _ -> InputSource(StringReader("")) } // never fetch a DTD
        reader.contentHandler = DefaultHandler()
        reader.errorHandler = object : DefaultHandler() {
            override fun error(e: org.xml.sax.SAXParseException) = throw e
        }
        reader.parse(InputSource(ByteArrayInputStream(checked.toByteArray(charset))))
    }.isSuccess
}
