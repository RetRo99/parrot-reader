package com.retro99.g2p

/**
 * The parts of English text no dictionary holds, spelled as words the lexicon knows:
 * numbers, ordinals, years, decimals, currency (read the way misaki reads them, which is
 * what Kokoro was trained on: no "and", years as "eighteen hundred eleven"), Roman
 * numerals, abbreviations, and accented letters. Written for Parrot; no third-party code.
 */
internal object TextNormalizer {
    private val ONES = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val TENS = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val SCALES = listOf("" to 1L, "thousand" to 1_000L, "million" to 1_000_000L, "billion" to 1_000_000_000L, "trillion" to 1_000_000_000_000L)

    /** 1234 -> [one, thousand, two, hundred, thirty, four]. */
    fun cardinal(n: Long): List<String> {
        if (n < 0) return listOf("minus") + cardinal(-n)
        if (n < 20) return listOf(ONES[n.toInt()])
        if (n < 100) return listOf(TENS[(n / 10).toInt()]) + if (n % 10 > 0) listOf(ONES[(n % 10).toInt()]) else emptyList()
        if (n < 1000) return cardinal(n / 100) + "hundred" + if (n % 100 > 0) cardinal(n % 100) else emptyList()
        val (scale, size) = SCALES.last { n >= it.second }
        return cardinal(n / size) + scale + if (n % size > 0) cardinal(n % size) else emptyList()
    }

    /** 21 -> [twenty, first]. */
    fun ordinal(n: Long): List<String> {
        val words = cardinal(n)
        val last = words.last()
        val ord = when {
            last == "one" -> "first"
            last == "two" -> "second"
            last == "three" -> "third"
            last == "five" -> "fifth"
            last == "eight" -> "eighth"
            last == "nine" -> "ninth"
            last == "twelve" -> "twelfth"
            last.endsWith("y") -> last.dropLast(1) + "ieth"
            else -> last + "th"
        }
        return words.dropLast(1) + ord
    }

    /** A four-digit number read as a year: 1811 -> eighteen hundred eleven, 2005 -> two thousand five. */
    fun year(n: Long): List<String> {
        val high = n / 100
        val low = n % 100
        if (high % 10 == 0L) return cardinal(n)
        return cardinal(high) + "hundred" + if (low > 0) cardinal(low) else emptyList()
    }

    /** A clock time: 3:45 -> three forty five, 3:05 -> three oh five, 10:00 -> ten o'clock; null past 23:59. */
    fun time(hour: Int, minute: Int): List<String>? {
        if (hour > 23 || minute > 59) return null
        return cardinal(hour.toLong()) + when {
            minute == 0 -> listOf("o'clock")
            minute < 10 -> listOf("oh") + cardinal(minute.toLong())
            else -> cardinal(minute.toLong())
        }
    }

    /**
     * A year as num2words' to_year reads it, for voices with no misaki to match: 1811 eighteen
     * eleven, 1905 nineteen oh five, 2010 twenty ten, 1900 nineteen hundred, 2005 two thousand five.
     */
    fun spokenYear(n: Long): List<String> {
        val high = n / 100
        val low = n % 100
        if (high == 0L || (high % 10 == 0L && low < 10) || high >= 100) return cardinal(n)
        return cardinal(high) + when {
            low == 0L -> listOf("hundred")
            low < 10 -> listOf("oh") + cardinal(low)
            else -> cardinal(low)
        }
    }

    private val CURRENCIES = mapOf('$' to ("dollar" to "cent"), '£' to ("pound" to "pence"), '€' to ("euro" to "cent"))
    val currencySymbols: Set<Char> = CURRENCIES.keys

    /** One spoken word of a number, with the stress misaki gives it (null: the word's own). */
    class NumberWord(val word: String, val stress: Double? = null, val plural: Boolean = false)

    /**
     * A number token ("1811", "3.14", "1,000", "21st", "1990s", "$5.50" with [currency] '$')
     * as words, or null if it is not one this reads.
     */
    fun number(token: String, currency: Char?, naturalYears: Boolean = false): List<NumberWord>? {
        val suffix = Regex("(st|nd|rd|th|s|'s)$").find(token)?.value
        val body = if (suffix != null) token.dropLast(suffix.length) else token
        if (!Regex("-?(\\d[\\d,]*)?(\\.\\d+)?").matches(body) || body.none { it.isDigit() }) return null
        val negative = body.startsWith("-")
        val digits = body.removePrefix("-").replace(",", "")
        if (digits.substringBefore('.').length > 15) return digits.filter { it.isDigit() }.map { NumberWord(ONES[it - '0']) }
        val whole = digits.substringBefore('.').ifEmpty { "0" }.toLong()
        val fraction = digits.substringAfter('.', "")
        val words = ArrayList<NumberWord>()
        if (negative) words += NumberWord("minus")
        val unit = CURRENCIES[currency]
        when {
            suffix in setOf("st", "nd", "rd", "th") && fraction.isEmpty() ->
                ordinal(whole).forEach { words += NumberWord(it) }
            unit != null && fraction.length <= 2 -> {
                val cents = if (fraction.isEmpty()) 0L else fraction.padEnd(2, '0').toLong()
                val parts = listOf(whole to unit.first, cents to unit.second).filter { it.first > 0 }
                    .ifEmpty { listOf(0L to unit.first) }
                parts.forEachIndexed { i, (value, name) ->
                    if (i > 0) words += NumberWord("and")
                    cardinal(value).forEach { words += NumberWord(it) }
                    words += NumberWord(name, plural = value != 1L && name != "pence")
                }
                return words
            }
            // Natural years only from 1000 to 2099 (1066 stays a year): "4096 bytes", "9999" are cardinals.
            fraction.isEmpty() && digits.length == 4 && ',' !in body && currency == null &&
                (!naturalYears || whole in 1000L..2099L) ->
                (if (naturalYears) spokenYear(whole) else year(whole)).forEach { words += NumberWord(it) }
            else -> {
                if (digits.substringBefore('.').isNotEmpty()) cardinal(whole).forEach { words += NumberWord(it) }
                if (fraction.isNotEmpty()) {
                    words += NumberWord("point", stress = -2.0)
                    fraction.forEach { words += NumberWord(ONES[it - '0']) }
                }
            }
        }
        if (unit != null) words += NumberWord(unit.first, plural = true)
        if (suffix == "s" || suffix == "'s") {
            val last = words.removeAt(words.lastIndex)
            words += NumberWord(last.word, last.stress, plural = true)
        }
        return words
    }

    private val ROMAN = Regex("^M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})$")
    private val ROMAN_VALUES = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100, 'D' to 500, 'M' to 1000)
    private val ROMAN_CARDINAL_CUES = setOf(
        "chapter", "ch", "book", "part", "volume", "vol", "act", "scene", "section", "canto", "stave", "appendix", "psalm",
    )

    /**
     * A Roman numeral read as words: after "Chapter", "Book", "Part"... as a number
     * (Chapter IV -> four); after another capitalised word, made of I, V and X only, as a
     * regnal ordinal (Henry VIII -> the eighth). Null when it is not one (pronoun "I", "MIX").
     */
    fun roman(token: String, previousWord: String?): List<String>? {
        val numeral = token.uppercase()
        if (previousWord == null || token.isEmpty() || !ROMAN.matches(numeral)) return null
        if (token != numeral && token != token.lowercase()) return null
        var value = 0
        numeral.forEachIndexed { i, c ->
            val v = ROMAN_VALUES.getValue(c)
            val next = numeral.getOrNull(i + 1)?.let { ROMAN_VALUES.getValue(it) } ?: 0
            value += if (v < next) -v else v
        }
        return when {
            previousWord.lowercase().trimEnd('.') in ROMAN_CARDINAL_CUES -> cardinal(value.toLong())
            token == numeral && token.length >= 2 && token.all { it in "IVX" } && previousWord.first().isUpperCase() &&
                previousWord.drop(1).all { it.isLowerCase() } -> listOf("the") + ordinal(value.toLong())
            else -> null
        }
    }

    /**
     * Abbreviations that end in a full stop which does not end the sentence, as the word the
     * lexicon knows. "St." is saint before a capitalised name and street otherwise.
     */
    fun abbreviation(word: String, nextWord: String?): String? {
        val key = word.lowercase()
        if (key == "st") return if (nextWord?.firstOrNull()?.isUpperCase() == true) "saint" else "street"
        if (key == "no" && nextWord?.firstOrNull()?.isDigit() == true) return "number"
        // Ordinary words or units otherwise: "six ft. tall", "a fig. Let us", "the col. pass".
        if (key in BEFORE_NAME && !(word.first().isUpperCase() && nextWord?.firstOrNull()?.isUpperCase() == true)) return null
        if (key in BEFORE_NUMBER && !isNumber(nextWord)) return null
        return ABBREVIATIONS[key]
    }

    /** Expanded only as a capitalised title before a capitalised name: "Ft. Worth", "Col. Brandon", "Gen. Tilney". */
    private val BEFORE_NAME = setOf("ft", "col", "gen")

    /** Expanded only before a number: "fig. 2", "vol. 1", "ch. 3", "Vol. II". */
    private val BEFORE_NUMBER = setOf("fig", "vol", "ch")

    private fun isNumber(word: String?): Boolean {
        val bare = word?.trimEnd { !it.isLetterOrDigit() } ?: return false
        return bare.firstOrNull()?.isDigit() == true || bare.isNotEmpty() && bare == bare.uppercase() && ROMAN.matches(bare)
    }

    private val ABBREVIATIONS = mapOf(
        "mr" to "mr", "mrs" to "mrs", "ms" to "miss", "dr" to "dr", "prof" to "professor", "rev" to "reverend",
        "capt" to "captain", "col" to "colonel", "gen" to "general", "lt" to "lieutenant", "sgt" to "sergeant",
        "jr" to "junior", "sr" to "senior", "mt" to "mount", "ft" to "fort", "vs" to "versus", "etc" to "etc",
        "vol" to "volume", "ch" to "chapter", "fig" to "figure", "approx" to "approximately", "dept" to "department",
    )
    val abbreviationKeys: Set<String> get() = ABBREVIATIONS.keys + setOf("st", "no")

    /** Abbreviations whose full stop also ends the sentence before a capitalised word ("They left, etc. Then..."). */
    val sentenceEndAbbreviations = setOf("etc", "jr", "sr") // "King Jr. He spoke"; costs a pause in "Jr. Day"

    /** Dotted short forms read as words; a.m. and p.m. are left to the lexicon, which spells the letters. */
    val dottedWords = mapOf("e.g." to listOf("for", "example"), "i.e." to listOf("that", "is"))

    private const val ACCENTED = "àáâãäåāăąçćĉċčďđèéêëēĕėęěĝğġģĥħìíîïĩīĭįıĵķĺļľŀłñńņňòóôõöøōŏőŕŗřśŝşšţťŧùúûüũūŭůűųŵýÿŷźżž"
    private const val PLAIN = "aaaaaaaaacccccddeeeeeeeeegggghhiiiiiiiiijklllllnnnnooooooooorrrsssstttuuuuuuuuuuwyyyzzz"

    /** café -> cafe, Zoë -> Zoe, æ -> ae, œ -> oe, ß -> ss. */
    fun stripAccents(word: String): String = buildString {
        for (c in word) {
            val lower = c.lowercaseChar()
            val i = ACCENTED.indexOf(lower)
            val plain = when {
                i >= 0 -> PLAIN[i].toString()
                lower == 'æ' -> "ae"
                lower == 'œ' -> "oe"
                lower == 'ß' -> "ss"
                else -> c.toString()
            }
            append(if (c.isUpperCase()) plain.replaceFirstChar { it.uppercaseChar() } else plain)
        }
    }
}

private val NOT_ENGLISH_NUMBER = Regex(
    "\\S*(?:://|www\\.|@)\\S*" + // URL or email
        "|[\\p{L}\\d.-]*[\\p{L}\\d]\\.\\p{L}{2,}/\\S*" + // example.com/2026
        "|\\d+(?:\\.\\d+){2,}" + // 20.10.2026, 1.2.3, 192.168.1.1
        "|(?<![\\d.,])\\d{1,3}\\.\\d{3}(?!\\d|\\.\\d)" + // 10.000
        "|(?<![\\d.,])(\\d+(?:,\\d+)+)(?!\\d)", // 3,5 or 1,25 (group 1; 1,234 is let through above)
)
private val MINUS_SIGN = Regex("([\\p{L}\\d]?)\u2212(?=\\d)")
private val CLOCK = Regex("(?<![\\d:])(\\d{1,2}):(\\d{2})(?![\\d:])")
private val FRACTION = Regex("(?<![\\d/.,])(\\d+)/(\\d+)(?![\\d/])")
private val DIGIT_GROUPS = Regex("\\d+(?:[-–]\\d+){2,}")
private val RANGE_DASH = Regex("(?<=\\d)[-–](?=\\d)")
private val NUMBER = Regex("(?<![\\p{L}\\d.])([$£€])?(\\d{1,3}(?:,\\d{3})+|\\d+)(\\.\\d+)?(st|nd|rd|th|'s|s)?(%)?(?![\\p{L}\\d])")

/**
 * English numbers in plain text as words, for a voice that reads characters (Supertonic):
 * clock times, fractions ("1/2" one half, "24/7" twenty four seven), digit ranges ("1914–1918"
 * nineteen fourteen to nineteen eighteen; three or more groups, a phone number, read as
 * separate numbers), cardinals, decimals, ordinals, money, percent, and years the way
 * num2words reads them. Everything else, accents included, stays as written.
 */
fun spellOutEnglishNumbers(text: String): String {
    if (text.none { it.isDigit() }) return text
    // Not clean English numbers (dates, versions, IPs, 10.000, 3,5, URLs, emails): left as digits.
    val out = StringBuilder()
    var at = 0
    for (m in NOT_ENGLISH_NUMBER.findAll(text)) {
        if (m.groups[1] != null && m.value.split(',').drop(1).all { it.length == 3 }) continue // 1,234,567
        out.append(spellOutPart(text.substring(at, m.range.first))).append(m.value)
        at = m.range.last + 1
    }
    return out.append(spellOutPart(text.substring(at))).toString()
}

private fun spellOutPart(text: String): String {
    if (text.none { it.isDigit() }) return text
    var t = MINUS_SIGN.replace(text) { m -> m.groupValues[1].let { if (it.isEmpty()) "minus " else "$it minus " } }
    t = CLOCK.replace(t) { m ->
        TextNormalizer.time(m.groupValues[1].toInt(), m.groupValues[2].toInt())?.joinToString(" ") ?: m.value
    }
    t = FRACTION.replace(t) { m -> fraction(m.groupValues[1], m.groupValues[2]) ?: "${m.groupValues[1]} ${m.groupValues[2]}" }
    t = DIGIT_GROUPS.replace(t) { m -> m.value.replace('-', ' ').replace('–', ' ') }
    t = RANGE_DASH.replace(t, " to ")
    return NUMBER.replace(t) { m ->
        val (currency, whole, fraction, suffix, percent) = m.destructured
        val words = TextNormalizer.number(whole + fraction + suffix, currency.firstOrNull(), naturalYears = true)
            ?: return@replace m.value
        words.joinToString(" ") { if (it.plural) plural(it.word) else it.word } + if (percent.isEmpty()) "" else " percent"
    }
}

private val DOTTED_WORD = Regex("(?<![\\p{L}.])(?:[Ee]\\.g|[Ii]\\.e)\\.")
private val DOTTED_ABBREVIATION = Regex("(?<![\\p{L}\\d.'])(\\p{L}+)\\.(?=(\\s*)(\\S*))")

/** As written for a voice that reads characters, where the lexicon's own entry is not a word. */
private val ABBREVIATION_TEXT = mapOf("etc" to "et cetera")

/**
 * Kokoro's English abbreviations ([TextNormalizer.abbreviation], [TextNormalizer.dottedWords])
 * as plain text, for a voice that reads characters (Supertonic): "Prof. Grant" Professor Grant,
 * "e.g." for example, "St. James" Saint James, "No. 5" number 5. Mr., Mrs. and Dr. stay as
 * written, as Kokoro's lexicon reads them. The full stop stays where it also ends the text,
 * or the sentence ("etc. Then").
 */
fun expandEnglishAbbreviations(text: String): String {
    val dotted = DOTTED_WORD.replace(text) { m ->
        val words = TextNormalizer.dottedWords.getValue(m.value.lowercase()).joinToString(" ")
        if (m.value.first().isUpperCase()) words.replaceFirstChar { it.uppercaseChar() } else words
    }
    return DOTTED_ABBREVIATION.replace(dotted) { m ->
        val (word, space, next) = m.destructured
        val key = word.lowercase()
        val spoken = ABBREVIATION_TEXT[key]
            ?: TextNormalizer.abbreviation(word, next.ifEmpty { null })?.takeIf { it != key }
            ?: return@replace m.value
        // The capital stays (Professor Grant, Baker Street), but "No. 5" is "number 5" mid-sentence.
        val cased = if (word.first().isUpperCase() && key != "no") spoken.replaceFirstChar { it.uppercaseChar() } else spoken
        val endsSentence = next.isEmpty() ||
            key in TextNormalizer.sentenceEndAbbreviations && next.first().isUpperCase()
        cased + when {
            endsSentence -> "."
            space.isEmpty() && next.first().isLetterOrDigit() -> " "
            else -> ""
        }
    }
}

/** 1/2 one half, 3/4 three quarters, 2/3 two thirds; null unless a proper fraction over 2 to 10. */
private fun fraction(numerator: String, denominator: String): String? {
    val a = numerator.toLongOrNull() ?: return null
    val b = denominator.toLongOrNull() ?: return null
    if (a < 1 || a >= b || b > 10) return null
    val unit = when (b) {
        2L -> "half"
        4L -> "quarter"
        else -> TextNormalizer.ordinal(b).single()
    }
    val units = if (a == 1L) unit else if (unit == "half") "halves" else unit + "s"
    return (TextNormalizer.cardinal(a) + units).joinToString(" ")
}

private fun plural(word: String) = when {
    word.endsWith("y") -> word.dropLast(1) + "ies"
    word.endsWith("x") || word.endsWith("s") -> word + "es"
    else -> word + "s"
}
