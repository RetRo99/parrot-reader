package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ReadAloudChunk
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

private const val CHUNK_CONTEXT_CHARS = 32

/**
 * The part of its element [sentence] is, when the element is read in several parts; null
 * for a sentence read whole (RA-23).
 */
internal fun readAloudChunkOf(chapter: List<TtsSentence>, sentence: TtsSentence): ReadAloudChunk? {
    val parts = chapter.filter { part -> part.elementId == sentence.elementId }
    if (parts.size < 2) return null
    val total = parts.sumOf { part -> part.text.length }.coerceAtLeast(1).toDouble()
    val earlier = parts.takeWhile { part -> part.index != sentence.index }
    val later = parts.dropWhile { part -> part.index != sentence.index }.drop(1)
    val before = earlier.sumOf { part -> part.text.length }
    return ReadAloudChunk(
        // Only the page's own text can be found on the page: without it the element is lit whole.
        text = sentence.rawText,
        start = before / total,
        end = (before + sentence.text.length) / total,
        before = earlier.joinToString(" ") { part -> part.rawText ?: part.text }.takeLast(CHUNK_CONTEXT_CHARS),
        after = later.joinToString(" ") { part -> part.rawText ?: part.text }.take(CHUNK_CONTEXT_CHARS),
    )
}

/**
 * Where this part lies in its element's page text [elementText] (the element's textContent),
 * first to last character; null when it cannot be told, and then the whole element is lit
 * (RA-59). White space may differ; anything else must match. A part found more than once is
 * told apart by [ReadAloudChunk.before] and [ReadAloudChunk.after].
 */
internal fun ReadAloudChunk.rangeIn(elementText: String): IntRange? {
    val wanted = text?.collapseSpaces()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // The element text with white space collapsed, and each of its characters' offsets in the original.
    val page = StringBuilder()
    val offsets = ArrayList<Int>(elementText.length)
    elementText.forEachIndexed { at, c ->
        if (!c.isWhitespace()) {
            page.append(c)
            offsets.add(at)
        } else if (page.isNotEmpty() && page.last() != ' ') {
            page.append(' ')
            offsets.add(at)
        }
    }
    val hits = buildList {
        var at = page.indexOf(wanted)
        while (at >= 0) {
            add(at)
            at = page.indexOf(wanted, at + 1)
        }
    }
    val before = before.collapseSpaces().trim()
    val after = after.collapseSpaces().trim()
    val hit = hits.singleOrNull() ?: hits.filter { at ->
        page.substring(0, at).trimEnd().endsWith(before) && page.substring(at + wanted.length).trimStart().startsWith(after)
    }.singleOrNull() ?: return null
    return offsets[hit]..offsets[hit + wanted.length - 1]
}

private fun String.collapseSpaces(): String = replace(Regex("\\s+"), " ")

/** A page script whose value is the textContent of element [id] as JSON, or "null" without one. */
internal fun elementTextScript(id: String): String =
    "(function(){var e=document.getElementById(${JsonPrimitive(id)});return JSON.stringify(e?e.textContent:null);})()"

/** The answer of [elementTextScript]: the element's text, or null. */
internal fun parseElementText(raw: String?): String? =
    raw?.let { runCatching { Json.decodeFromString<String?>(it) }.getOrNull() }
