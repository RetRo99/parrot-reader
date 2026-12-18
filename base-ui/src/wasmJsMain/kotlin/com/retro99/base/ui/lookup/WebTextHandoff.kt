package com.retro99.base.ui.lookup

import com.retro99.base.bookLanguageCode

// "noopener" would make open() return null even when the tab opened, so a blocked pop-up could not be told
// from success: open plainly, and cut the new tab's window.opener by hand. It gets the page's origin as Referer.
private fun jsOpenTab(url: String): Boolean = js(
    "(function () { try { var w = globalThis.open(url, '_blank'); if (!w) return false; w.opener = null; return true; } catch (e) { return false; } })()",
)

private fun jsBrowserLanguage(): String = js("(globalThis.navigator && globalThis.navigator.language) || 'en'")

/**
 * Web: a word opens in a web dictionary, text in a web translator, each in a new tab. The word or text
 * goes to that site (Wiktionary, Wikipedia, Google Translate, DeepL), never to a Parrot server.
 */
class WebTextHandoff : TextHandoff {
    override fun lookupTargets() = listOf(LookupApp(WIKTIONARY, "Wiktionary"), LookupApp("wikipedia", "Wikipedia"))

    override val canAsk: Boolean get() = false

    override fun prepare(text: String) = WebHandoffUrls.fitText(text)

    override val opensWebsite: Boolean get() = true

    override fun lookUp(word: String, choice: LookupChoice, bookLanguage: String?): HandoffResult {
        val text = prepare(word).text
        val url = if ((choice as? LookupChoice.Target)?.id == "wikipedia") WebHandoffUrls.wikipedia(text, bookLanguage)
        else WebHandoffUrls.wiktionary(text, bookLanguage)
        return open(url)
    }

    override fun translators() = listOf(LookupApp("google", "Google Translate"), LookupApp("deepl", "DeepL"))

    override fun translate(text: String, translatorId: String?): HandoffResult {
        val target = bookLanguageCode(jsBrowserLanguage()) ?: "en"
        val prepared = prepare(text).text
        return open(if (translatorId == "deepl") WebHandoffUrls.deepl(prepared, target) else WebHandoffUrls.googleTranslate(prepared, target))
    }

    private fun open(url: String) = if (jsOpenTab(url)) HandoffResult.Opened else HandoffResult.Blocked

    private companion object { const val WIKTIONARY = "wiktionary" }
}
