package com.retro99.translations

/** The languages the app's strings are translated into: one `values-<tag>` folder each, and every test covers them all. */
internal val translatedLanguages = listOf("de", "es", "fr", "pt", "it", "sl", "nl", "pl", "sv", "da", "nb", "fi", "cs", "hu", "ro", "uk", "ru", "tr", "el", "hr")

/** The plural forms a language's grammar needs (CLDR) where "one" and "other" are not all of them. */
internal val pluralForms = mapOf(
    "sl" to setOf("one", "two", "few", "other"),
    "pl" to setOf("one", "few", "many", "other"),
    "cs" to setOf("one", "few", "many", "other"),
    "ro" to setOf("one", "few", "other"),
    "uk" to setOf("one", "few", "many", "other"),
    "ru" to setOf("one", "few", "many", "other"),
    "hr" to setOf("one", "few", "other"),
)

/** Languages whose "one" form is also used for 21 or 101, so it shows the number where English may write "1". */
internal val oneAlsoMeansMore = setOf("sl", "uk", "ru", "hr")

/** Languages whose word for "chapter" is the same after 1 and after 5, so the two forms of the chapter count read alike. */
internal val chapterReadsTheSameForOneAndMany = setOf("de", "sv", "hu", "tr")
