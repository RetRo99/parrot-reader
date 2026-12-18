package com.retro99.base.book

import com.retro99.base.text.chapterHrefKey
import com.retro99.base.text.sameChapterHref

/**
 * What Parrot Cloud is told about the chapter of a Dropbox book's place or saved item (QA-BUG-0561): never the chapter file's
 * path, whose name can hold words of the book, but `ch:`, the file's position in the book's reading order and the length of that order (`ch:4/12`). A Dropbox
 * book is known by its content, so every phone with the same file has the same reading order and finds the file again ([resolve]);
 * a phone whose order has another length (the file was replaced in place, or its copy is stale) resolves nothing and the place
 * opens by progression. The numbers say nothing a dictionary could undo. Nothing shipped without the count: `ch:4` is no reference. [UNKNOWN] stands for a chapter this phone could not place (its copy is gone): it
 * resolves to nothing, and the place opens by its progression.
 *
 * Round 2 sent `ch:` and 24 hex, a hash of the book key and the file name, which a dictionary of chapter names reversed. It
 * never shipped: such a value is no reference, and a place holding one goes out again as [UNKNOWN].
 */
object DropboxChapterRef {
    const val UNKNOWN = "ch:none"
    private val INDEX = Regex("^ch:(0|[1-9][0-9]{0,5})/([1-9][0-9]{0,5})$")

    fun isRef(href: String?): Boolean = href != null && (href == UNKNOWN || INDEX.matches(href))

    fun isKnown(href: String?): Boolean {
        val (index, count) = href?.let(INDEX::matchEntire)?.destructured ?: return false
        return index.toInt() < count.toInt()
    }

    /**
     * The reference of [href] in [readingOrder]: [href] itself when it is a reference already (one this phone could not resolve
     * goes out as it came), null when [href] names no entry of [readingOrder].
     */
    fun of(href: String, readingOrder: List<String>): String? {
        if (isRef(href)) return href
        val file = chapterHrefKey(href).ifEmpty { return null }
        // The same file, else one whose path ends with the other (a reader's href can be relative to the package folder).
        val index = readingOrder.indexOfFirst { entry -> chapterHrefKey(entry) == file }.takeIf { it >= 0 }
            ?: readingOrder.indexOfFirst { entry -> sameChapterHref(entry, href) }
        return if (index >= 0) "ch:$index/${readingOrder.size}" else null
    }

    /**
     * The entry of [readingOrder] that [ref] stands for; null when none does, and when [readingOrder] has another size than the
     * one the reference was made in (a file replaced in place, or a stale copy: the same index would be a wrong but valid chapter).
     */
    fun resolve(ref: String, readingOrder: List<String>): String? {
        val (index, count) = INDEX.matchEntire(ref)?.destructured ?: return null
        return if (count.toInt() == readingOrder.size) readingOrder.getOrNull(index.toInt()) else null
    }

    /**
     * The chapter file [href] names in a copy whose reading order is [readingOrder]: [href] itself when it is a path, the entry a
     * reference stands for, null when a reference stands for none (the place then opens by its progression).
     */
    fun fileOf(href: String, readingOrder: List<String>): String? =
        if (isRef(href)) resolve(href, readingOrder) else href
}
