package com.retro99.reader.ui.navigator

import com.retro99.server.api.TextAnchor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** How many words after the first character on the page the place keeps to find it again. */
internal const val PLACE_WORDS = 12

/** The words and context the page script looks for to say where the place is on the page (placeRelation). */
internal const val PLACE_QUOTE_WORDS = 8
internal const val PLACE_BEFORE_CHARS = 32

/** Which end of the chapter the page shown is: "first", "last", "only" or "mid". */
internal const val PAGE_EDGE_SCRIPT = "(function(){var e=document.scrollingElement,x=Math.abs(e.scrollLeft),f=x<2,l=x+window.innerWidth>=e.scrollWidth-2;return JSON.stringify(f&&l?'only':f?'first':l?'last':'mid');})()"

/**
 * The place a reflowing reader goes back to, as a Readium locator: the words first on the page
 * and, when known, [cssSelector], the element the page starts in. Where the words repeat (a refrain,
 * near identical paragraphs) Readium's text search lands on the first copy, so the search is
 * made to run inside that element (QA-BUG-0165).
 */
internal fun placeLocatorJson(href: String, type: String, progression: Double?, cssSelector: String?, anchor: TextAnchor): String =
    buildJsonObject {
        put("href", href)
        put("type", type)
        putJsonObject("locations") {
            progression?.let { put("progression", it) }
            cssSelector?.let { put("cssSelector", it) }
        }
        putJsonObject("text") {
            put("before", anchor.before)
            put("highlight", anchor.after.split(" ").take(PLACE_WORDS).joinToString(" "))
        }
    }.toString()

/**
 * Whether [elementText] (the text of the element a place's cssSelector names) holds the [highlight]
 * words. Readium searches for the words inside that element only; a highlight that runs on past its
 * end (a heading followed by the first paragraph: the anchor joins the page's text nodes) is never
 * found, and the jump lands on whatever page the search falls back to (QA-BUG-3497). Spaces are
 * ignored: the anchor joins nodes with one, the page may not.
 */
internal fun selectorHoldsHighlight(elementText: String, highlight: String): Boolean {
    val words = highlight.filterNot { it.isWhitespace() }
    return words.isNotEmpty() && elementText.filterNot { it.isWhitespace() }.contains(words)
}

/** The script that reads the text of the element [cssSelector] names, as JSON `{"text": ...}`; the text is "" when the page has no such element. */
internal fun selectorTextScript(cssSelector: String): String =
    "(function(){var e=document.querySelector(${JsonPrimitive(cssSelector)});return JSON.stringify({text:e?e.textContent:\"\"});})()"

/** The text out of [selectorTextScript]'s result; null when the script did not run or its result does not parse. */
internal fun parseSelectorText(json: String?): String? =
    json?.let { runCatching { Json.parseToJsonElement(it).jsonObject["text"]?.jsonPrimitive?.contentOrNull }.getOrNull() }

/**
 * The cssSelector to save with [anchor]: [selector] only when the element it names ([elementText],
 * read from the page) holds the words the place is searched by. A heading followed by a paragraph
 * gives words that run past the heading, and Readium never finds them inside it (QA-BUG-3542).
 * Without a reading of the element the selector stays as it was.
 */
internal fun selectorForPlace(selector: String?, elementText: String?, anchor: TextAnchor?): String? =
    if (selector == null || elementText == null || anchor == null) selector
    else selector.takeIf { selectorHoldsHighlight(elementText, anchor.after.split(" ").take(PLACE_WORDS).joinToString(" ")) }

/**
 * [locatorJson] without its cssSelector when [elementText] does not hold its highlight: places saved
 * before QA-BUG-3542 was fixed (on the device and in Parrot Cloud) still carry such selectors.
 */
internal fun placeJsonWithoutBadSelector(locatorJson: String, elementText: String?): String {
    val json = runCatching { Json.parseToJsonElement(locatorJson).jsonObject }.getOrNull() ?: return locatorJson
    val locations = json["locations"] as? JsonObject ?: return locatorJson
    if ("cssSelector" !in locations) return locatorJson
    val highlight = (json["text"] as? JsonObject)?.get("highlight")?.jsonPrimitive?.contentOrNull ?: return locatorJson
    if (elementText == null || selectorHoldsHighlight(elementText, highlight)) return locatorJson
    return JsonObject(json + ("locations" to JsonObject(locations - "cssSelector"))).toString()
}
