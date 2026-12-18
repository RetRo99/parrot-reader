package com.retro99.base

/**
 * Address of a cover the reader picked for a book (WP6). The image loader reads its bytes from
 * the profile's database; [version] changes with every save, so the address is also its cache key.
 */
object CoverOverrideUrl {
    const val PREFIX = "parrot-cover:"

    /** [editKey] is the edit's [BookEditKey]. */
    fun of(editKey: String, version: Long): String = "$PREFIX$version:$editKey"

    /** The edit key of an address made by [of], or null for any other string. */
    fun parse(url: String): String? {
        if (!url.startsWith(PREFIX)) return null
        return url.removePrefix(PREFIX).substringAfter(':', "").takeIf { it.isNotEmpty() }
    }

    fun isOverride(data: Any?): Boolean = (data as? String)?.startsWith(PREFIX) == true
}
