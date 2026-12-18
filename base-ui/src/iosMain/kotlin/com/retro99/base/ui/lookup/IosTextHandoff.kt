package com.retro99.base.ui.lookup

import com.retro99.base.bookLanguageCode
import platform.Foundation.NSLocale
import platform.Foundation.NSURL
import platform.Foundation.preferredLanguages
import platform.UIKit.UIApplication
import platform.UIKit.UIReferenceLibraryViewController
import platform.UIKit.UIViewController

/**
 * iPhone: a word opens in the system's Look Up (UIReferenceLibraryViewController, the dictionaries the
 * person downloaded in iOS). Translate opens Google Translate in the browser: Apple's translation sheet
 * (iOS 17.4) is a SwiftUI modifier that Kotlin cannot call, so it is left for later. Compile-checked only.
 */
class IosTextHandoff : TextHandoff {
    override fun lookupTargets() = listOf(LookupApp(SYSTEM, "Look Up"))

    override val canAsk: Boolean get() = false

    override fun prepare(text: String) = WebHandoffUrls.fitText(text)

    override val opensWebsite: Boolean get() = true

    override fun lookUp(word: String, choice: LookupChoice, bookLanguage: String?): HandoffResult {
        val term = HandoffText.prepare(word, HandoffText.MAX_APP_CHARS).text
        if (!UIReferenceLibraryViewController.dictionaryHasDefinitionForTerm(term)) return HandoffResult.NoApp
        val top = topViewController() ?: return HandoffResult.Failed
        top.presentViewController(UIReferenceLibraryViewController(term = term), animated = true, completion = null)
        return HandoffResult.Opened
    }

    override fun translators() = emptyList<LookupApp>()

    override fun translate(text: String, translatorId: String?): HandoffResult {
        val target = bookLanguageCode(NSLocale.preferredLanguages.firstOrNull() as? String) ?: "en"
        val url = NSURL.URLWithString(WebHandoffUrls.googleTranslate(prepare(text).text, target))
            ?: return HandoffResult.Failed
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any?>(), null)
        return HandoffResult.Opened
    }

    private fun topViewController(): UIViewController? {
        var top = UIApplication.sharedApplication.keyWindow?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        return top
    }

    private companion object { const val SYSTEM = "system" }
}
