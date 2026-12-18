package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The sentence read aloud starts at after a move to a chapter. A chapter that is a whole file
 * starts at its first sentence. A contents entry with an anchor ("part1.xhtml#chapter3", the
 * usual Project Gutenberg layout of several chapters per file) starts at the first sentence
 * from its anchor on, so the end of the chapter before it is not read again.
 *
 * @param firstSentenceFrom the id of the first sentence at or after the anchor, or null.
 * @param fallback where to start when the anchor cannot be placed: the first sentence on screen.
 */
internal suspend fun chapterJumpStartIndex(
    chapterHref: String,
    sentences: List<TtsSentence>,
    firstSentenceFrom: suspend (anchorId: String) -> String?,
    fallback: suspend () -> Int,
): Int {
    val anchor = chapterHref.substringAfter('#', "")
    if (anchor.isEmpty()) return 0
    val id = firstSentenceFrom(anchor) ?: return fallback()
    return sentences.indexOfFirst { sentence -> sentence.elementId == id }.takeIf { it >= 0 } ?: fallback()
}

/**
 * toc-fallback: a page-script function that finds an anchor's element. Chapters Parrot found in
 * a title paragraph without an id name it "parrot-toc-<tag>-<n>": the n-th <tag> of the page.
 */
internal const val FIND_ANCHOR_JS =
    "function(id) { const el = document.getElementById(id); if (el) return el; " +
        "const m = /^parrot-toc-([a-z0-9]+)-([0-9]+)${'$'}/.exec(id); " +
        "return m ? (document.getElementsByTagName(m[1])[Number(m[2])] || null) : null; }"

/** Page script: the id of the first sentence element at or after the element [anchorId], or null. */
internal fun firstSentenceFromAnchorScript(anchorId: String, onlyTouchingAnchor: Boolean = false): String = """
    (function() {
        const anchor = ($FIND_ANCHOR_JS)(${JsonPrimitive(anchorId)});
        if (!anchor) return null;
        const sentences = document.querySelectorAll('.parrot-sentence, [id*=".xhtml-sentence"]');
        for (const el of sentences) {
            if (!el.id) continue;
            if (el === anchor || el.contains(anchor) || anchor.contains(el)${if (onlyTouchingAnchor) "" else
                " || (anchor.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING)"}) return el.id;
        }
        return null;
    })()
""".trimIndent()

/**
 * The narration fragment a move to [chapterHref] plays from: the first narrated sentence from
 * its anchor on, or "" (the file's first narrated sentence) for a whole-file chapter or an
 * anchor that cannot be placed.
 */
internal suspend fun narrationChapterStartFragment(
    chapterHref: String,
    firstSentenceFrom: suspend (anchorId: String) -> String?,
): String {
    val anchor = chapterHref.substringAfter('#', "")
    if (anchor.isEmpty()) return ""
    return firstSentenceFrom(anchor) ?: ""
}

/** The id of the first sentence at or after the element [anchorId] in the current page, or null. */
internal suspend fun BookController.firstSentenceFromAnchor(anchorId: String): String? =
    runPageScript(firstSentenceFromAnchorScript(anchorId))
        ?.trim()?.removeSurrounding("\"")?.takeUnless { id -> id.isBlank() || id == "null" }

/**
 * Page script (RA-50): for each anchor id found in the page, the progression of the page that
 * holds it, as the reader reports a page's progression (the scroll offset over the scroll
 * size). Missing ids are left out. Right-to-left or vertical-writing pages answer null, so the
 * reader keeps the even spread there (the formula below is for left-to-right pages).
 */
internal fun anchorPageStartsScript(anchorIds: List<String>, pagedOnly: Boolean = false): String = """
    (function() {
        const ids = ${JsonArray(anchorIds.map(::JsonPrimitive))};
        const se = document.scrollingElement;
        if (!se) return null;
        const paged = se.scrollWidth > se.clientWidth + 1;${if (pagedOnly) "\n        if (!paged) return null;" else ""}
        const style = getComputedStyle(document.body || document.documentElement);
        if (paged && (style.direction === 'rtl' || style.writingMode.startsWith('vertical'))) return null;
        const out = {};
        const findAnchor = $FIND_ANCHOR_JS;
        for (const id of ids) {
            const el = findAnchor(id);
            if (!el) continue;
            const r = el.getBoundingClientRect();
            if (paged) {
                const x = r.left + se.scrollLeft;
                out[id] = Math.floor((x + 1) / se.clientWidth) * se.clientWidth / se.scrollWidth;
            } else {
                out[id] = se.scrollHeight > 0 ? (r.top + se.scrollTop) / se.scrollHeight : 0;
            }
        }
        return JSON.stringify(out);
    })()
""".trimIndent()

/** Where each of [anchorIds] starts in the current page, by [anchorPageStartsScript]; null when the page cannot say. */
internal suspend fun BookController.anchorPageStarts(anchorIds: List<String>): Map<String, Double>? =
    parseAnchorPageStarts(runPageScript(anchorPageStartsScript(anchorIds)))

/** The script's answer, quoted once more by a WebView that returns strings as JSON. */
internal fun parseAnchorPageStarts(raw: String?): Map<String, Double>? = runCatching {
    var text = raw?.trim()?.takeUnless { it.isEmpty() || it == "null" } ?: return null
    if (text.startsWith('"')) text = Json.decodeFromString<String>(text)
    Json.parseToJsonElement(text).let { it as JsonObject }
        .mapValues { (_, value) -> (value as JsonPrimitive).content.toDouble() }
}.getOrNull()
