package com.retro99.database.api.books

/** What "same place" and "further" are worked out from. */
data class ReadingPlace(
    val locatorHref: String? = null,
    /** Readium position: a block of 1,024 bytes of the book's HTML, counted across the whole book. */
    val position: Int? = null,
    val totalProgression: Double? = null,
    val bookTimeMs: Long? = null,
    /** Audio: the offset in the current file ([locatorHref]), and that file's place in the book's order. */
    val audioOffsetMs: Long? = null,
    val trackIndex: Int? = null,
)

fun PositionEntity.readingPlace() =
    ReadingPlace(locatorHref, position, totalProgression, bookTimeMs, audioTimestampMs, chapterIndex)

/** The spec's four rules (docs/position-ask-backward-spec.md, "The rule"). */
enum class PositionRule { SamePlace, MoveToOther, KeepThis, Ask }

/** How far [other] is ahead of [mine] (negative: behind), and the most that is still the same place. */
private class Gap(val otherAhead: Double, val samePlaceLimit: Double)

private fun gap(mine: ReadingPlace, other: ReadingPlace): Gap? {
    if (mine.bookTimeMs != null && other.bookTimeMs != null) {
        return Gap((other.bookTimeMs - mine.bookTimeMs).toDouble(), SAME_PLACE_BOOK_TIME_MS)
    }
    // shortcut: Readium blocks stand in for pages ("Page X of Y" is measured on screen and never stored);
    // a phone page at the default font is 2-3 blocks.
    if (mine.position != null && other.position != null) {
        return Gap((other.position - mine.position).toDouble(), SAME_PLACE_BLOCKS)
    }
    if (mine.totalProgression != null && other.totalProgression != null) {
        val delta = other.totalProgression.coerceIn(0.0, 1.0) - mine.totalProgression.coerceIn(0.0, 1.0)
        return Gap(delta * 100.0, SAME_PLACE_PERCENT)
    }
    return trackGap(mine, other)
}

/**
 * Android Auto saves a file and an offset in it, without book time when the files' lengths aren't known.
 * In the same file: the offsets, 1 minute. In different files only the order is known: never the same place.
 */
private fun trackGap(mine: ReadingPlace, other: ReadingPlace): Gap? {
    val mineOffset = mine.audioOffsetMs ?: return null
    val otherOffset = other.audioOffsetMs ?: return null
    val sameFile = if (mine.locatorHref != null || other.locatorHref != null) {
        mine.locatorHref == other.locatorHref
    } else {
        mine.trackIndex != null && mine.trackIndex == other.trackIndex
    }
    if (sameFile) return Gap((otherOffset - mineOffset).toDouble(), SAME_PLACE_BOOK_TIME_MS)
    // A reader row keeps the file index of an older save (PositionUiModel), so rows with a page aren't ordered by it.
    if (mine.position != null || other.position != null) return null
    val mineTrack = mine.trackIndex ?: return null
    val otherTrack = other.trackIndex ?: return null
    if (mineTrack == otherTrack) return null
    return Gap(if (otherTrack > mineTrack) Double.POSITIVE_INFINITY else Double.NEGATIVE_INFINITY, SAME_PLACE_BOOK_TIME_MS)
}

/**
 * Rule 1: 5 Readium blocks (about 2 pages), 1 minute of book time, or 1% when a position lacks what those need.
 * Over 5 points of total progress apart is never the same place: in a book of a few blocks, 5 blocks is most of it.
 */
fun isSamePlace(a: ReadingPlace, b: ReadingPlace): Boolean {
    val gap = gap(a, b) ?: return a == b
    return kotlin.math.abs(gap.otherAhead) <= gap.samePlaceLimit + ROUNDING && !percentApart(a, b)
}

private fun percentApart(a: ReadingPlace, b: ReadingPlace): Boolean {
    val pa = a.totalProgression?.coerceIn(0.0, 1.0) ?: return false
    val pb = b.totalProgression?.coerceIn(0.0, 1.0) ?: return false
    return kotlin.math.abs(pa - pb) * 100.0 > SAME_PLACE_MAX_PERCENT + ROUNDING
}

/** Reading times are when the reading happened, by the reading device's clock; null when unknown. */
fun positionRule(mine: ReadingPlace, mineReadAt: Long?, other: ReadingPlace, otherReadAt: Long?): PositionRule {
    if (isSamePlace(mine, other)) return PositionRule.SamePlace
    val otherAhead = gap(mine, other)?.otherAhead ?: return PositionRule.Ask
    if (mineReadAt == null || otherReadAt == null) return PositionRule.Ask
    return when {
        otherReadAt > mineReadAt && otherAhead > 0 -> PositionRule.MoveToOther
        mineReadAt > otherReadAt && otherAhead < 0 -> PositionRule.KeepThis
        else -> PositionRule.Ask
    }
}

/** Whether [other] is further on in the book than [mine]; false when it cannot be told. */
fun isAhead(mine: ReadingPlace, other: ReadingPlace): Boolean = (gap(mine, other)?.otherAhead ?: 0.0) > 0.0

private const val SAME_PLACE_BLOCKS = 5.0
private const val SAME_PLACE_BOOK_TIME_MS = 60_000.0
private const val SAME_PLACE_PERCENT = 1.0
private const val SAME_PLACE_MAX_PERCENT = 5.0
private const val ROUNDING = 1e-9
