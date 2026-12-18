package com.retro99.base

/**
 * A book's language tag as a lowercase ISO 639-1 code, by its primary subtag: "fr-CA", "fre",
 * "fra" and "French" are "fr". A three-letter code with no two-letter twin stays as it is
 * ("fil" is Filipino, not Finnish). Null when blank.
 */
fun bookLanguageCode(tag: String?): String? {
    val primary = tag?.trim()?.substringBefore(' ')?.substringBefore('-')?.substringBefore('_')?.lowercase()
        ?.takeIf { it.isNotEmpty() } ?: return null
    return LANGUAGE_ALIASES[primary] ?: primary
}

/** Whether [tag] names English ("en-GB", "eng", "English"). */
fun isEnglish(tag: String?): Boolean = bookLanguageCode(tag) == "en"

// shortcut: ISO 639-2 B/T codes and English names of the languages Parrot reads aloud, defines
// or recaps, not all of ISO 639-2; add a row when a book's tag shows up unmapped.
private val LANGUAGE_ALIASES: Map<String, String> = """
    en eng english
    fr fre fra french français francais
    de ger deu german deutsch
    es spa spanish español espanol castellano
    it ita italian italiano
    pt por portuguese português portugues
    nl dut nld dutch nederlands
    ru rus russian
    uk ukr ukrainian
    pl pol polish polski
    cs cze ces czech
    sk slo slk slovak
    sl slv slovenian slovene
    hr hrv croatian
    sr srp serbian
    bg bul bulgarian
    ro rum ron romanian
    hu hun hungarian
    fi fin finnish
    sv swe swedish svenska
    da dan danish dansk
    no nor norwegian norsk
    et est estonian
    lv lav latvian
    lt lit lithuanian
    el gre ell greek
    tr tur turkish
    ar ara arabic
    he heb hebrew
    hi hin hindi
    id ind indonesian
    vi vie vietnamese
    ja jpn japanese
    ko kor korean
    zh chi zho chinese
    la lat latin
    ca cat catalan
""".trimIndent().lines().flatMap { row ->
    val names = row.split(' ')
    names.drop(1).map { alias -> alias to names.first() }
}.toMap()
