package com.retro99.sync.domain

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/**
 * Reads the observation times positions carry. Servers and older code use different forms: an
 * ISO-8601 instant, a zone-less local date-time (this device's zone), or epoch milliseconds
 * (Audiobookshelf's `lastUpdate`).
 */
object ObservedTime {

    fun toEpochMillis(value: String?): Long? {
        val text = value?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.all { char -> char.isDigit() }) return text.toLongOrNull()
        Instant.parseOrNull(text)?.let { instant -> return instant.toEpochMilliseconds() }
        return try {
            LocalDateTime.parse(text)
                .toInstant(TimeZone.currentSystemDefault())
                .toEpochMilliseconds()
        } catch (exception: IllegalArgumentException) {
            null
        }
    }

    /** The same moment as an ISO-8601 instant, or the input unchanged when it can't be read. */
    fun normalize(value: String?): String? {
        val millis = toEpochMillis(value) ?: return value
        return Instant.fromEpochMilliseconds(millis).toString()
    }

    fun fromEpochMillis(millis: Long): String = Instant.fromEpochMilliseconds(millis).toString()

    /**
     * When each of two positions was read, compared like with like: the observation times when both
     * have one, else the save timestamps when both have one, else whatever each side has.
     */
    fun readingTimes(
        mineObservedAt: String?,
        mineTimestamp: Long?,
        otherObservedAt: String?,
        otherTimestamp: Long?,
    ): Pair<Long?, Long?> {
        val mine = toEpochMillis(mineObservedAt)
        val other = toEpochMillis(otherObservedAt)
        return when {
            mine != null && other != null -> mine to other
            mineTimestamp != null && otherTimestamp != null -> mineTimestamp to otherTimestamp
            else -> (mine ?: mineTimestamp) to (other ?: otherTimestamp)
        }
    }
}
