package com.retro99.base.ui.lookup

import com.retro99.base.bookLanguageCode

/** A place a word or text can be handed to: an installed app, the system's Look Up, or a web dictionary. */
data class LookupApp(val id: String, val label: String, val app: String? = null, val action: String? = null)

/** What the person picked for "Look up", kept in preferences as [key]. */
sealed interface LookupChoice {
    /** Parrot's own offline dictionary: the definition strip. The default. */
    data object Parrot : LookupChoice

    /** Ask each time where it exists (Android's chooser). */
    data object Ask : LookupChoice

    /** One app (Android), the system's Look Up (iPhone) or a web dictionary (web), by [LookupApp.id]. */
    data class Target(val id: String) : LookupChoice

    val key: String
        get() = when (this) {
            Parrot -> "parrot"
            Ask -> "ask"
            is Target -> "app:$id"
        }

    companion object {
        /** Anything unreadable is the default, so a setting from a newer version never breaks lookup. */
        fun parse(key: String?): LookupChoice = when {
            key == null || key == "parrot" -> Parrot
            key == "ask" -> Ask
            key.startsWith("app:") && key.length > 4 -> Target(key.removePrefix("app:"))
            else -> Parrot
        }
    }
}

/** What happened when text was handed over. [NoApp] and [Failed] are shown to the person, never thrown. */
enum class HandoffResult { Opened, NoApp, Failed, Blocked }

/**
 * Hands selected text to something outside Parrot. Nothing here talks to a Parrot server: the text goes to
 * the app, the system or the web address the person chose.
 */
interface TextHandoff {
    /** What the setting can name besides Parrot's dictionary and "ask each time". */
    fun lookupTargets(): List<LookupApp>

    /** Whether "ask each time" exists (Android's chooser). */
    val canAsk: Boolean

    /** Opens [word] in [choice] ([LookupChoice.Parrot] means the platform's usual way). */
    fun lookUp(word: String, choice: LookupChoice, bookLanguage: String?): HandoffResult

    /** The web translators the person can pick between; empty where the system's own translator is used. */
    fun translators(): List<LookupApp>

    /** Hands [text] to the system translator, or to [translatorId] on web. */
    fun translate(text: String, translatorId: String?): HandoffResult

    /** The most characters one hand-over carries; the rest is cut and the person is told. */
    val maxChars: Int get() = HandoffText.MAX_APP_CHARS

    /** [text] tidied and cut to what one hand-over carries. */
    fun prepare(text: String): HandoffText = HandoffText.prepare(text, maxChars)

    /** Whether Translate opens a website in the browser (web, iPhone) rather than an app. */
    val opensWebsite: Boolean get() = false

    /** Whether a Translate button makes sense here at all. */
    val canTranslate: Boolean get() = true
}

/** Text cut to a limit, and whether it was cut. */
data class HandoffText(val text: String, val trimmed: Boolean) {
    companion object {
        const val MAX_APP_CHARS = 5_000
        const val MAX_WEB_CHARS = 1_500

        /** Whitespace collapsed to single spaces; cut at [limit] characters, on a word edge when one is near. */
        fun prepare(text: String, limit: Int): HandoffText {
            val clean = text.trim().replace(Regex("\\s+"), " ")
            if (clean.length <= limit) return HandoffText(clean, false)
            var cut = clean.take(limit)
            // Never leave half a surrogate pair at the end.
            if (cut.last().isHighSurrogate()) cut = cut.dropLast(1)
            val space = cut.lastIndexOf(' ')
            if (space > limit * 3 / 4) cut = cut.substring(0, space)
            return HandoffText(cut.trimEnd(), true)
        }
    }
}

/** Which of Android's ways to open a translator. Pure so it can be tested without a device. */
enum class TranslatePlan { GoogleTranslate, TranslateAction, Chooser, None }

fun translatePlan(hasGoogleTranslate: Boolean, hasTranslateAction: Boolean, hasProcessText: Boolean): TranslatePlan = when {
    hasGoogleTranslate -> TranslatePlan.GoogleTranslate
    hasTranslateAction -> TranslatePlan.TranslateAction
    hasProcessText -> TranslatePlan.Chooser
    else -> TranslatePlan.None
}

/** What Look up does for a stored [choice], given the target ids that exist now. */
sealed interface LookupPlan {
    data object Chooser : LookupPlan
    data class Direct(val id: String) : LookupPlan
}

/** A chosen app that was uninstalled falls back to asking; Parrot's own choice asks too, since the button was pressed. */
fun resolveLookupPlan(choice: LookupChoice, installedIds: Set<String>, canAsk: Boolean): LookupPlan? = when {
    choice is LookupChoice.Target && choice.id in installedIds -> LookupPlan.Direct(choice.id)
    canAsk -> LookupPlan.Chooser
    else -> null
}

/** Web addresses for lookups and translation. All pure; the page that opens them is the platform's. */
object WebHandoffUrls {
    val WIKI_LANGUAGES: Set<String> = setOf(
        "en", "fr", "de", "es", "it", "pt", "nl", "ru", "uk", "pl", "cs", "sk", "sl", "hr", "sr", "bg", "ro", "hu", "fi", "sv",
        "da", "no", "et", "lv", "lt", "el", "tr", "ar", "he", "hi", "id", "vi", "ja", "ko", "zh", "la", "ca",
    )

    /** The Wiktionary / Wikipedia edition for a book's language tag: English when unknown. */
    fun wikiLanguage(bookLanguage: String?): String = bookLanguageCode(bookLanguage)?.takeIf { it in WIKI_LANGUAGES } ?: "en"

    /**
     * Wiktionary's search address: it opens the exact entry when there is one, and also finds "Haus" for "haus"
     * or "the" for "The" at a sentence start, which a direct /wiki/ title would miss (titles are case-sensitive).
     */
    fun wiktionary(word: String, bookLanguage: String?): String =
        "https://${wikiLanguage(bookLanguage)}.wiktionary.org/w/index.php?search=${percentEncode(word.trim().replace(Regex("\\s+"), " "))}"

    fun wikipedia(word: String, bookLanguage: String?): String =
        "https://${wikiLanguage(bookLanguage)}.wikipedia.org/w/index.php?search=${percentEncode(word.trim().replace(Regex("\\s+"), " "))}"

    fun googleTranslate(text: String, targetLanguage: String): String =
        "https://translate.google.com/?sl=auto&tl=${percentEncode(targetLanguage)}&text=${percentEncode(text)}&op=translate"

    /** DeepL keeps the text in the address fragment, where a slash must be written as %5C%2F. */
    fun deepl(text: String, targetLanguage: String): String =
        "https://www.deepl.com/translator#auto/${percentEncode(targetLanguage)}/${percentEncode(text).replace("%2F", "%5C%2F")}"

    /** The longest whole address handed to a browser; CJK or accented text costs 9 to 12 characters a letter once encoded. */
    const val MAX_URL_CHARS = 2000

    // Room for the longest address template (Google Translate) and a two-letter language.
    private const val ENCODED_BUDGET = MAX_URL_CHARS - 150

    /** Encoded size of [text] in the address; a slash costs 6 in DeepL's fragment. */
    private fun encodedCost(text: String) = percentEncode(text).length + 3 * text.count { it == '/' }

    /** [text] tidied and cut, on a word edge when one is near, until its encoded form fits every address above. */
    fun fitText(text: String): HandoffText {
        var limit = HandoffText.MAX_WEB_CHARS
        var fit = HandoffText.prepare(text, limit)
        while (fit.text.length > 1 && encodedCost(fit.text) > ENCODED_BUDGET) {
            limit = minOf(limit - 1, fit.text.length * ENCODED_BUDGET / encodedCost(fit.text))
            fit = HandoffText.prepare(text, limit.coerceAtLeast(1))
        }
        return fit
    }

    private const val HEX = "0123456789ABCDEF"

    /** UTF-8 percent-encoding that leaves only A-Z a-z 0-9 - . _ ~ as they are. */
    fun percentEncode(value: String): String = buildString {
        for (byte in value.encodeToByteArray()) {
            val b = byte.toInt() and 0xFF
            val c = b.toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~') append(c)
            else { append('%'); append(HEX[b shr 4]); append(HEX[b and 15]) }
        }
    }
}
