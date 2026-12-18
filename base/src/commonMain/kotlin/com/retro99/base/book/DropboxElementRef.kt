package com.retro99.base.book

/**
 * What Parrot Cloud is told about the element a Dropbox book's place starts in (QA-BUG-0683): never its id (`#emma-ch5` can hold
 * words of the book) but `el:<index>-<count>`, the element's position among the chapter's elements that have an id, and how many
 * there are. Written with only the characters the server's selector check lets through. A phone whose chapter has another count
 * resolves nothing and the place opens by its progression, as with [DropboxChapterRef].
 */
object DropboxElementRef {
    private val REF = Regex("^el:(0|[1-9][0-9]{0,5})-([1-9][0-9]{0,5})$")

    fun isRef(selector: String?): Boolean = selector != null && REF.matches(selector)

    /** The reference of an id selector (`#p12`) among [ids] (the chapter's element ids in document order); null when it names none. */
    fun of(selector: String, ids: List<String>): String? {
        if (isRef(selector)) return selector
        val index = ids.indexOf(selector.trim().takeIf { it.startsWith("#") }?.drop(1)).takeIf { it >= 0 } ?: return null
        return "el:$index-${ids.size}"
    }

    /** The id selector [ref] stands for in a chapter whose ids are [ids]; null when none does or the chapter has another count. */
    fun resolve(ref: String, ids: List<String>): String? {
        val (index, count) = REF.matchEntire(ref)?.destructured ?: return null
        return if (count.toInt() == ids.size) ids.getOrNull(index.toInt())?.let { "#$it" } else null
    }

    /** The ids of the elements of a chapter's XHTML, in document order, repeats left out. */
    fun idsOf(xhtml: String): List<String> =
        Regex("""\sid\s*=\s*["']([^"']+)["']""").findAll(xhtml).map { it.groupValues[1] }.distinct().toList()
}
