package com.retro99.g2p

/**
 * Slovenian numbers in plain text as words, for a voice that reads characters (Supertonic 3
 * reads Slovenian digits wrongly: "1991" came back as "1901" in a round-trip check).
 *
 * Done: whole numbers up to 999 999 999 999 (also with a "." or no-break space between thousands),
 * decimals ("3,5" tri vejica pet), years and ranges, minus, percent, and the day of a date
 * ("25. junija", "3. 12. 1800"). Everything else stays as written.
 *
 * shortcut: no case or gender agreement. One is "ena" and two is "dva" (counting form), a lone
 * "3." that is not a date's day stays as digits, and "sto ena odstotek"-style agreement after a
 * hundred is not done (percent agrees only for 1 to 4 and "odstotkov" after). Upgrade when a
 * Slovenian reader reports a number read in the wrong form.
 */
fun spellOutSlovenianNumbers(text: String): String {
    if (text.none { it.isDigit() }) return text
    // Tokens that are not prose numbers (URLs, paths, emails, times, ISO dates, phone numbers) are
    // swapped for private-use placeholders, then put back untouched. Times stay as digits.
    // shortcut: text that already holds a private-use character is not touched, so a placeholder can never collide.
    if (text.any { it.code in KEPT_BASE..0xF8FF }) return text
    val kept = mutableListOf<String>()
    fun keep(value: String): String {
        kept += value
        return (KEPT_BASE + kept.lastIndex).toChar().toString()
    }
    // One linear pass over tokens (no regex with a leading \S*, which backtracks on a long token).
    var masked = TOKEN.replace(text) { m -> if (keepToken(m.value)) keep(m.value) else m.value }
    masked = KEEP.replace(masked) { m -> keep(m.value) }
    if (kept.size > KEPT_MAX) return text
    var t = DATE_NUMERIC.replace(masked) { m ->
        val day = m.groupValues[1].toInt()
        val month = m.groupValues[2].toInt()
        if (day !in 1..31 || month !in 1..12) m.value else "${ordinalGenitive(day)} ${MONTHS[month - 1]} ${m.groupValues[3]}"
    }
    t = DATE_TEXT.replace(t) { m ->
        val day = m.groupValues[1].toInt()
        if (day !in 1..31) m.value else "${ordinalGenitive(day)} ${m.groupValues[2]}"
    }
    t = MINUS.replace(t, "minus ")
    t = EQUATION.replace(t) { m -> "${m.groupValues[1]} minus ${m.groupValues[2]}" }
    t = RANGE.replace(t) { m -> "${m.groupValues[1]} do ${m.groupValues[2]}" }
    t = NUMBER.replace(t) { m ->
        val whole = m.groupValues[1].filter { it.isDigit() }
        val decimals = m.groupValues[2]
        val percent = m.groupValues[3].isNotEmpty()
        if (whole.length > 1 && whole.startsWith('0') || whole.length > 12) return@replace m.value
        val isOnePercent = percent && decimals.isEmpty() && whole == "1"
        val words = StringBuilder(if (isOnePercent) "en" else cardinal(whole.toLong()))
        if (decimals.isNotEmpty()) {
            words.append(" vejica")
            decimals.forEach { words.append(' ').append(cardinal((it - '0').toLong())) }
        }
        if (percent) words.append(' ').append(percentWord(whole, decimals))
        words.toString()
    }
    return if (kept.isEmpty()) t else t.map { c -> if (c.code in KEPT_BASE until KEPT_BASE + kept.size) kept[c.code - KEPT_BASE] else c.toString() }.joinToString("")
}

/** U+E000.. private use: one character stands for each kept token. */
private const val KEPT_BASE = 0xE000
/** More kept tokens than this and the text is returned unchanged (placeholders must fit U+E000..U+F8FF, 6400 chars). */
private const val KEPT_MAX = 6000

private val TOKEN = Regex("\\S+")
private val COMMA_LIST = Regex("(?<!\\d)\\d+(?:,\\d+){2,}")

// shortcut: a token with a "/" and a digit ("2020/2021", "3/4") or a "1,2,3" list also stays as digits; upgrade if fractions or school years read badly.
private fun keepToken(t: String): Boolean =
    "://" in t || '@' in t || "www." in t || ('/' in t && t.any { it.isDigit() }) || COMMA_LIST.containsMatchIn(t)

private val KEEP = Regex(
    "(?<!\\d)\\d{1,2}:\\d{2}(?::\\d{2})?(?!\\d)|(?<!\\d)\\d{1,4}(?:-\\d{1,4}){2,}(?!\\d)" +
        // Phone with spaces: a leading + or 0, then at least three groups of 2-3 digits in all.
        "|(?<![\\d+])(?:\\+\\d{2,3}|0\\d{1,2})(?: \\d{2,3}){2,}(?!\\d)",
)

private val DATE_NUMERIC = Regex("(?<![\\d.])(\\d{1,2})\\. ?(\\d{1,2})\\. ?(\\d{4})(?!\\d)")
private val DATE_TEXT = Regex(
    "(?<![\\d.])(\\d{1,2})\\. (januarja|februarja|marca|aprila|maja|junija|julija|avgusta|septembra|oktobra|novembra|decembra)",
    RegexOption.IGNORE_CASE,
)
// A real negative number only: at the start or after a space or "(", never right after a number ("10 -20" is a range).
private val MINUS = Regex("(?<![^\\s(])(?<!\\d )[-−](?=\\d)")
// "5 - 3 = 2": spaces on both sides and an "=" later in the same sentence.
private val EQUATION = Regex("(?<![\\d–-])(\\d{1,4}) [-−] (\\d{1,4})(?![\\d–-])(?=[^.!?]*=)")
private val RANGE = Regex("(?<![\\d–-])(\\d{1,4}) ?[–-] ?(\\d{1,4})(?![\\d–-])")
private val NUMBER = Regex(
    "(?<![\\p{L}\\d.,-])(\\d{1,3}(?:[.\\u00A0\\u202F]\\d{3})+|\\d+)(?:,(\\d+))?( ?%)?(?![\\p{L}\\d]|\\.\\d|\\.\\s+[\\p{Ll}\\d])",
)

private val MONTHS = listOf(
    "januarja", "februarja", "marca", "aprila", "maja", "junija",
    "julija", "avgusta", "septembra", "oktobra", "novembra", "decembra",
)
private val ONES = listOf(
    "nič", "ena", "dva", "tri", "štiri", "pet", "šest", "sedem", "osem", "devet", "deset",
    "enajst", "dvanajst", "trinajst", "štirinajst", "petnajst", "šestnajst", "sedemnajst", "osemnajst", "devetnajst",
)
private val TENS = listOf("", "", "dvajset", "trideset", "štirideset", "petdeset", "šestdeset", "sedemdeset", "osemdeset", "devetdeset")
private val ORDINAL_ONES = listOf(
    "", "prvi", "drugi", "tretji", "četrti", "peti", "šesti", "sedmi", "osmi", "deveti", "deseti",
    "enajsti", "dvanajsti", "trinajsti", "štirinajsti", "petnajsti", "šestnajsti", "sedemnajsti", "osemnajsti", "devetnajsti",
)

private fun below100(n: Int): String = when {
    n < 20 -> ONES[n]
    n % 10 == 0 -> TENS[n / 10]
    else -> ONES[n % 10] + "in" + TENS[n / 10]
}

private fun below1000(n: Int): String {
    val hundreds = n / 100
    val rest = n % 100
    val head = when (hundreds) {
        0 -> ""
        1 -> "sto"
        2 -> "dvesto"
        else -> ONES[hundreds] + "sto"
    }
    val tail = if (rest == 0) "" else below100(rest)
    return listOf(head, tail).filter { it.isNotEmpty() }.joinToString(" ")
}

internal fun cardinal(n: Long): String {
    if (n < 1000) return below1000(n.toInt()).ifEmpty { "nič" }
    val parts = mutableListOf<String>()
    val billions = (n / 1_000_000_000).toInt()
    val millions = (n / 1_000_000 % 1000).toInt()
    val thousands = (n / 1000 % 1000).toInt()
    val rest = (n % 1000).toInt()
    if (billions > 0) parts += scaled(billions, "milijarda", "milijardi", "milijarde", "milijard", one = "ena")
    if (millions > 0) parts += scaled(millions, "milijon", "milijona", "milijoni", "milijonov", one = "en")
    if (thousands > 0) parts += if (thousands == 1) "tisoč" else below1000(thousands) + " tisoč"
    if (rest > 0) parts += below1000(rest)
    return parts.joinToString(" ")
}

// Agreement follows the last two digits: 01, 02, 03-04, else the genitive plural.
private fun scaled(count: Int, singular: String, dual: String, few: String, many: String, one: String): String {
    val words = below1000(count)
    val feminine = singular == "milijarda"
    return when (count % 100) {
        1 -> words.removeSuffix("ena") + one + " $singular"
        2 -> (if (feminine) words.removeSuffix("dva") + "dve" else words) + " $dual"
        3 -> (if (feminine) words else words.removeSuffix("tri") + "trije") + " $few"
        4 -> (if (feminine) words else words.removeSuffix("štiri") + "štirje") + " $few"
        else -> "$words $many"
    }
}

private fun ordinalNominative(n: Int): String = when {
    n < 20 -> ORDINAL_ONES[n]
    n % 10 == 0 -> TENS[n / 10] + "i"
    else -> ONES[n % 10] + "in" + TENS[n / 10] + "i"
}

private fun ordinalGenitive(n: Int): String = ordinalNominative(n).dropLast(1) + "ega"

private fun percentWord(whole: String, decimals: String): String {
    if (decimals.isNotEmpty()) return "odstotka"
    return when (whole.toLong()) {
        1L -> "odstotek"
        2L -> "odstotka"
        3L, 4L -> "odstotki"
        else -> "odstotkov"
    }
}
