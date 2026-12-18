package com.retro99.base.ownvoice

/** Words under which a sentence is too fragile for the model to say alone (the spike's 3-word failure). */
const val OWN_VOICE_MIN_WORDS = 4

private val CLOSERS = "\"')]\u201D\u2019"

/** Titles read together with the name after them: a unit ending in "Mr." sounds unfinished to the model, which then often does not end it. */
private val TITLES = setOf("Mr", "Mrs", "Ms", "Dr", "St", "Prof", "Rev", "Col", "Capt", "Gen", "Lt", "Sgt", "Hon", "Messrs", "Mme", "Mlle")

private fun closesTitle(text: String, at: Int): Boolean {
    if (text[at] != '.') return false
    var from = at
    while (from > 0 && text[from - 1].isLetter()) from--
    return text.substring(from, at) in TITLES
}

/** Splits after . ! ? (and a closing quote) when the next word does not start in lower case: "3.5", "e.g. this" and "Mr. Bingley" stay whole. */
fun splitSentences(text: String): List<String> {
    val out = mutableListOf<String>()
    var start = 0
    var i = 0
    while (i < text.length) {
        if (text[i] in ".!?\u2026" && !closesTitle(text, i)) {
            var end = i + 1
            while (end < text.length && text[end] in CLOSERS) end++
            var next = end
            while (next < text.length && text[next].isWhitespace()) next++
            if (next > end && next < text.length && !text[next].isLowerCase()) {
                out += text.substring(start, end).trim()
                start = next
                i = next
                continue
            }
        }
        i++
    }
    text.substring(start).trim().takeIf { it.isNotEmpty() }?.let(out::add)
    return out
}

/** Words are whitespace-separated tokens: "Yes." is 1, "1984" is 1, a string with no spaces (CJK, a URL) is 1 whatever its length. */
private fun wordCount(text: String): Int = text.split(' ', '\n', '\t').count { it.isNotBlank() }

/** Joins each sentence under [minWords] with the next one; a short last one joins the one before. A lone short one stays. */
fun mergeShortSentences(sentences: List<String>, minWords: Int = OWN_VOICE_MIN_WORDS): List<String> {
    val out = mutableListOf<String>()
    var pending: String? = null
    for (sentence in sentences) {
        val unit = pending?.let { "$it $sentence" } ?: sentence
        if (wordCount(unit) >= minWords) {
            out += unit
            pending = null
        } else pending = unit
    }
    pending?.let { rest -> if (out.isEmpty()) out += rest else out[out.lastIndex] = out.last() + " " + rest }
    return out
}

/** The longest audio a [chars]-character text can plausibly make: slow speech is about 0.1 s a character. */
fun ownVoiceMaxAudioMs(chars: Int): Long = 1_000L + chars * 130L

/** How many characters of speech [unit] makes once digits and Roman numerals are read out ("1984." is "nineteen eighty-four."). */
fun ownVoiceCapChars(unit: String): Int {
    val digits = unit.count { it in '0'..'9' }
    // "1984" is read as twenty characters ("nineteen eighty-four"), so each digit counts five; a numeral like XVIII is eight or more.
    val numerals = ROMAN_NUMERAL.findAll(unit).sumOf { maxOf(it.value.length * 3, 8) - it.value.length }
    return unit.length + digits * 4 + numerals
}

private val ROMAN_NUMERAL = Regex("\\b[IVXLCDM]{2,}\\b")

/** The model's frame limit for a text of [chars] characters (a frame is 80 ms): a run-on then stops at the cap, not after 500 frames (40 s). */
fun ownVoiceMaxFrames(chars: Int): Int = ((ownVoiceMaxAudioMs(chars) + 79) / 80).toInt()

/**
 * What the engine is given for one unit, or null when the unit has nothing to say. sherpa-onnx cuts its input after every
 * . ! ? and generates a short remainder as a text of its own, so a closing quote after the last point (`advantage."`), or the
 * rest of "..." and "?!", becomes a text with no words, and for that the model never signals the end: 500 frames of babble.
 * A text with no end punctuation ("IX") often does not end either (24 of 30 tries). So: no double quotes, and nothing after
 * the last letter or digit but one . ! or ? (study 2026-11-14: 40 run-ons in 339 units before, see STUDY.md).
 */
fun ownVoiceEngineText(unit: String): String? {
    val plain = unit.replace("\"", "").replace(Regex("\\s+"), " ").trim()
    val body = plain.trimEnd { !it.isLetterOrDigit() }
    if (body.isEmpty()) return null
    val ending = plain.substring(body.length).firstOrNull { it in ".!?" } ?: '.'
    return body.trimStart { it in "([{'" } + ending
}

/**
 * Sampling temperature (the engine's default is 0.7) for a unit under [OWN_VOICE_MIN_WORDS] words. QA-BUG-0658: a lone 1 to 3 word text
 * is the model's fragile case (wrong first sound: "Hello." heard as "below"), and at 0.01 a speech recognizer got 95.4% of the words
 * right instead of 91.0% (a modest gain of 4.4 points; exact sentences 272 of 288 instead of 257; 4 reference voices, 72 samples each,
 * a run's noise about 1.3 points pooled, docs/fix-0658-report.txt); padding, more flow steps, a lead-in comma and
 * a context sentence cut off again did not help. Longer units keep the default, so their speech does not change.
 */
const val OWN_VOICE_SHORT_TEMPERATURE = "0.01"

/**
 * The engine's per-unit settings: the limit that stops a run-on, and the low temperature for a unit of 1 to 3 words.
 * A single long token counts as one word and gets the low temperature too (kept: nothing measured shows it harms the speech).
 */
fun ownVoiceEngineExtra(unit: String, spokenChars: Int, retry: Boolean = false): Map<String, String> = buildMap {
    put("max_frames", ownVoiceMaxFrames(spokenChars).toString())
    // QA-BUG-2211: a retry after a run-on keeps the engine default (0.7), or a draw at 0.01 would nearly repeat the run-on.
    if (!retry && wordCount(unit) < OWN_VOICE_MIN_WORDS) put("temperature", OWN_VOICE_SHORT_TEMPERATURE)
}

/** The units the engine speaks; a text whose units are all skipped ("* * *") is silence, not an error. */
fun ownVoiceSpokenUnits(units: List<String>): List<String> = units.mapNotNull(::ownVoiceEngineText)

/** Book typography the model was not trained on, as plain ASCII it knows (typographic quotes, dashes, ellipsis, no-break spaces). */
fun normalizeForOwnVoice(text: String): String = text
    .replace(Regex("[\\u00AD\\uFEFF\\u200B\\u200C\\u200D]"), "")
    .replace(Regex("\\s*[\\u2014\\u2015]\\s*"), ", ")
    .replace('\u201C', '"').replace('\u201D', '"').replace('\u201E', '"')
    .replace('\u2018', '\'').replace('\u2019', '\'')
    .replace('\u2013', '-')
    .replace("\u2026", "...")
    .replace(Regex("[\\u00A0\\u2002\\u2003\\u2009\\u202F]"), " ")
    .replace(Regex("\\s+"), " ")
    .trim()

/** The config for one generation attempt: the first uses [unitConfig], a retry after a run-on uses [retryConfig] (QA-BUG-2211). */
fun <T> ownVoiceConfigFor(attempt: Int, unitConfig: T, retryConfig: T): T = if (attempt == 1) unitConfig else retryConfig
