package com.retro99.base.ui.translate

import kotlin.js.JsString
import kotlin.js.Promise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await

private fun jsAvailable(): Boolean = js("globalThis.parrotShell.translator.available()")
private fun jsState(from: String, to: String): Promise<JsString> = js("globalThis.parrotShell.translator.state(from, to)")
private fun jsDownload(from: String, to: String): Promise<JsString> = js("globalThis.parrotShell.translator.download(from, to)")
private fun jsTranslate(text: String, from: String, to: String): Promise<JsString> = js("globalThis.parrotShell.translator.translate(text, from, to)")

/**
 * Sentence translation with the browser's on-device Translator API (Chrome 138 and later; shell.js).
 * Where the browser has none, [available] is false and language mode stays hidden. Download the
 * active direction. If the browser cannot translate a pair directly, try the existing route through English.
 */
class BrowserSentenceTranslator : SentenceTranslator {
    override val available: Boolean get() = runCatching { jsAvailable() }.getOrDefault(false)

    // shortcut: the languages Parrot offers, not the browser's own list; an unsupported pair is reported when its download is asked for.
    override fun supports(language: String) = LanguageModeTargets.any { it.first == language.substringBefore('-').lowercase() }

    // Chrome does not say how big a language is; it is a few tens of MB.
    override fun modelSizeMb(language: String): Int? = if (language.substringBefore('-').equals("en", true)) 0 else APPROX_MB

    private fun pairs(language: String) = listOf("en" to language, language to "en")

    override suspend fun downloaded(): Set<String> {
        if (!available) return emptySet()
        val languages = LanguageModeTargets.map { it.first }.filter { it != "en" }
        return buildSet {
            for (language in languages) {
                if (pairs(language).any { (from, to) -> hop(from, to).state == "available" }) add(language)
            }
            // Direct pairs can be ready without either English direction. Only check offered languages
            // and skip pairs that could not add another language to the inventory.
            for (from in languages) {
                for (to in languages) {
                    if (from == to || (contains(from) && contains(to))) continue
                    if (hop(from, to).state == "available") {
                        add(from)
                        add(to)
                    }
                }
            }
        }
    }

    override suspend fun download(language: String): TranslationFailure? {
        val base = language.substringBefore('-').lowercase()
        for ((a, b) in pairs(base)) {
            downloadPair(a, b)?.let { return it }
        }
        return null
    }

    private suspend fun downloadPair(from: String, to: String): TranslationFailure? {
        val outcome = try {
            jsDownload(from, to).await<JsString>().toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            "failed"
        }
        return when (outcome) {
            "ok" -> null
            "offline" -> TranslationFailure.Offline
            "nospace" -> TranslationFailure.NoSpace
            "unsupported" -> TranslationFailure.Unsupported
            else -> TranslationFailure.Failed
        }
    }

    private data class Hop(val from: String, val to: String, val state: String?) {
        val language: String get() = if (to == "en") from else to
    }

    private suspend fun hop(from: String, to: String): Hop {
        val state = try {
            jsState(from, to).await<JsString>().toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        return Hop(from, to, state)
    }

    private suspend fun hops(from: String, to: String): List<Hop> {
        val source = from.substringBefore('-').lowercase()
        val target = to.substringBefore('-').lowercase()
        if (source == target) return emptyList()
        val direct = hop(source, target)
        if (direct.state != "unavailable" || source == "en" || target == "en") return listOf(direct)
        return translationHops(source, target).map { (a, b) -> hop(a, b) }
    }

    override suspend fun missingModels(from: String, to: String): List<String> {
        // A browser click activates one download. If an English fallback needs both hops,
        // the sentence sheet asks again for the remaining hop when the first finishes.
        val missing = hops(from, to).firstOrNull { it.state != "available" }
        return listOfNotNull(missing?.language)
    }

    override suspend fun downloadModel(language: String, from: String, to: String): TranslationFailure? {
        val missing = hops(from, to).firstOrNull { it.language == language && it.state != "available" } ?: return null
        return downloadPair(missing.from, missing.to)
    }

    // The browser keeps its own models; there is nothing of ours to delete, so the settings card offers no Delete here.
    override val canDelete = false

    override suspend fun delete(language: String) = Unit

    override suspend fun pairOffered(from: String, to: String): Boolean {
        if (!available) return false
        return listenPairOffered(hops(from, to).map { it.state })
    }

    override suspend fun translate(text: String, from: String, to: String): TranslationResult {
        val hops = hops(from, to)
        if (hops.any { it.state == "unavailable" }) return TranslationResult.Failure(TranslationFailure.Unsupported)
        if (hops.any { it.state != "available" }) return TranslationResult.Failure(TranslationFailure.ModelMissing)
        return try {
            var current = text
            for (hop in hops) current = jsTranslate(current, hop.from, hop.to).await<JsString>().toString()
            TranslationResult.Text(current)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            TranslationResult.Failure(TranslationFailure.Failed)
        }
    }

    private companion object {
        const val APPROX_MB = 30
    }
}
