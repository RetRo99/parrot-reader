package com.retro99.base.ui.translate

/** The most characters one sentence sent to the translator or the voice may have. */
const val SENTENCE_MAX_CHARS = 600

/** How a book uses language mode; kept per book as [key]. */
enum class LanguageMode(val key: String) {
    Off("off"),

    /** Select text, get the sentence and its translation in a sheet. */
    Sheet("sheet"),

    /** The sheet, and read-aloud speaks each sentence and then its translation. */
    Bilingual("bilingual"),

    /** The sheet, and read-aloud speaks only the translation of each sentence (Listen translated). */
    Listen("listen"),
    ;

    /** Read-aloud speaks translations in this mode. */
    val readsTranslations: Boolean get() = this == Bilingual || this == Listen


    companion object {
        /** Anything unreadable is Off, so a setting from a newer version never breaks the reader. */
        fun parse(key: String?): LanguageMode = entries.firstOrNull { it.key == key } ?: Off
    }
}

private val whitespaceRun = Regex("\\s+")
private const val ENDERS = ".!?…"
private const val CLOSERS = "\"'”’»)]"

// shortcut: English and a few European abbreviations only; a missed one cuts a sentence early, which the sheet shows as is.
private val abbreviations = setOf("mr", "mrs", "ms", "dr", "prof", "st", "sr", "jr", "vs", "fig", "ca", "cf", "bzw", "usw", "sig", "sra", "mme", "mlle", "dott")

/** Whether the sentence ends at [i] in [text]; returns the index after its closing marks, or -1. */
private fun sentenceEndAt(text: String, i: Int): Int {
    if (text[i] !in ENDERS) return -1
    if (text[i] == '.') {
        if (text.getOrNull(i + 1)?.isDigit() == true && text.getOrNull(i - 1)?.isDigit() == true) return -1
        var s = i
        while (s > 0 && text[s - 1].isLetter()) s--
        val word = text.substring(s, i)
        if (word.length == 1 && word[0].isLetter() && i + 1 < text.length) return -1 // an initial
        if (word.lowercase() in abbreviations) return -1
    }
    var j = i + 1
    while (j < text.length && (text[j] in ENDERS || text[j] in CLOSERS)) j++
    return if (j == text.length || text[j].isWhitespace()) j else -1
}

/** The sentence holding the selection [quote]; [before] and [after] are the page text around it. */
fun sentenceAround(before: String, quote: String, after: String): String {
    val q = quote.replace(whitespaceRun, " ").trim()
    if (q.isEmpty()) return ""
    val b = before.replace(whitespaceRun, " ")
    val full = b + q + after.replace(whitespaceRun, " ")
    val qStart = b.length
    val qEnd = qStart + q.length
    // A selection over several sentences is the sentence.
    for (i in qStart until qEnd - 1) if (sentenceEndAt(full, i).let { it in 0 until qEnd }) return q.take(SENTENCE_MAX_CHARS).trimEnd()
    var start = 0
    for (i in qStart - 1 downTo 0) {
        val end = sentenceEndAt(full, i)
        if (end >= 0) { start = end; break }
    }
    while (start < full.length && full[start] == ' ') start++
    var stop = full.length
    for (i in qEnd - 1 until full.length) {
        val end = sentenceEndAt(full, i)
        if (end >= 0) { stop = end; break }
    }
    return full.substring(start, stop).trim().take(SENTENCE_MAX_CHARS).trimEnd()
}

/** The models a translation from [from] to [to] needs: English is built in, anything else goes through it. */
fun modelsFor(from: String, to: String): List<String> {
    val a = from.substringBefore('-').lowercase()
    val b = to.substringBefore('-').lowercase()
    return if (a == b) emptyList() else listOf(a, b).filter { it != "en" }
}

/** The translations a pair goes through: one when English is an end of it, else through English. */
fun translationHops(from: String, to: String): List<Pair<String, String>> {
    val a = from.substringBefore('-').lowercase()
    val b = to.substringBefore('-').lowercase()
    return when {
        a == b -> emptyList()
        a == "en" || b == "en" -> listOf(a to b)
        else -> listOf(a to "en", "en" to b)
    }
}

/**
 * Whether Listen translated can be offered for a pair, from what the browser's `Translator.availability` said for each of its
 * [translationHops] (in order): every one is "available" (on the device), "downloadable" or "downloading". Anything else
 * ("unavailable", or no answer) hides the switch. A pair with no hop (the same language) is not offered.
 */
fun listenPairOffered(states: List<String?>): Boolean =
    states.isNotEmpty() && states.all { it == "available" || it == "downloadable" || it == "downloading" }

/** The languages the picker offers, each named in itself. */
val LanguageModeTargets: List<Pair<String, String>> = listOf(
    "en" to "English", "de" to "Deutsch", "es" to "Español", "fr" to "Français",
    "pt" to "Português", "it" to "Italiano", "sl" to "Slovenščina",
)

fun languageDisplayName(tag: String?): String = LanguageModeTargets.firstOrNull { it.first == tag }?.second ?: tag.orEmpty()
