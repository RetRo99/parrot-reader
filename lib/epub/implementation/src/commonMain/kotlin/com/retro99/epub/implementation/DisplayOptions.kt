package com.retro99.epub.implementation

/**
 * Readium 3.4.0's `EpubParser.parseDisplayOptions` on one display-options file: the `option`s of
 * the root's first `platform` child (no namespace), by `name`, the last of a name winning, each its
 * text before its first child element, untrimmed (an option with no text is left out). Null when
 * [xml] is not well-formed XML, which is when Readium tries the next file.
 */
internal fun displayOptionsOf(file: String): Map<String, String>? {
    // Readium's parser skips a UTF-8 byte order mark; decodeToString keeps it.
    val xml = file.removePrefix("\uFEFF")
    val options = LinkedHashMap<String, String>()
    // Each open element: its name and its default namespace.
    val open = ArrayDeque<Pair<String, String>>()
    var roots = 0
    var platformSeen = false
    var platformDepth = -1
    var optionName: String? = null
    var optionDepth = -1
    var optionText: StringBuilder? = null
    var optionTextEnded = false
    var index = 0

    fun text(raw: String): Boolean {
        if (open.isEmpty()) return raw.isBlank()
        if (open.size == optionDepth && !optionTextEnded) optionText?.append(raw)
        return true
    }

    while (index < xml.length) {
        val tagStart = xml.indexOf('<', index)
        if (tagStart < 0) {
            if (!text(decodeXmlEntities(xml.substring(index)) ?: return null)) return null
            break
        }
        if (tagStart > index && !text(decodeXmlEntities(xml.substring(index, tagStart)) ?: return null)) return null
        when {
            xml.startsWith("<!--", tagStart) -> index = xml.indexOf("-->", tagStart + 4).takeIf { it >= 0 }?.plus(3) ?: return null
            xml.startsWith("<![CDATA[", tagStart) -> {
                val end = xml.indexOf("]]>", tagStart + 9).takeIf { it >= 0 } ?: return null
                if (open.isEmpty()) return null
                text(xml.substring(tagStart + 9, end))
                index = end + 3
            }
            xml.startsWith("<?", tagStart) -> index = xml.indexOf("?>", tagStart + 2).takeIf { it >= 0 }?.plus(2) ?: return null
            xml.startsWith("<!", tagStart) -> {
                if (open.isNotEmpty() || roots > 0) return null
                index = xml.indexOf('>', tagStart + 2).takeIf { it >= 0 }?.plus(1) ?: return null
            }
            xml.startsWith("</", tagStart) -> {
                val end = xml.indexOf('>', tagStart + 2).takeIf { it >= 0 } ?: return null
                val name = xml.substring(tagStart + 2, end).trimEnd()
                if (open.removeLastOrNull()?.first != name) return null
                if (open.size + 1 == optionDepth) {
                    val value = optionText?.toString().orEmpty()
                    if (optionName != null && value.isNotEmpty()) options[optionName!!] = value
                    optionDepth = -1
                    optionText = null
                }
                if (open.size + 1 == platformDepth) platformDepth = -1
                index = end + 1
            }
            else -> {
                val end = tagEnd(xml, tagStart + 1).takeIf { it >= 0 } ?: return null
                val tag = parseXmlTag(xml.substring(tagStart + 1, end)) ?: return null
                if (open.isEmpty() && roots++ > 0) return null
                // Readium's `text` is the first child only when that is text: a child element ends it.
                if (open.size == optionDepth) optionTextEnded = true
                // A prefix marks only its own element: children keep the default namespace.
                val inherited = tag.attributes["xmlns"] ?: open.lastOrNull()?.second ?: ""
                val namespace = if (':' in tag.name) ":" else inherited
                open.addLast(tag.name to inherited)
                val depth = open.size
                val plain = namespace.isEmpty()
                if (depth == 2 && plain && tag.name == "platform" && !platformSeen) {
                    platformSeen = true
                    platformDepth = 2
                } else if (depth == 3 && platformDepth == 2 && plain && tag.name == "option") {
                    optionName = tag.attributes["name"]
                    optionDepth = 3
                    optionText = StringBuilder()
                    optionTextEnded = false
                }
                if (tag.selfClosing) {
                    open.removeLast()
                    if (depth == optionDepth) {
                        optionDepth = -1
                        optionText = null
                    }
                    if (depth == platformDepth) platformDepth = -1
                }
                index = end + 1
            }
        }
    }
    return options.takeIf { roots == 1 && open.isEmpty() }
}

private class XmlTag(val name: String, val attributes: Map<String, String>, val selfClosing: Boolean)

private val xmlName = Regex("""[A-Za-z_:][\w.:-]*""")
private val xmlAttribute = Regex("""\s+([A-Za-z_:][\w.:-]*)\s*=\s*("[^"<]*"|'[^'<]*')""")

/** A start tag's body, strictly: a name, quoted attributes each once, maybe `/`. Null otherwise. */
private fun parseXmlTag(body: String): XmlTag? {
    val selfClosing = body.endsWith("/")
    val inner = if (selfClosing) body.dropLast(1) else body
    val name = xmlName.matchAt(inner, 0)?.value ?: return null
    val attributes = LinkedHashMap<String, String>()
    var at = name.length
    while (at < inner.length) {
        val match = xmlAttribute.matchAt(inner, at)
        if (match == null) {
            if (inner.substring(at).isBlank()) break
            return null
        }
        val key = match.groupValues[1]
        if (key in attributes) return null
        attributes[key] = decodeXmlEntities(match.groupValues[2].let { it.substring(1, it.length - 1) }) ?: return null
        at = match.range.last + 1
    }
    return XmlTag(name, attributes, selfClosing)
}

/** The index of the '>' closing a tag, skipping quoted attribute values. */
private fun tagEnd(content: String, from: Int): Int {
    var quote: Char? = null
    for (index in from until content.length) {
        val char = content[index]
        when {
            quote != null -> if (char == quote) quote = null
            char == '"' || char == '\'' -> quote = char
            char == '>' -> return index
        }
    }
    return -1
}

/** XML's five entities and character references only; null for any other `&`, as a parser rejects it. */
private fun decodeXmlEntities(text: String): String? {
    if ('&' !in text) return text
    val result = StringBuilder(text.length)
    var index = 0
    while (index < text.length) {
        val char = text[index]
        if (char != '&') {
            result.append(char)
            index++
            continue
        }
        val end = text.indexOf(';', index + 1).takeIf { it > index } ?: return null
        val entity = text.substring(index + 1, end)
        val decoded = when {
            entity == "amp" -> "&"
            entity == "lt" -> "<"
            entity == "gt" -> ">"
            entity == "quot" -> "\""
            entity == "apos" -> "'"
            entity.startsWith("#x") -> entity.substring(2).toIntOrNull(16)?.let(::codePoint)
            entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.let(::codePoint)
            else -> null
        } ?: return null
        result.append(decoded)
        index = end + 1
    }
    return result.toString()
}

private fun codePoint(code: Int): String? = when {
    code <= 0 || code > 0x10FFFF -> null
    code < 0x10000 -> code.toChar().toString()
    else -> (code - 0x10000).let { offset ->
        charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
    }
}
