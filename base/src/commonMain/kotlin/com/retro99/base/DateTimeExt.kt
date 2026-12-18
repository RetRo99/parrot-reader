package com.retro99.base

import kotlinx.datetime.TimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

fun now() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())

fun nowMillis() = Clock.System.now().toEpochMilliseconds()

/**
 * A moment's time of day as this device's clock shows it: "14:35" or "2:35 PM", following the
 * user's 12-hour or 24-hour setting (on the web, the browser's locale).
 */
expect fun formatTimeOfDay(epochMillis: Long): String

/** The current time, the way [formatTimeOfDay] writes it. */
fun formatCurrentTime(): String = formatTimeOfDay(nowMillis())

/** Native medium date style, respecting the current locale. */
expect fun formatMediumDate(year: Int, month: Int, day: Int): String

/** Language codes (including region tags) displayed in the user's locale. */
expect fun languageDisplayName(code: String): String

sealed interface CalendarDateLabel {
    data object Today : CalendarDateLabel
    data object Yesterday : CalendarDateLabel
    data class Medium(val text: String) : CalendarDateLabel
}

/** Calendar days in the local zone, not elapsed 24-hour periods (including DST). */
fun calendarDateLabel(
    raw: String?,
    nowEpochMillis: Long = nowMillis(),
    timeZoneId: String = TimeZone.currentSystemDefault().id,
): CalendarDateLabel? {
    val value = raw?.trim()?.takeIf { text -> text.isNotEmpty() } ?: return null
    val zone = TimeZone.of(timeZoneId)
    val date = runCatching {
        if (value.length == 10) LocalDate.parse(value)
        else runCatching { Instant.parse(value).toLocalDateTime(zone).date }
            .getOrElse { LocalDateTime.parse(value).date }
    }.getOrNull() ?: return null
    val today = Instant.fromEpochMilliseconds(nowEpochMillis).toLocalDateTime(zone).date
    return when (today.toEpochDays() - date.toEpochDays()) {
        0L -> CalendarDateLabel.Today
        1L -> CalendarDateLabel.Yesterday
        else -> CalendarDateLabel.Medium(formatMediumDate(date.year, date.monthNumber, date.dayOfMonth))
    }
}

/** [calendarDateLabel] of a moment. */
fun calendarDateLabel(
    epochMillis: Long,
    nowEpochMillis: Long = nowMillis(),
    timeZoneId: String = TimeZone.currentSystemDefault().id,
): CalendarDateLabel = calendarDateLabel(Instant.fromEpochMilliseconds(epochMillis).toString(), nowEpochMillis, timeZoneId)!!

/** A moment's [formatMediumDate], without the year when it is this year: "Oct 14", or "Oct 14, 2025". */
fun formatRecentDate(
    epochMillis: Long,
    nowEpochMillis: Long = nowMillis(),
    timeZoneId: String = TimeZone.currentSystemDefault().id,
): String {
    val zone = TimeZone.of(timeZoneId)
    val date = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(zone).date
    val year = Instant.fromEpochMilliseconds(nowEpochMillis).toLocalDateTime(zone).date.year
    return withoutTrailingYear(formatMediumDate(date.year, date.monthNumber, date.dayOfMonth), year)
}

/** How long ago, in the forms of design prompt §11.11, for every "N min ago" in the app. */
sealed interface TimeAgo {
    data object JustNow : TimeAgo
    data class Minutes(val count: Int) : TimeAgo
    data class Hours(val count: Int) : TimeAgo
    data object Yesterday : TimeAgo
    data class Days(val count: Int) : TimeAgo

    /** @param date the shared helper's medium date, without the year when it is this year */
    data class OnDate(val date: String) : TimeAgo
}

/**
 * Under a minute "just now"; under an hour minutes; within 24 hours hours; then calendar
 * "yesterday" from the app's shared date helper; up to six days a day count; after that the date.
 */
fun timeAgo(thenMillis: Long, nowMillis: Long, timeZoneId: String? = null): TimeAgo {
    val elapsed = (nowMillis - thenMillis).coerceAtLeast(0)
    val minutes = elapsed / MILLIS_PER_MINUTE
    if (minutes < 1) return TimeAgo.JustNow
    if (minutes < 60) return TimeAgo.Minutes(minutes.toInt())
    if (minutes < 24 * 60) return TimeAgo.Hours((minutes / 60).toInt())
    val zoneId = timeZoneId ?: TimeZone.currentSystemDefault().id
    val label = calendarDateLabel(thenMillis, nowMillis, zoneId)
    val days = (minutes / (24 * 60)).toInt()
    return when {
        // A 25-hour day when the clocks go back.
        label == CalendarDateLabel.Today -> TimeAgo.Hours((minutes / 60).toInt())
        label == CalendarDateLabel.Yesterday -> TimeAgo.Yesterday
        days < 7 -> TimeAgo.Days(days.coerceAtLeast(2))
        label is CalendarDateLabel.Medium -> TimeAgo.OnDate(
            withoutTrailingYear(label.text, Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(TimeZone.of(zoneId)).year),
        )
        else -> TimeAgo.Days(days)
    }
}

/**
 * "12 Mar 2026", "Mar 12, 2026", "01.10.2026" lose the year ("01.10." keeps its
 * closing dot); a date without it is left alone.
 * shortcut: a leading year (ja) or one written in words is kept, when a locale needs it use a skeleton format.
 */
fun withoutTrailingYear(date: String, year: Int): String =
    date.replace(Regex("[,\\s]*$year$"), "").trimEnd('/', '-').ifBlank { date }

private const val MILLIS_PER_MINUTE = 60_000L
