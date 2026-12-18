package com.retro99.statistics.ui

import com.retro99.base.formatMediumDate
import com.retro99.base.withoutTrailingYear
import com.retro99.base.ui.compose.stringTextWrapper
import com.retro99.base.ui.compose.TextWrapper
import androidx.compose.runtime.Composable
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import resources.translations.statistics_a11y_hours
import resources.translations.statistics_a11y_minutes
import resources.translations.statistics_legend_read
import resources.translations.statistics_legend_today
import org.jetbrains.compose.resources.stringResource
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import resources.translations.statistics_hours
import resources.translations.statistics_hours_minutes
import resources.translations.statistics_minutes

private const val MS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L

/** "33m", "1h 12m" or "12h": reading time on every statistics surface, cards and lists alike. */
internal fun readingTimeText(ms: Long): TextWrapper {
    val totalMinutes = ms.coerceAtLeast(0) / MS_PER_MINUTE
    val hours = totalMinutes / MINUTES_PER_HOUR
    val minutes = totalMinutes % MINUTES_PER_HOUR
    return when {
        hours > 0 && minutes > 0 -> TextWrapper.Resource(StringRes.statistics_hours_minutes, hours, minutes)
        hours > 0 -> TextWrapper.Resource(StringRes.statistics_hours, hours)
        else -> TextWrapper.Resource(StringRes.statistics_minutes, minutes)
    }
}

@Composable
internal fun formatReadingTime(ms: Long): String = stringTextWrapper(readingTimeText(ms))

/** [readingTimeText] in words for TalkBack, which reads "1h 12m" as "1 h 12 m": "1 hour 12 minutes". */
@Composable
internal fun spokenReadingTime(ms: Long): String {
    val totalMinutes = (ms.coerceAtLeast(0) / MS_PER_MINUTE).toInt()
    val hours = totalMinutes / MINUTES_PER_HOUR.toInt()
    val minutes = totalMinutes % MINUTES_PER_HOUR.toInt()
    val hoursText = pluralStringResource(PluralRes.statistics_a11y_hours, hours, hours)
    val minutesText = pluralStringResource(PluralRes.statistics_a11y_minutes, minutes, minutes)
    return when {
        hours > 0 && minutes > 0 -> "$hoursText $minutesText"
        hours > 0 -> hoursText
        else -> minutesText
    }
}

internal fun Month.shortName(): String = name.take(3).capitalized()

internal fun Month.fullName(): String = name.capitalized()

internal fun DayOfWeek.shortName(): String = name.take(3).capitalized()

internal fun DayOfWeek.fullName(): String = name.capitalized()

internal fun DayOfWeek.initial(): String = name.first().toString()

/** The device language's medium date without this date's own year: "Sep 27", "27. sep.". */
internal fun LocalDate.shortLabel(): String =
    withoutTrailingYear(fullLabel(), year)

/** The device language's medium date with the year: "Sep 27, 2026". */
internal fun LocalDate.fullLabel(): String = formatMediumDate(year, monthNumber, dayOfMonth)

/** "Sun, Sep 27". */
internal fun LocalDate.weekdayLabel(): String = "${dayOfWeek.shortName()}, ${shortLabel()}"

private fun String.capitalized(): String = lowercase().replaceFirstChar { char -> char.uppercase() }

/** "Read", "Today" or "Read, Today" for a calendar day, as TalkBack says it; empty for neither. */
@Composable
internal fun dayState(isRead: Boolean, isToday: Boolean): String = listOfNotNull(
    if (isRead) stringResource(StringRes.statistics_legend_read) else null,
    if (isToday) stringResource(StringRes.statistics_legend_today) else null,
).joinToString(", ")
