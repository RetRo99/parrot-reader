package com.retro99.reader.ui.bridge

/**
 * What Readium is given for the reader settings, on all three platforms: Android
 * (toEpubPreferences), the iPhone bridge (through [EpubReaderSettings]) and the web
 * (readerPreferencesJson). Each only names the values in its Readium's types.
 */
internal object ReadiumChoices {
    /** The font family: null for "default", which keeps the book's own. */
    fun fontFamily(family: String): String? = family.takeUnless { it == "default" }

    /** The weight override, a factor of the book's own: null at 1.0, the book's own weight. */
    fun fontWeight(weight: Double): Double? = weight.takeUnless { it == 1.0 }

    /**
     * The phones' pageMargins, a factor of Readium's own side margin: 16 dp is 1.0, kept within 0
     * to 4. Top and bottom margins are the page view's padding.
     */
    fun pageMargins(marginHorizontal: Int): Double = (marginHorizontal / 16.0).coerceIn(0.0, 4.0)

    /**
     * Readium web's textAlign for an alignment [name] (ReaderTextAlignUi), and the glue's own
     * "align" for the two it lacks: centre, and end, which a right-to-left book puts on the left
     * (Readium web has only start, left, right and justify).
     */
    fun webTextAlign(name: String): Pair<String, String?> = when (name) {
        "JUSTIFY" -> "justify" to null
        "CENTER" -> "start" to "center"
        "END" -> "start" to "end"
        else -> "start" to null
    }
}

/** On iPhone, let the reader hyphenate justified prose or prose whose alignment comes from the book. */
fun readerPrefersHyphensOnPhone(textAlign: String, phone: Boolean, publisherStyles: Boolean = false): Boolean =
    phone && (textAlign == "JUSTIFY" || publisherStyles)
