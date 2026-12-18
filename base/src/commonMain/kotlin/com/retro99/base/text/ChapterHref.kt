package com.retro99.base.text

/**
 * Decodes `%XX` escapes as UTF-8 bytes. Anything else, a bad or cut-off escape included,
 * stays as written.
 */
fun percentDecode(text: String): String {
    if ('%' !in text) return text
    val bytes = ArrayList<Byte>(text.length)
    var index = 0
    while (index < text.length) {
        val char = text[index]
        if (char == '%' && index + 2 < text.length) {
            val high = hexValue(text[index + 1])
            val low = hexValue(text[index + 2])
            if (high != null && low != null) {
                bytes.add(((high shl 4) or low).toByte())
                index += 3
                continue
            }
        }
        for (byte in char.toString().encodeToByteArray()) bytes.add(byte)
        index += 1
    }
    return bytes.toByteArray().decodeToString()
}

private fun hexValue(char: Char): Int? = when (char) {
    in '0'..'9' -> char - '0'
    in 'a'..'f' -> char - 'a' + 10
    in 'A'..'F' -> char - 'A' + 10
    else -> null
}

/**
 * The form two chapter hrefs are compared in: fragment and query dropped, percent-escapes
 * decoded, `.`/`..`/empty segments resolved. Leading `..` segments are dropped, so paths that
 * differ only in an unresolvable relative prefix still match. For comparing only: stored keys
 * (prepared read-aloud folders, chapter history rows) keep their own form.
 */
fun chapterHrefKey(href: String): String {
    val path = percentDecode(href.substringBefore('#').substringBefore('?'))
    val resolved = mutableListOf<String>()
    for (segment in path.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (resolved.isNotEmpty()) resolved.removeAt(resolved.lastIndex)
            else -> resolved.add(segment)
        }
    }
    return resolved.joinToString("/")
}

/** Whether two hrefs name the same file: the same [chapterHrefKey], or one path ending with the other. */
fun sameChapterHref(first: String, second: String): Boolean {
    val a = chapterHrefKey(first)
    val b = chapterHrefKey(second)
    return a == b || a.endsWith("/$b") || b.endsWith("/$a")
}

/** Index of the file [href] names: the same [chapterHrefKey] first, then one path ending with the other; -1 when none. */
fun List<String>.indexOfChapterHref(href: String): Int {
    val wanted = chapterHrefKey(href)
    if (wanted.isEmpty()) return -1
    val keys = map(::chapterHrefKey)
    return keys.indexOf(wanted).takeIf { it >= 0 }
        ?: keys.indexOfFirst { it.endsWith("/$wanted") || wanted.endsWith("/$it") }
}
