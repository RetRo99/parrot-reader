package com.retro99.books.domain

/**
 * The title a file with no title of its own gets: its name without the extension, with `_` as spaces and, unless a
 * comic keeps its "Spider-Man", `-` too. The same on every platform (QA-BUG-2927).
 */
fun titleFromFileName(fileName: String, hyphensAsSpaces: Boolean = true): String {
    val stem = fileName.substringBeforeLast('.')
    val spaced = stem.replace('_', ' ').let { if (hyphensAsSpaces) it.replace('-', ' ') else it }
    return spaced.trim().ifBlank { stem.ifBlank { fileName } }
}
