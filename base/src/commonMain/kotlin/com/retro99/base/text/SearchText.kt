package com.retro99.base.text

/**
 * [this] lowercase with accents dropped, one char for one char, so a match's range in the folded
 * text is the same range in the original ("Zoë" -> "zoe", "Ș" -> "s", "æ" -> "a").
 */
fun String.foldForSearch(): String = buildString(length) {
    for (char in this@foldForSearch) append(char.foldForSearch())
}

/** [this] lowercase with its accent dropped. */
fun Char.foldForSearch(): Char {
    val lower = lowercaseChar()
    return ACCENT_FOLD[lower] ?: lower
}

/** Whether [this] holds what the user typed, ignoring case, accents and the spaces around [query]. */
fun String?.containsSearch(query: String): Boolean =
    this != null && foldForSearch().contains(query.trim().foldForSearch())

fun String.collapseWhitespace(): String = replace(WHITESPACE, " ").trim()

private val WHITESPACE = Regex("\\s+")

private val ACCENT_FOLD: Map<Char, Char> = buildMap {
    fun bind(chars: String, to: Char) = chars.forEach { put(it, to) }
    bind("àáâãäåāăąǎǡǻȁȃȧæ", 'a')
    bind("çćĉċč", 'c')
    bind("ďđð", 'd')
    bind("èéêëēĕėęěȅȇȩ", 'e')
    bind("ĝğġģ", 'g')
    bind("ĥħ", 'h')
    bind("ìíîïĩīĭįıǐ", 'i')
    bind("ĵ", 'j')
    bind("ķ", 'k')
    bind("ĺļľŀł", 'l')
    bind("ñńņňŉŋ", 'n')
    bind("òóôõöøōŏőǒǫǭǿœ", 'o')
    bind("ŕŗř", 'r')
    bind("śŝşšșß", 's')
    bind("ţťŧț", 't')
    bind("ùúûüũūŭůűųǔǖǘǚǜ", 'u')
    bind("ŵ", 'w')
    bind("ýÿŷ", 'y')
    bind("źżž", 'z')
}
