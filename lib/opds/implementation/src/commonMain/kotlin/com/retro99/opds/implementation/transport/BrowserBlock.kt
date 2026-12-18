package com.retro99.opds.implementation.transport

import com.retro99.base.network.BROWSER_FETCH_FAILURES

/** What the browser can say about a request that failed, so "blocked" is told from "offline" and "down". */
class BrowserFacts(
    val online: Boolean,
    val crossOrigin: Boolean,
    /** A no-cors request to the same address got an answer: the server is up, so only CORS stood in the way. */
    val answersWithoutCors: Boolean,
)

/**
 * True only for the failure Parrot Connector solves: the browser is online, the address is on another origin,
 * the fetch failed with the browser's opaque network error, and the server does answer a no-cors request.
 * Offline, a server that is down, or any other error is not this.
 */
fun isBlockedByBrowser(failureText: String, facts: BrowserFacts?): Boolean {
    if (facts == null || !facts.online || !facts.crossOrigin || !facts.answersWithoutCors) return false
    val text = failureText.lowercase()
    return BROWSER_FETCH_FAILURES.any { it in text }
}

/** The browser's facts about a failed fetch of [url]; null where there is no browser page (Android, iPhone). */
internal expect suspend fun browserFactsFor(url: String): BrowserFacts?
