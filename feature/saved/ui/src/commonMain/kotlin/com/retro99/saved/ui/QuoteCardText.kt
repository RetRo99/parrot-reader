package com.retro99.saved.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey

/** The card's export shapes: Square for posts, Story (9:16) for stories. [cutWeight] is the most text it keeps. */
enum class QuoteCardFormat(val widthPx: Int, val heightPx: Int, val cutWeight: Int, internal val maxFont: Int, internal val maxFontLong: Int) {
    Square(1080, 1080, 400, 19, 15),
    Story(1080, 1920, 560, 24, 18),
}

/** The card is laid out 300 units wide; its height in the same units. */
internal fun quoteCardHeightUnits(format: QuoteCardFormat): Float = 300f * format.heightPx / format.widthPx

/** The format the quote card last used on this device; Square at first. */
fun Preferences.lastQuoteCardFormat(): QuoteCardFormat =
    QuoteCardFormat.entries.firstOrNull { it.name == getStringOrNull(PreferencesKey.QuoteCardFormat) } ?: QuoteCardFormat.Square

fun Preferences.rememberQuoteCardFormat(format: QuoteCardFormat) = putString(PreferencesKey.QuoteCardFormat, format.name)

private const val ZWJ = 0x200D
private const val SPACE_TRAIL = " ,;:.-—–，。、；：،؛"

/** One user-perceived character: where it starts in the string and how much room it takes (wide ones count double). */
private class Cluster(val start: Int, val weight: Int)

private fun isRegionalIndicator(cp: Int) = cp in 0x1F1E6..0x1F1FF

/**
 * Marks that belong to the letter before them, by Unicode category (accents, Arabic, Hebrew, Indic and Thai vowel
 * signs and tone marks, keycap and combining enclosures) plus joiners, variation selectors, skin tones, tags,
 * and the two Thai and Lao "am" vowels, which are letters that still take the consonant before them.
 */
private fun isExtender(cp: Int): Boolean {
    if (cp == ZWJ || cp in 0xFE00..0xFE0F || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F || cp in 0xE0100..0xE01EF || cp == 0x0E33 || cp == 0x0EB3) return true
    if (cp > 0xFFFF) return false
    return when (cp.toChar().category) {
        CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK -> true
        else -> false
    }
}

/** Indic viramas: the consonant after one is part of the same conjunct (क्ष). */
private fun isVirama(cp: Int) = cp == 0x094D || cp == 0x09CD || cp == 0x0A4D || cp == 0x0ACD || cp == 0x0B4D || cp == 0x0BCD ||
    cp == 0x0C4D || cp == 0x0CCD || cp == 0x0D4D || cp == 0x1039

private fun isIndicLetter(cp: Int) = cp in 0x0900..0x0DFF && cp <= 0xFFFF && cp.toChar().isLetter()

private const val HANGUL_L = 1
private const val HANGUL_V = 2
private const val HANGUL_T = 3
private const val HANGUL_LV = 4
private const val HANGUL_LVT = 5

/** Conjoining jamo and composed syllables, which stack into one syllable block when they follow each other. */
private fun hangulKind(cp: Int) = when (cp) {
    in 0x1100..0x115F, in 0xA960..0xA97C -> HANGUL_L
    in 0x1160..0x11A7, in 0xD7B0..0xD7C6 -> HANGUL_V
    in 0x11A8..0x11FF, in 0xD7CB..0xD7FB -> HANGUL_T
    in 0xAC00..0xD7A3 -> if ((cp - 0xAC00) % 28 == 0) HANGUL_LV else HANGUL_LVT
    else -> 0
}

private fun hangulJoins(before: Int, after: Int) = when (before) {
    HANGUL_L -> after == HANGUL_L || after == HANGUL_V || after == HANGUL_LV || after == HANGUL_LVT
    HANGUL_LV, HANGUL_V -> after == HANGUL_V || after == HANGUL_T
    HANGUL_LVT, HANGUL_T -> after == HANGUL_T
    else -> false
}

/** Two half-ems for CJK, Hangul, full-width forms and emoji; one for everything else. */
private fun weightOf(cp: Int) = when (cp) {
    in 0x1100..0x115F, in 0x2E80..0xA4CF, in 0xAC00..0xD7A3, in 0xF900..0xFAFF, in 0xFE30..0xFE6F,
    in 0xFF00..0xFF60, in 0xFFE0..0xFFE6, in 0x20000..0x3FFFD,
    in 0x1F1E6..0x1FAFF, in 0x2600..0x27BF -> 2
    else -> 1
}

private fun clusters(text: String): List<Cluster> {
    val result = ArrayList<Cluster>(text.length)
    var i = 0
    var previous = -1
    var riInCluster = 0
    while (i < text.length) {
        val cp = if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            0x10000 + ((text[i].code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00)
        } else text[i].code
        val joins = result.isNotEmpty() && (
            isExtender(cp) || previous == ZWJ || (isRegionalIndicator(cp) && riInCluster == 1) ||
                (isVirama(previous) && isIndicLetter(cp)) || hangulJoins(hangulKind(previous), hangulKind(cp))
            )
        if (joins) {
            riInCluster = if (isRegionalIndicator(cp) && riInCluster == 1) 2 else riInCluster
        } else {
            result.add(Cluster(i, weightOf(cp)))
            riInCluster = if (isRegionalIndicator(cp)) 1 else 0
        }
        previous = cp
        i += if (cp > 0xFFFF) 2 else 1
    }
    return result
}

/** How many user-perceived characters the text has. */
internal fun quoteCardClusterCount(text: String): Int = clusters(text).size

/**
 * The text of a selection that runs across chapters (or other parts), as one quote: each part's
 * lines folded into one, blank parts dropped, parts joined by a space.
 */
internal fun joinQuoteParts(parts: List<String>): String =
    parts.map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString(" ")

/** How much room the text takes: wide characters and emoji count double, a letter with its marks counts once. */
internal fun quoteCardWeight(text: String): Int = clusters(text).sumOf { it.weight }

/** The quote as the card shows it: one line of text, cut whole-character with "…" past the format's limit. */
internal fun quoteCardText(quote: String, format: QuoteCardFormat = QuoteCardFormat.Square): String {
    val text = quote.replace(Regex("\\s+"), " ").trim()
    val all = clusters(text)
    if (all.sumOf { it.weight } <= format.cutWeight) return text
    var weight = 0
    var cut = text.length
    for (cluster in all) {
        if (weight + cluster.weight > format.cutWeight) { cut = cluster.start; break }
        weight += cluster.weight
    }
    // Back to the last space when it is near (words stay whole); CJK and unbroken runs are cut at the character.
    val end = if (text[cut] == ' ') cut else text.lastIndexOf(' ', cut).takeIf { it > cut * 7 / 10 } ?: cut
    return text.take(end).trimEnd { it in SPACE_TRAIL } + "…"
}

internal fun isLongQuote(cardText: String) = quoteCardWeight(cardText) > QUOTE_CARD_LONG

/** True when the first letter with a direction is Hebrew or Arabic: the card then lays out right to left. */
internal fun quoteCardIsRtl(text: String): Boolean {
    for (ch in text) {
        val c = ch.code
        if (c in 0x0590..0x08FF || c in 0xFB1D..0xFDFF || c in 0xFE70..0xFEFF) return true
        if (ch.isLetter()) return false
    }
    return false
}

private const val TEXT_WIDTH_UNITS = 248.0
private const val CHROME_UNITS = 144f // padding, mark, rule and footer around the text

/** The biggest type size (the card's units) at which the text is expected to fit; the card's own auto-size has the last word. */
internal fun quoteCardMaxFont(text: String, format: QuoteCardFormat): Int {
    val weight = quoteCardWeight(text)
    val top = if (weight > QUOTE_CARD_LONG) format.maxFontLong else format.maxFont
    val height = quoteCardHeightUnits(format) - CHROME_UNITS
    for (size in top downTo QUOTE_CARD_MIN_FONT + 1) {
        val lines = kotlin.math.ceil(weight * 0.57 * size / TEXT_WIDTH_UNITS).toInt().coerceAtLeast(1)
        if (lines * size * 1.42 <= height) return size
    }
    return QUOTE_CARD_MIN_FONT
}

internal const val QUOTE_CARD_MIN_FONT = 9

private fun Color.scaled(factor: Float) = Color(red * factor, green * factor, blue * factor)

/** The cover's colour darkened until the card's light ink reads at AA-large contrast of 7 or better; hue is kept. */
internal fun coverGround(dominant: Color): Color {
    var ground = dominant.copy(alpha = 1f)
    var guard = 0
    while (ground.luminance() > 0.06f && guard++ < 80) ground = ground.scaled(0.92f)
    return ground
}

private val TitleGrounds = listOf(
    Color(0xFF7A2E1A), Color(0xFF1F4A47), Color(0xFF3D3358), Color(0xFF5A4A1E), Color(0xFF2B3F5C), Color(0xFF55303E), Color(0xFF2F4B2A),
)

/** A book without a cover still gets a ground of its own: one of a few deep colours, always the same for a title. */
internal fun titleGround(title: String): Color = TitleGrounds[(title.hashCode().toLong() and 0x7fffffff).toInt() % TitleGrounds.size]

/** What a clip of the quote will hold: whole sentences up to [capMs], the first one cut when it alone is longer. */
data class ClipPlan(val sentences: Int, val totalMs: Long, val truncatedFirst: Boolean, val droppedSome: Boolean)

const val QUOTE_CLIP_MAX_MS = 60_000L

fun planClip(durationsMs: List<Long>, capMs: Long = QUOTE_CLIP_MAX_MS): ClipPlan {
    val spoken = durationsMs.filter { it > 0 }
    var total = 0L
    var count = 0
    for (duration in spoken) {
        if (total + duration > capMs) {
            if (count == 0) return ClipPlan(1, capMs, truncatedFirst = true, droppedSome = spoken.size > 1)
            return ClipPlan(count, total, truncatedFirst = false, droppedSome = true)
        }
        total += duration
        count++
    }
    return ClipPlan(count, total, truncatedFirst = false, droppedSome = false)
}
