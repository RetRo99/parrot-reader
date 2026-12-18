@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.snapshots.SnapshotMutableState
import androidx.compose.runtime.structuralEqualityPolicy
import com.retro99.home.ui.navigation.HomeTab
import com.retro99.home.ui.navigation.homeTabFromSavedName
import kotlinx.coroutines.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.js.Promise

// What a reload brings back, as Android's saved instance state does when an activity is made
// again: the app's saveable state (open tab, each tab's back stack, scroll places...), kept in
// sessionStorage. That lives as long as the tab, so a new tab or a new start has none and starts
// like Android after the app was closed.

private fun jsBuildStamp(): Promise<JsString> = js(
    """fetch("parrot.js", { method: "HEAD", cache: "no-store" })
        .then((r) => r.headers.get("etag") || r.headers.get("last-modified") || "", () => "")""",
)
private fun jsReadKept(): String? = js("(() => { try { return sessionStorage.getItem('parrot-saved-state'); } catch (_) { return null; } })()")
private fun jsWriteKept(text: String) {
    js("(() => { try { sessionStorage.setItem('parrot-saved-state', text); } catch (e) { console.warn('PARROTWEB screen not kept: ' + e); } })()")
}
private fun jsForgetKept() { js("(() => { try { sessionStorage.removeItem('parrot-saved-state'); } catch (_) {} })()") }
private fun jsOnLeave(save: () -> Unit) {
    js("(addEventListener('pagehide', () => save()), document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') save(); }))")
}

/**
 * The registry to give App(): it holds what the last page of this tab saved, and saves again
 * whenever the page is hidden or left. With [reset] nothing is brought back.
 */
suspend fun keptStateRegistry(reset: Boolean): SaveableStateRegistry {
    if (reset) jsForgetKept()
    val build = jsBuildStamp().await<JsString>().toString()
    val restored = try {
        decodeKept(jsReadKept(), build)
    } catch (e: Exception) {
        println("PARROTWEB kept screen unreadable: ${e.message}")
        null
    }
    // Every value is accepted: a refusal would throw from rememberSaveable. What cannot be written
    // as text is left out when saving instead.
    val registry = SaveableStateRegistry(restored) { true }
    jsOnLeave { jsWriteKept(encodeKept(registry.performSave(), build)) }
    return registry
}

/** [values] as text for [build]. */
internal fun encodeKept(values: Map<String, List<Any?>>, build: String): String =
    JsonObject(mapOf("build" to JsonPrimitive(build), "values" to (encode(values) ?: JsonNull))).toString()

/** The values kept by [encodeKept], or null when none were kept or another bundle kept them. */
@Suppress("UNCHECKED_CAST")
internal fun decodeKept(text: String?, build: String): Map<String, List<Any?>>? {
    if (text == null) return null
    val kept = Json.parseToJsonElement(text).jsonObject
    // Composite keys can move between builds; a value restored under another key's type would throw.
    if (kept["build"]?.jsonPrimitive?.content != build) return null
    return decode(kept.getValue("values")) as? Map<String, List<Any?>>
}

// shortcut: kept are the types the navigation and common Compose state use. Anything else (other
// enums, SavedState, custom classes) is left out and starts fresh after a reload; add a type here
// when a screen needs it. A map entry that cannot be written is dropped, a list fails as a whole.
private fun encode(value: Any?): JsonElement? = when (value) {
    null -> JsonNull
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Int -> tagged("i", JsonPrimitive(value))
    is Long -> tagged("l", JsonPrimitive(value.toString()))
    is Float -> tagged("f", JsonPrimitive(value))
    is Double -> tagged("d", JsonPrimitive(value))
    is HomeTab -> tagged("tab", JsonPrimitive(value.name))
    is SnapshotMutableState<*> -> policyName(value.policy)?.let { policy ->
        encode(value.value)?.let { JsonObject(mapOf("state" to it, "policy" to JsonPrimitive(policy))) }
    }
    is Pair<*, *> -> {
        val first = encode(value.first)
        val second = encode(value.second)
        if (first != null && second != null) tagged("pair", JsonArray(listOf(first, second))) else null
    }
    is List<*> -> value.map { encode(it) ?: return null }.let(::JsonArray)
    is Map<*, *> -> tagged(
        "map",
        JsonArray(
            value.mapNotNull { (key, item) ->
                val k = encode(key) ?: return@mapNotNull null
                val v = encode(item) ?: return@mapNotNull null
                JsonArray(listOf(k, v))
            },
        ),
    )
    else -> null
}

private fun tagged(tag: String, value: JsonElement) = JsonObject(mapOf(tag to value))

private fun policyName(policy: SnapshotMutationPolicy<*>): String? = when {
    policy === structuralEqualityPolicy<Any?>() -> "structural"
    policy === referentialEqualityPolicy<Any?>() -> "referential"
    policy === neverEqualPolicy<Any?>() -> "never"
    else -> null
}

private fun decode(element: JsonElement): Any? = when (element) {
    JsonNull -> null
    is JsonPrimitive -> if (element.isString) element.content else element.booleanOrNull
    is JsonArray -> element.mapTo(mutableListOf()) { decode(it) }
    is JsonObject -> {
        val (tag, value) = element.entries.first()
        when {
            "state" in element -> {
                val policy: SnapshotMutationPolicy<Any?> = when (element.getValue("policy").jsonPrimitive.content) {
                    "referential" -> referentialEqualityPolicy()
                    "never" -> neverEqualPolicy()
                    else -> structuralEqualityPolicy()
                }
                mutableStateOf(decode(element.getValue("state")), policy)
            }
            tag == "i" -> value.jsonPrimitive.int
            tag == "l" -> value.jsonPrimitive.content.toLong()
            tag == "f" -> value.jsonPrimitive.float
            tag == "d" -> value.jsonPrimitive.double
            tag == "tab" -> homeTabFromSavedName(value.jsonPrimitive.content)
            tag == "pair" -> value.jsonArray.let { Pair(decode(it[0]), decode(it[1])) }
            tag == "map" -> value.jsonArray.associateTo(mutableMapOf()) { entry ->
                entry.jsonArray.let { decode(it[0]) to decode(it[1]) }
            }
            else -> error("unknown kept value: $tag")
        }
    }
}

/** Self-check of the codec, run at each start (cheap): a failure is one line in the console. */
internal fun checkKeptCodec() {
    val values: Map<String, List<Any?>> = mapOf(
        "a" to listOf("text", 3, 4L, 1.5f, 2.5, true, null, HomeTab.You),
        "b" to listOf(mutableStateOf(HomeTab.Library), mutableStateOf(7, referentialEqualityPolicy())),
        "c" to listOf(mapOf(Pair("Home", "class Home") to mapOf("k" to listOf(listOf(1, 2))))),
        "dropped" to listOf(Any()),
    )
    val back = decodeKept(encodeKept(values, "x"), "x")
    val problems = buildList {
        if (back == null) { add("nothing back"); return@buildList }
        if (back["a"] != values["a"]) add("plain values: ${back["a"]}")
        val states = back["b"].orEmpty().map { (it as SnapshotMutableState<*>).value }
        if (states != listOf(HomeTab.Library, 7)) add("states: $states")
        if ((back["b"]?.get(1) as? SnapshotMutableState<*>)?.policy !== referentialEqualityPolicy<Any?>()) add("policy")
        if (back["c"] != values["c"]) add("nested map: ${back["c"]}")
        if ("dropped" in back) add("an unknown type was kept")
        if (decodeKept(encodeKept(values, "x"), "y") != null) add("another build was accepted")
    }
    if (problems.isNotEmpty()) println("PARROTWEB kept-screen self-check FAILED: $problems")
}
