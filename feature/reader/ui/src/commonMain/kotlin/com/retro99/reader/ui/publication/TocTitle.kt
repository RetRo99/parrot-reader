package com.retro99.reader.ui.publication

/**
 * Some books' own Contents run a heading word into its number: Pride and Prejudice's NCX
 * says "CHAPTERXXVII.". This puts the space back; any other title is left as the book wrote it.
 */
internal fun tocTitle(raw: String): String = RUN_TOGETHER_HEADING.replace(raw, "$1 $2")

private val RUN_TOGETHER_HEADING = Regex("""\b(CHAPTER|Chapter|PART|Part|BOOK|Book|VOLUME|Volume)([IVXLCDM]+\b|\d)""")
