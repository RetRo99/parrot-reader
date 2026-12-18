@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.opds.implementation.transport

import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.js.JsBoolean
import kotlin.js.toBoolean
import kotlinx.coroutines.await

private fun jsOnline(): Boolean = js("navigator.onLine !== false")
private fun jsCrossOrigin(url: String): Boolean = js("(() => { try { return new URL(url, location.href).origin !== location.origin; } catch (_) { return false; } })()")
// A no-cors request is opaque but succeeds when the server answers, whatever its CORS headers; it fails when the server is down.
private fun jsAnswersWithoutCors(url: String): Promise<JsBoolean> = js(
    """(async () => { const c = new AbortController(); const t = setTimeout(() => c.abort(), 5000);
        try { await fetch(url, { mode: "no-cors", signal: c.signal, cache: "no-store" }); return true; } catch (_) { return false; } finally { clearTimeout(t); } })()""",
)

internal actual suspend fun browserFactsFor(url: String): BrowserFacts? {
    val online = jsOnline()
    val cross = jsCrossOrigin(url)
    if (!online || !cross) return BrowserFacts(online, cross, answersWithoutCors = false)
    return BrowserFacts(online, cross, jsAnswersWithoutCors(url).await<JsBoolean>().toBoolean())
}
