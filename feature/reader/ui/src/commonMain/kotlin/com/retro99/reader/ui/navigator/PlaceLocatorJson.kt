package com.retro99.reader.ui.navigator

import com.retro99.server.api.TextAnchor
import kotlinx.serialization.json.buildJsonObject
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
