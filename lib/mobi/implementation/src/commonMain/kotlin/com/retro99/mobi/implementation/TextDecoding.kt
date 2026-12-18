package com.retro99.mobi.implementation

// Windows-1251 from 0x80 to 0xBF; 0xC0 to 0xFF are the Cyrillic letters in order, U+0410 on.
private const val CP1251_UPPER_HALF =
    "ЂЃ‚ѓ„…†‡€‰Љ‹ЊЌЋЏ" +
        "ђ‘’“”•–—\u0098™љ›њќћџ" +
        " ЎўЈ¤Ґ¦§Ё©Є«¬­®Ї" +
        "°±Ііґµ¶·ё№є»јЅѕї"

private fun cp1251(b: ByteArray) = CharArray(b.size) {
    val c = b[it].toInt() and 255
    when {
        c < 0x80 -> c.toChar()
        c < 0xC0 -> CP1251_UPPER_HALF[c - 0x80]
        else -> (0x0410 + c - 0xC0).toChar()
    }
}.concatToString()

// KOI8-R from 0x80 to 0xBF (box drawing and a few signs, ё and Ё at 0xA3 and 0xB3); 0xC0 to 0xFF are lower case letters, then capitals.
private const val KOI8R_UPPER_HALF =
    "─│┌┐└┘├┤┬┴┼▀▄█▌▐" + "░▒▓⌠■∙√≈≤≥\u00A0⌡°²·÷" + "═║╒ё╓╔╕╖╗╘╙╚╛╜╝╞" + "╟╠╡Ё╢╣╤╥╦╧╨╩╪╫╬©"
private const val KOI8R_LETTERS = "юабцдефгхийклмнопярстужвьызшэщчъ"

private fun koi8r(b: ByteArray) = CharArray(b.size) {
    val c = b[it].toInt() and 255
    when {
        c < 0x80 -> c.toChar()
        c < 0xC0 -> KOI8R_UPPER_HALF[c - 0x80]
        c < 0xE0 -> KOI8R_LETTERS[c - 0xC0]
        else -> KOI8R_LETTERS[c - 0xE0].uppercaseChar()
    }
}.concatToString()

// Windows-1250 from 0x80; the five bytes it leaves undefined stay as the control characters of the same number.
private const val CP1250_UPPER_HALF =
    "€\u0081‚\u0083„…†‡\u0088‰Š‹ŚŤŽŹ" + "\u0090‘’“”•–—\u0098™š›śťžź" + "\u00A0ˇ˘Ł¤Ą¦§¨©Ş«¬\u00AD®Ż" + "°±˛ł´µ¶·¸ąş»Ľ˝ľż" +
        "ŔÁÂĂÄĹĆÇČÉĘËĚÍÎĎ" + "ĐŃŇÓÔŐÖ×ŘŮÚŰÜÝŢß" + "ŕáâăäĺćçčéęëěíîď" + "đńňóôőö÷řůúűüýţ˙"

private fun cp1250(b: ByteArray) = CharArray(b.size) {
    val c = b[it].toInt() and 255
    if (c < 0x80) c.toChar() else CP1250_UPPER_HALF[c - 0x80]
}.concatToString()

// ISO-8859-2 (Latin-2): 0x80 to 0x9F are control characters; 0xC0 to 0xFF are the same letters as Windows-1250.
private const val LATIN2_A0_BF = "\u00A0Ą˘Ł¤ĽŚ§¨ŠŞŤŹ\u00ADŽŻ°ą˛ł´ľśˇ¸šşťź˝žż"

private fun latin2(b: ByteArray) = CharArray(b.size) {
    val c = b[it].toInt() and 255
    when {
        c < 0xA0 -> c.toChar()
        c < 0xC0 -> LATIN2_A0_BF[c - 0xA0]
        else -> CP1250_UPPER_HALF[c - 0x80]
    }
}.concatToString()

private fun utf16(b: ByteArray, from: Int, littleEndian: Boolean): String {
    val n = (b.size - from) / 2
    return CharArray(n) {
        val lo = b[from + 2 * it].toInt() and 255
        val hi = b[from + 2 * it + 1].toInt() and 255
        (if (littleEndian) lo or (hi shl 8) else (lo shl 8) or hi).toChar()
    }.concatToString()
}

private fun Byte.isAsciiLetter() = this in 'a'.code.toByte()..'z'.code.toByte() || this in 'A'.code.toByte()..'Z'.code.toByte()

/**
 * Whether the bytes above 0x7F read as Windows-1251 (Cyrillic) rather than 1252 (Western accents).
 * Cyrillic words are made of such bytes only, so most of them stand next to another; an accent
 * stands alone between letters of ASCII, and a Cyrillic word never touches an ASCII letter (Portuguese "ção é" is
 * mostly runs, but every one of them beside an ASCII letter). Judged on the first megabyte.
 */
internal fun looksLikeCp1251(b: ByteArray): Boolean {
    val end = minOf(b.size, 1 shl 20)
    var high = 0
    var inRun = 0
    var signs = 0 // 0x80 to 0xBF, where Polish and Czech keep many letters and Russian only ё
    var withAscii = 0 // a high byte beside an ASCII letter
    for (i in 0 until end) {
        if (b[i] >= 0) continue
        high++
        val c = b[i].toInt() and 255
        if (c < 0xC0 && c != 0xA8 && c != 0xB8) signs++
        if ((i > 0 && b[i - 1] < 0) || (i + 1 < end && b[i + 1] < 0)) inRun++
        if ((i > 0 && b[i - 1].isAsciiLetter()) || (i + 1 < end && b[i + 1].isAsciiLetter())) withAscii++
    }
    return high >= 4 && inRun * 2 >= high && signs * 4 < high && withAscii * 4 < high
}

private val CYRILLIC_COMMON_WIN = intArrayOf(0xEE, 0xE5, 0xE0, 0xE8, 0xED, 0xF2, 0xF1, 0xF0) // о е а и н т с р in Windows-1251
private val CYRILLIC_COMMON_KOI = intArrayOf(0xCF, 0xC5, 0xC1, 0xC9, 0xCE, 0xD4, 0xD3, 0xD2) // the same letters in KOI8-R

/**
 * Whether Cyrillic bytes (already judged by [looksLikeCp1251]) are KOI8-R rather than Windows-1251.
 * The eight commonest Russian letters are counted under each reading, in lower case and in capitals
 * (the capitals are 0x20 away), and the best of the four wins; a tie, or too few letters, stays 1251.
 * So all-caps text and short lines are not taken for KOI8-R.
 */
internal fun looksLikeKoi8r(b: ByteArray): Boolean {
    val count = IntArray(256)
    for (i in 0 until minOf(b.size, 1 shl 20)) count[b[i].toInt() and 255]++
    fun score(letters: IntArray, shift: Int) = letters.sumOf { count[it + shift] }
    val win = maxOf(score(CYRILLIC_COMMON_WIN, 0), score(CYRILLIC_COMMON_WIN, -0x20))
    val koi = maxOf(score(CYRILLIC_COMMON_KOI, 0), score(CYRILLIC_COMMON_KOI, 0x20))
    // A tie of short lowercase text: no capitals (KOI8-R 0xE0 and up) where Windows-1251 would be all capitals.
    return koi > win || (koi == win && koi > 0 && (0xE0..0xFF).all { count[it] == 0 })
}

// Letters each language writes beyond ASCII. A text is judged by the fewest letters outside any one language of its family.
private val CENTRAL_EUROPE = listOf("ąćęłńóśźż", "áéíóúýčďěňřšťůž", "áäéíóôúýčďĺľňŕšťž", "áéíóöőúüű", "čšž", "čćđšž", "ăâîşţșț")
private val WESTERN = listOf(
    "àâçèéêëîïôœùûüÿ", "äöüß", "áéíñóúü", "àáâãçéêíóôõú", "àèéìíòóùú", "åæøéáóö", "åäöé", "äöå", "éëïöüèäê", "áðéíóúýþæö",
)

// Characters 0x80 and up that are punctuation in every code page (quotes, dashes, euro, nbsp, guillemets, degree): they score nothing.
private const val PLAIN_SIGNS = "€‚„…†‡‰‹‘’“”•–—™›ƒˆ˜ ­«»°"
private const val MARKS = "¹²³®©¶§ªº" // follow a word as footnote and trademark marks
private const val NO_TEXT_SIGNS = "ˇ˘˛˝¨¸´" // accents on their own: in Windows-1250 and Latin-2 they stand where 1252 has ² ½ ¸ ¨ ´
private const val ODD_BEFORE_SOFT_VOWEL = "ľďťň" // Slovak and Czech write d t n l, not ď ť ň ľ, before e é i í ě

private fun isVowel(c: Char) = c in "aeouyAEOUYáéóúýÁÉÓÚÝ"

/**
 * How natural [text] reads for its family, from 0 (nothing odd) downwards. Only characters from 0x80 on count:
 * control characters (bytes the code page leaves empty); signs between letters, before a word or on their own (a mark
 * after a word, as in "note¹", costs nothing); letters that do not sit where the family's words have them (ì ù inside a word,
 * à è ì ù opening one, â î ñ or a capital Ê ending one, ã before anything but o e s, Polish ą ę opening a word or after a vowel,
 * a capital inside a lower case word, a one-letter word, ľ before e or i). A letter that some Western language writes in
 * that place costs nothing even where a Central European reading takes it for another letter: Catalan ò ï and French û
 * (ň ď ű), Portuguese lower case ê at the end of a word (ę), Icelandic ð in a text that ends words in it (Croatian đ never does) and þ opening a word (inside one it is a Romanian ţ; ý ÿ stay odd: Czech and Slovak ý read the same in both pages); and letters that no single language of the family writes together.
 */
internal fun latinScore(text: String, centralEurope: Boolean): Double {
    var cost = 0.0
    val letters = StringBuilder()
    // Icelandic ends words in ð (að við með); Croatian đ (also 0xF0) never does.
    val endsInEth = !centralEurope && text.indices.any { i -> text[i].lowercaseChar() == 'ð' && i > 0 && text[i - 1].isLetter() && !(i + 1 < text.length && text[i + 1].isLetter()) }
    for (i in text.indices) {
        val c = text[i]
        if (c.code < 0x80) continue
        val p = if (i > 0) text[i - 1] else ' '
        val q = if (i + 1 < text.length) text[i + 1] else ' '
        val pl = p.isLetter()
        val nl = q.isLetter()
        val lc = c.lowercaseChar()
        when {
            c.code < 0xA0 -> cost += 12.0 // the code page has nothing here
            c in PLAIN_SIGNS -> {}
            c.isLetter() -> {
                letters.append(lc)
                val odd = if (centralEurope) {
                    lc in "ĺŕ" || (lc in "ąę" && (!pl || isVowel(p))) || (!pl && !nl) || (lc in ODD_BEFORE_SOFT_VOWEL && q.lowercaseChar() in "eéiíě")
                } else {
                    (lc in "àèìù" && !pl && nl) || (lc in "ìù" && nl) || lc in "ýÿ" || (lc == 'ð' && !endsInEth) || (lc == 'þ' && pl) || (lc in "ïë" && !pl) ||
                        (lc in "âîñ" && pl && !nl) || (c == 'Ê' && pl && !nl) || (lc == 'õ' && q.lowercaseChar() != 'e') ||
                        (lc == 'ã' && nl && q.lowercaseChar() !in "oes")
                }
                if (odd) cost += 5.0
                if (centralEurope && c.isUpperCase() && pl && p.isLowerCase()) cost += 6.0
            }
            c in NO_TEXT_SIGNS -> cost += if (pl || nl) 8.0 else 3.0
            pl && nl -> cost += 2.0
            pl -> cost += if (c in MARKS) 0.0 else 6.0
            nl -> cost += if (c in "¿¡") 0.0 else 6.0
            else -> cost += 0.5
        }
    }
    val (languages, perLetter) = if (centralEurope) CENTRAL_EUROPE to 6.0 else WESTERN to 1.5
    val outside = if (letters.isEmpty()) 0 else languages.minOf { language -> letters.count { it !in language } }
    // š and ž sit on Latin-1 signs (¹ ¾) in Latin-2: a clean reading made of them is worth a little, so "šž" is not "¹¾".
    val bonus = if (centralEurope && cost == 0.0 && outside == 0) minOf(4, 2 * letters.count { it == 'š' || it == 'ž' }) else 0
    return bonus - cost - perLetter * outside
}

/**
 * Which single-byte code page the high bytes read best as: 1252 (Western), 1250 or 28592 (Central European).
 * Each is decoded and scored with [latinScore]; a Central European reading must beat 1252 by more than a few
 * points and not be odd throughout, so a text with one or two doubtful letters stays Western. A tie of 1250
 * and Latin-2 goes to 1250. A fragment of one letter ("ž.", a sign in 1252) cannot be told (QA-BUG-2104).
 */
internal fun guessLatinCodePage(b: ByteArray): Int {
    val head = if (b.size > 1 shl 20) b.copyOf(1 shl 20) else b
    val western = latinScore(decodeText(head, 1252L), centralEurope = false)
    val windows = latinScore(cp1250(head), centralEurope = true)
    val isoLatin2 = latinScore(latin2(head), centralEurope = true)
    val (page, best) = if (windows >= isoLatin2) 1250 to windows else 28592 to isoLatin2
    val high = head.count { it < 0 }
    return if (best > western + 4.5 && best >= -1.5 * high) page else 1252
}

internal fun looksLikeCp1250(b: ByteArray) = guessLatinCodePage(b) == 1250
internal fun looksLikeIso88592(b: ByteArray) = guessLatinCodePage(b) == 28592

/** Whether the bytes are valid UTF-8 and hold at least one multibyte sequence (so they are not plain ASCII). */
internal fun hasUtf8Multibyte(b: ByteArray): Boolean = b.any { it < 0 } && try {
    b.decodeToString(throwOnInvalidSequence = true)
    true
} catch (_: Exception) {
    false
}

private fun declaredSingleByte(declared: String?): Int? = when (declared?.lowercase()?.replace("_", "-")) {
    "windows-1251", "cp1251", "cp-1251", "win-1251" -> 1251
    "koi8-r", "koi8r" -> 20866
    "windows-1250", "cp1250", "cp-1250", "win-1250" -> 1250
    "iso-8859-2", "iso8859-2", "latin2", "latin-2", "iso-latin-2" -> 28592
    "windows-1252", "cp1252", "iso-8859-1", "latin1", "iso-8859-15" -> 1252
    else -> null
}

private fun guessSingleByte(b: ByteArray) = when {
    looksLikeCp1251(b) -> if (looksLikeKoi8r(b)) 20866 else 1251
    else -> guessLatinCodePage(b)
}

/**
 * A document's bytes as text. A byte order mark decides first (UTF-8, UTF-16); then a single-byte
 * encoding the file declares (FB2 and HTML say so); then valid UTF-8; and when it is not UTF-8,
 * Windows-1251, KOI8-R, ISO-8859-2, Windows-1250 or Windows-1252 by the byte patterns. Never fails: the worst is some wrong letters.
 */
internal fun decodeDocument(b: ByteArray, declared: String? = null): String {
    fun u(i: Int) = b[i].toInt() and 255
    if (b.size >= 3 && u(0) == 0xEF && u(1) == 0xBB && u(2) == 0xBF) return b.decodeToString(3, b.size)
    if (b.size >= 2 && u(0) == 0xFF && u(1) == 0xFE) return utf16(b, 2, littleEndian = true)
    if (b.size >= 2 && u(0) == 0xFE && u(1) == 0xFF) return utf16(b, 2, littleEndian = false)
    val single = declaredSingleByte(declared)
    val isUtf8 = single == null && (b.none { it < 0 } || try {
        b.decodeToString(throwOnInvalidSequence = true)
        true
    } catch (_: Exception) {
        false
    })
    return when {
        isUtf8 -> b.decodeToString()
        else -> when (single ?: guessSingleByte(b)) {
            1251 -> cp1251(b)
            20866 -> koi8r(b)
            1250 -> cp1250(b)
            28592 -> latin2(b)
            else -> decodeText(b, 1252L)
        }
    }
}
