package com.retro99.epub.api

/** One element step of a KOReader (CREngine) XPointer: a lower-case tag name and its 1-based index among same-name siblings, null when written without one. */
data class KoStep(val name: String, val index: Int? = null)

/**
 * A KOReader EPUB position, `/body/DocFragment[N]/body/div/p[3]/text()[2].45`. Parsed from either
 * serialisation (`[1]` written out everywhere, or omitted wherever the element has no same-name
 * sibling); [toString] writes exactly what the fields hold, so the builder decides what to omit.
 */
data class KoXPointer(
    /** The DocFragment (spine item) number, 1-based; null when the pointer wrote none, as KOReader does for a single-item book. */
    val fragment: Int?,
    /** The elements below the fragment's `body`. */
    val elements: List<KoStep> = emptyList(),
    /** The `text()` step: null when the pointer has none; its index is null when written as `text()`. */
    val text: KoText? = null,
    /** The `.O` offset, in Unicode code points inside the text node (or an element's start for `.0`). */
    val offset: Int? = null,
    /** False for the `/body/DocFragment[N].0` form, which has no `body` step. */
    val hasBody: Boolean = true,
) {
    override fun toString(): String = buildString {
        append("/body/DocFragment")
        fragment?.let { append('[').append(it).append(']') }
        if (hasBody) append("/body")
        elements.forEach { step ->
            append('/').append(step.name)
            step.index?.let { append('[').append(it).append(']') }
        }
        text?.let { step ->
            append("/text()")
            step.index?.let { append('[').append(it).append(']') }
        }
        offset?.let { append('.').append(it) }
    }
}

/** A `text()` step: the [index]-th text-node child, null when written without an index. */
data class KoText(val index: Int? = null)

/** Parses a KOReader EPUB XPointer; null when [value] is not one. */
fun parseKoXPointer(value: String): KoXPointer? = KoXPointerParser.parse(value)

private object KoXPointerParser {
    fun parse(value: String): KoXPointer? {
        var path = value.trim()
        var offset: Int? = null
        val dot = path.lastIndexOf('.')
        if (dot > path.lastIndexOf('/') && dot >= 0) {
            offset = path.substring(dot + 1).toIntOrNull()?.takeIf { it >= 0 } ?: return null
            path = path.substring(0, dot)
        }
        if (!path.startsWith("/")) return null
        val segments = path.substring(1).split('/')
        if (segments.size < 2) return null
        val body = segment(segments[0]) ?: return null
        if (body.first != "body" || body.second.let { it != null && it != 1 }) return null
        val fragmentStep = segment(segments[1]) ?: return null
        if (fragmentStep.first != "DocFragment") return null
        var at = 2
        var hasBody = false
        if (at < segments.size) {
            val inner = segment(segments[at]) ?: return null
            if (inner.first == "body") {
                if (inner.second.let { it != null && it != 1 }) return null
                hasBody = true
                at++
            }
        }
        if (!hasBody && at < segments.size) return null
        val elements = mutableListOf<KoStep>()
        var text: KoText? = null
        while (at < segments.size) {
            val step = segment(segments[at]) ?: return null
            if (text != null) return null
            if (step.first == "text()") text = KoText(step.second) else elements += KoStep(step.first, step.second)
            at++
        }
        return KoXPointer(fragmentStep.second, elements, text, offset, hasBody)
    }

    /** `name` or `name[k]` as name and index; null when malformed. Names are lower-cased except DocFragment. */
    private fun segment(value: String): Pair<String, Int?>? {
        val open = value.indexOf('[')
        val name = if (open < 0) value else value.substring(0, open)
        if (!validName(name)) return null
        if (open < 0) return name.normalised() to null
        if (!value.endsWith("]")) return null
        val index = value.substring(open + 1, value.length - 1).toIntOrNull()?.takeIf { it >= 1 } ?: return null
        return name.normalised() to index
    }

    private fun String.normalised(): String = if (this == "DocFragment" || this == "text()") this else lowercase()

    private fun validName(name: String): Boolean {
        if (name == "text()") return true
        if (name.isEmpty() || !(name[0].isLetter() || name[0] == '_')) return false
        return name.all { char -> char.isLetterOrDigit() || char == '_' || char == '-' || char == ':' }
    }
}
