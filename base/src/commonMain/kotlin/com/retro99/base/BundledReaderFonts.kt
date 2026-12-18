package com.retro99.base

/**
 * A reader font Parrot ships with: Android's assets `reader-fonts/bundled/`, the iPhone app's
 * `reader-fonts/` and the web's `reader-fonts/` hold [file] (and [boldFile]).
 */
data class BundledReaderFont(
    /** The CSS family, also the stored and synced font_family value. */
    val cssFamily: String,
    val file: String,
    /** The file's wght axis (fvar min..max) when it is variable; null for a static regular file. */
    val weights: IntRange? = null,
    /** A static bold file for a static family, so bold is not faked. */
    val boldFile: String? = null,
) {
    /** The settings list's id: "Source Serif 4" -> "source_serif_4". */
    val id: String get() = cssFamily.lowercase().replace(' ', '_')
}

/** The one list of bundled reader fonts, in the order the font chips show them. */
val bundledReaderFonts = listOf(
    BundledReaderFont("Droid Sans", "DroidSans.ttf", boldFile = "DroidSans-Bold.ttf"),
    BundledReaderFont("Atkinson Hyperlegible", "AtkinsonHyperlegible-Regular.ttf"),
    BundledReaderFont("Literata", "Literata.ttf", 200..900),
    BundledReaderFont("Merriweather", "Merriweather.ttf", 300..900),
    BundledReaderFont("Source Serif 4", "SourceSerif4.ttf", 200..900),
    BundledReaderFont("Noto Sans", "NotoSans.ttf", 100..900),
    BundledReaderFont("Noto Serif", "NotoSerif.ttf", 100..900),
)
