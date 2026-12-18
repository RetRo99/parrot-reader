package com.retro99.reader.ui.service

import com.retro99.reader.ui.navigator.numericHtmlEntities
import java.nio.charset.Charset

private val XML_DECLARATION_ENCODING = Regex("""^\s*<\?xml\s[^>]*?encoding\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

/**
 * A chapter's bytes with [normalizeEpubHead] applied, as UTF-8 declared as UTF-8 when it came in another charset
 * (Readium 3.4.0's injectHtml reads every chapter as UTF-8); the original bytes when nothing changes or anything fails.
 */
internal fun normalizeEpubChapter(
    bytes: ByteArray,
    unreadableMessage: String = "",
    onRebuilt: () -> Unit = {},
): ByteArray = try {
    val charset = epubChapterCharset(bytes)
    val text = bytes.toString(charset)
    // HTML entity names become numeric references: the WebView parses chapters as XML.
    val entitiesFixed = numericHtmlEntities(text).let { if (charset != Charsets.UTF_8) declaredUtf8(it.removePrefix("\ufeff")) else it }
    val normalized = makeEpubHtmlRenderable(entitiesFixed, Charsets.UTF_8, unreadableMessage)
    if (normalized != normalizeEpubHead(entitiesFixed)) onRebuilt()
    // The chapter's own direction rides along as a style: Readium forces the book's on every chapter.
    val spacersDropped = capFixedMinWidths(withChapterDirection(dropTrailingSpacers(normalized)))
    if (charset == Charsets.UTF_8 && spacersDropped == text) bytes else spacersDropped.toByteArray()
} catch (e: Exception) {
    // Readium 3.4.0's TransformingResource passes anything thrown here on to the WebView.
    bytes
}

private fun declaredUtf8(text: String): String {
    val name = XML_DECLARATION_ENCODING.find(text)?.groups?.get(1) ?: return text
    return text.replaceRange(name.range, "UTF-8")
}

/** The byte-order mark, else the leading XML declaration's encoding, else UTF-8 (also for a name Java does not know). */
internal fun epubChapterCharset(bytes: ByteArray): Charset {
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return Charsets.UTF_16BE
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return Charsets.UTF_16LE
    val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.ISO_8859_1)
    val name = XML_DECLARATION_ENCODING.find(head)?.groupValues?.get(1) ?: return Charsets.UTF_8
    return runCatching { Charset.forName(name) }.getOrNull() ?: Charsets.UTF_8
}

/** Converts only a real, self-closing head start tag; otherwise preserves the text exactly. */
internal fun normalizeEpubHead(text: String): String {
    var index = 0
    var bodyStart = -1
    var foundHead = false
    while (index < text.length) {
        val start = text.indexOf('<', index)
        if (start < 0) break
        if (text.startsWith("<!--", start)) {
            index = (text.indexOf("-->", start + 4).takeIf { it >= 0 } ?: text.length - 3) + 3
            continue
        }
        val nameStart = start + 1
        if (nameStart >= text.length || text[nameStart] == '/' || text[nameStart] == '!' || text[nameStart] == '?') {
            index = nameStart + 1
            continue
        }
        var nameEnd = nameStart
        while (nameEnd < text.length && (text[nameEnd].isLetterOrDigit() || text[nameEnd] == ':' || text[nameEnd] == '-')) nameEnd++
        val name = text.substring(nameStart, nameEnd)
        if (!name.equals("head", true) && !name.equals("body", true)) {
            index = nameEnd.coerceAtLeast(start + 1)
            continue
        }
        var end = nameEnd
        var quote: Char? = null
        while (end < text.length) {
            val c = text[end]
            if (quote != null) { if (c == quote) quote = null }
            else if (c == '\'' || c == '"') quote = c
            else if (c == '>') break
            end++
        }
        if (end == text.length) break
        if (name.equals("body", true)) { bodyStart = start; break }
        foundHead = true
        var marker = end - 1
        while (marker > nameEnd && text[marker].isWhitespace()) marker--
        if (text[marker] == '/') return text.substring(0, marker) + text.substring(marker + 1, end + 1) + "</${name}>" + text.substring(end + 1)
        index = end + 1
    }
    return if (foundHead) text
    else if (bodyStart >= 0) text.substring(0, bodyStart) + "<head></head>" + text.substring(bodyStart)
    else text
}

// Empty div, p, span or br elements with no attribute but style (the Gutenberg spacer) right
// before the body's end. Any other attribute (id, name, class, epub:type, role, data-*) stays.
private const val STYLE_ONLY = """(?:\s+style\s*=\s*(?:"[^"]*"|'[^']*'))?\s*"""
private val TRAILING_SPACERS = Regex(
    """(?:\s*(?:<br$STYLE_ONLY/?>|<(div|p|span)$STYLE_ONLY(?:/>|>\s*</\1\s*>)))+(?=\s*</body\s*>)""",
    RegexOption.IGNORE_CASE,
)
private val BODY_START = Regex("""<body\b[^>]*>""", RegexOption.IGNORE_CASE)

/**
 * [text] without the empty spacers at its end. Paginated, a spacer's margin after text that just
 * fills a page starts a page of its own, so the chapter ended on a blank page (Gutenberg 7256).
 * A body of spacers alone is left as it is.
 */
internal fun dropTrailingSpacers(text: String): String {
    val spacers = TRAILING_SPACERS.find(text) ?: return text
    val bodyStart = BODY_START.find(text)?.range?.last ?: -1
    if (bodyStart < spacers.range.first && text.substring(bodyStart + 1, spacers.range.first).isBlank()) return text
    return text.removeRange(spacers.range)
}
