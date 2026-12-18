package com.retro99.hardcover

/** What to tell Hardcover about one book, decided from Parrot's side and what was sent before. Pure. */
internal object HardcoverPlan {
    /** "Rating removed" in [HardcoverPush.rating]. */
    const val RATING_REMOVED = -1.0

    /** How far along Hardcover's statuses are; Paused and Did not finish count as "not yet reading", Ignored is never moved. */
    fun rank(status: Int): Int = when (status) {
        Hardcover.STATUS_WANT_TO_READ, 4, 5 -> 1
        Hardcover.STATUS_READING -> 2
        Hardcover.STATUS_READ -> 3
        else -> Int.MAX_VALUE
    }

    /** Whether Hardcover's [current] status should be moved to [target]: only forward, never back and never off Ignored. */
    fun shouldSetStatus(current: Int, target: Int): Boolean = rank(target) > rank(current)

    fun target(reading: HardcoverReading): Int = Hardcover.targetStatus(reading.progress, reading.finished)

    /** The rating the reader chose in a form Hardcover takes: a half step from 0.5 to 5, null for none. */
    fun cleanRating(rating: Double?): Double? = rating?.takeIf { it > 0.0 }?.let { (kotlin.math.round(it * 2) / 2).coerceIn(0.5, 5.0) }

    /** Whether anything about this book is worth a request now. A book with nothing new costs no request at all. */
    fun needed(link: HardcoverLink, push: HardcoverPush, reading: HardcoverReading, ratingEdited: Boolean = false): Boolean {
        val target = target(reading)
        if (push.status == null || rank(target) > rank(push.status)) return true
        if (target == Hardcover.STATUS_READING) {
            val page = Hardcover.pageFor(reading.progress ?: 0.0, link.pages)
            val pages = link.pages
            if (page != null && pages != null && Hardcover.progressWorthSending(push.page, page, pages)) return true
        }
        return reading.finished && ratingEdited
    }

    /** A previously sent rating may follow a recreated entry on the same account. */
    fun ratingForRecreatedEntry(push: HardcoverPush, owner: HardcoverPush.RatingOwner, entry: HardcoverEntry): Double? =
        push.rating?.takeIf {
            it != RATING_REMOVED && push.userBookId != null && push.userBookId != entry.userBookId && push.ratingOwner == owner
        }
}
