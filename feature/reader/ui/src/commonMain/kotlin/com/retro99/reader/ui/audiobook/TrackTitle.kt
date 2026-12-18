package com.retro99.reader.ui.audiobook

private val YEAR_OR_DECIMAL = Regex("^((1\\d|20)\\d\\d(\\D|$)|\\d+\\.\\d)")

/**
 * A track's title from its file name: no extension, no leading number and its dash or dot; blank when the name is only a number.
 * A name that opens with a year (1984, 2001 A Space Odyssey) or a decimal (3.5 Notes) is a title, not a track number.
 */
internal fun trackTitleFromFileName(name: String): String {
    val base = name.substringBeforeLast('.')
    return if (YEAR_OR_DECIMAL.containsMatchIn(base)) base else base.replace(Regex("^\\d+[\\s._-]*"), "")
}

/** Only strip a prefix that repeats the number already shown in the player. */
internal fun String.withoutRepeatedTrackNumber(number: Int): String {
    val digits = takeWhile(Char::isDigit)
    val rest = drop(digits.length)
    return if (digits.toIntOrNull() == number && (rest.isEmpty() || rest.first() in " -_–—")) {
        rest.trimStart(' ', '-', '_', '–', '—')
    } else this
}
