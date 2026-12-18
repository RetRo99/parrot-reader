package com.retro99.books.domain.model.links

/** Copies of one book on different sources. A copy belongs to at most one link. */
data class BookLink(val linkId: String, val members: Set<CopyKey>) {
    companion object {
        /** A stored link. A member this app version can't read (a source added later) is ignored. */
        fun fromStored(linkId: String, members: List<String>): BookLink =
            BookLink(linkId, members.mapNotNull { member -> CopyKey.parse(member) }.toSet())
    }
}
