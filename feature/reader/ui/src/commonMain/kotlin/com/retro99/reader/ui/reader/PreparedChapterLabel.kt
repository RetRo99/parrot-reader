package com.retro99.reader.ui.reader

/**
 * What a chapter is called wherever it is prepared: the queue's rows and Now card, the
 * notifications, the Listening sheet's chapter-audio row (the designer's answer 6).
 *
 * Audio is prepared per file, and one file can hold several Contents entries (Pride and
 * Prejudice puts five chapters in one). Such a file is named by the range from its first
 * to its last entry, "Chapter Xxxi – Chapter Xxxv", or "<first> and <n> more" when either
 * end is too long for a range to fit on one line. All-caps labels are title-cased for
 * display only. [range] and [more] put the words in, so this stays a pure function.
 *
 * Null when no Contents entry points into the file.
 */
internal fun preparedChapterLabel(
    contents: List<Pair<String, String>>,
    chapterHref: String,
    range: (first: String, last: String) -> String,
    more: (first: String, count: Int) -> String,
): String? {
    val file = normaliseTocHref(chapterHref)
    val titles = contents
        .filter { (href, _) -> normaliseTocHref(href) == file }
        .map { (_, title) -> displayChapterTitle(title) }
        .filter { title -> title.isNotEmpty() }
    // A label's own closing full stop ("CHAPTER XXXI.") reads as stray punctuation in a
    // name, and as a full stop in the middle of a range.
    val first = titles.firstOrNull()?.removeSuffix(".") ?: return null
    if (titles.size == 1) return first
    val last = titles.last().removeSuffix(".")
    return if (first.length > RANGE_TITLE_MAX || last.length > RANGE_TITLE_MAX) {
        more(first, titles.size - 1)
    } else {
        range(first, last)
    }
}

/** The designer's "about 24 characters". */
private const val RANGE_TITLE_MAX = 24

/** "CHAPTER XXXI." becomes "Chapter Xxxi."; a label with any lower-case letter is kept. */
private fun displayChapterTitle(title: String): String {
    val trimmed = title.trim()
    if (trimmed.none(Char::isLetter) || trimmed.any(Char::isLowerCase)) return trimmed
    return trimmed.lowercase().split(' ').joinToString(" ") { word ->
        val index = word.indexOfFirst(Char::isLetter)
        if (index < 0) word else word.substring(0, index) + word[index].uppercaseChar() + word.substring(index + 1)
    }
}
