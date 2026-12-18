package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.PageMark
import com.retro99.reader.ui.reader.saved.MarkSelectors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Where a book-search hit sits in its chapter (QA-BUG-0347). The navigator finds a hit by its text alone and takes the first
 * copy of a repeated paragraph; with the CSS path of the hit's own element (measured by the page script, as for saved
 * highlights: [MarkSelectors]) it looks inside that element.
 */

/** The hit as the page script's mark. Its id names the position too, so a later search never reuses another hit's path. */
internal fun ReaderSearchResult.asMark(): PageMark? = match?.takeIf { it.isNotEmpty() }?.let { quote ->
    PageMark(id = "search-$index@$progression", href = href, mediaType = type, quote = quote, before = before, after = after,
        progression = progression, tappable = true)
}

/** The hit's locator with the element's path, or the hit itself when there is none (or the locator is not an object). */
internal fun ReaderSearchResult.withSelector(selector: String?): ReaderSearchResult {
    if (selector == null) return this
    val locator = runCatching { Json.parseToJsonElement(locatorJson).jsonObject }.getOrNull() ?: return this
    val locations = locator["locations"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: JsonObject(emptyMap())
    val patched = JsonObject(locator + ("locations" to JsonObject(locations + ("cssSelector" to JsonPrimitive(selector)))))
    return copy(locatorJson = patched.toString())
}

/** The hits with the paths found so far. */
internal fun List<ReaderSearchResult>.withSelectors(selectors: MarkSelectors): List<ReaderSearchResult> {
    val paths = selectors.apply(mapNotNull { it.asMark() }).associate { it.id to it.cssSelector }
    return map { hit -> hit.asMark()?.let { withPath -> hit.withSelector(paths[withPath.id]) } ?: hit }
}
